package com.example.factory_utility_visualization_be.service.overview.electric;

import com.example.factory_utility_visualization_be.config.ElectricConsumptionProperties;
import com.example.factory_utility_visualization_be.dto.overview.electric.ElectricConsumptionResponseDto;
import com.example.factory_utility_visualization_be.dto.overview.electric.ElectricConsumptionResponseDto.Scope;
import com.example.factory_utility_visualization_be.dto.overview.electric.ElectricConsumptionResponseDto.Values;
import com.example.factory_utility_visualization_be.dto.overview.electric.ElectricFyMonthlyDto;
import com.example.factory_utility_visualization_be.dto.overview.electric.ElectricFyMonthlyDto.Month;
import com.example.factory_utility_visualization_be.dto.overview.electric.ElectricFyMonthlyDto.Row;
import com.example.factory_utility_visualization_be.service.overview.electric.HourlyEnergyCache.MeterHour;
import com.example.factory_utility_visualization_be.service.runtime.ElectricBoxCategoryService;
import com.example.factory_utility_visualization_be.service.runtime.ElectricBoxCategoryService.BoxCategory;
import com.example.factory_utility_visualization_be.service.runtime.ElectricBoxCategoryService.Category;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * kWh per use group and bill month of a fiscal year (April .. March), the
 * layout of the "Electric saving PJ" report:
 *
 *   Air Conditioner   AIR_COND meters
 *   Light             LIGHTING meters
 *   WWTS / Other      OTHER meters (not in sheet ElectricBoxUse, "Cần kiểm tra"...)
 *   Total Infra       = Air Conditioner + Light + WWTS / Other
 *   Machine           MACHINING + COMPRESSED_AIR + HEAT_FURNACE meters
 *   Loss / unmetered  = Total KVH - Total Infra - Machine
 *   Total KVH         = "Period to date" of scope KVH on /electric-consumption
 *   Solar             SOLAR devices (info only, already inside the lines above)
 *
 * Total KVH is taken from the /electric-consumption response of that bill
 * month (default months / hourOffset, the request the FE makes, same cache):
 * officialTotalMwh.total (EVN day when imported = EVN grid + measured solar,
 * else the measured sub-meter load), so the table and the KPI card always
 * show the same number. When that response has no total (before
 * history-start-date, or it failed), Total KVH = Total Infra + Machine and
 * Loss / unmetered is empty.
 *
 * Solar is never added on top: the grid sub-meters measure the LOAD (grid +
 * solar consumed, see GridSolarSplit), so solar is already inside them.
 *
 * Energy: the meter-hours of HourlyEnergyCache (same source / meter filter as
 * /electric-consumption); outlier meter-hours are dropped with the same rule
 * (GridSolarSplit.isOutlier, median grid / P90 SOLAR of each meter over the
 * fiscal year window up to now).
 *
 * Categories come from ElectricBoxCategoryService (sheet ElectricBoxUse);
 * bill periods from utility.electric-consumption.billing-cutoff-day (21:
 * Apr = Mar 21 .. Apr 20). The result is cached for 10 minutes (the running
 * fiscal year) or 6 hours (past years).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ElectricFyMonthlyService {

	private static final ZoneId APP_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
	private static final int FY_START_MONTH = 4;
	private static final int MONTHS = 12;

	private static final Duration RUNNING_TTL = Duration.ofMinutes(10);
	private static final Duration CLOSED_TTL = Duration.ofHours(6);

	private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
	private static final String KVH_SCOPE = "KVH";

	private final HourlyEnergyCache hourlyCache;
	private final ElectricConsumptionProperties properties;
	private final ElectricBoxCategoryService categoryService;
	// /electric-consumption (and its caches): source of Total KVH
	private final ElectricConsumptionService consumptionService;

	private enum Line {
		AIR_COND("Air Conditioner", false),
		LIGHT("Light", false),
		OTHER("WWTS / Other", false),
		INFRA("Total Infra", true),
		MACHINE("Machine", false),
		LOSS("Loss / unmetered", false),
		TOTAL("Total KVH", true),
		SOLAR("Solar (incl. in total)", false);

		private final String label;
		private final boolean total;

		Line(String label, boolean total) {
			this.label = label;
			this.total = total;
		}
	}

	private record Cached(LocalDateTime expiresAt, ElectricFyMonthlyDto dto) {
	}

	// per meter outlier stats over the window (median: grid, P90: SOLAR)
	private record MeterStats(BigDecimal median, BigDecimal p90) {
	}

	private final Map<Integer, Cached> cache = new ConcurrentHashMap<>();

	/** Fiscal year of the bill month that contains today. */
	public int currentFy() {
		YearMonth bill = billMonthOf(LocalDate.now(APP_ZONE));
		return bill.getMonthValue() >= FY_START_MONTH ? bill.getYear() : bill.getYear() - 1;
	}

	@Transactional(readOnly = true)
	public ElectricFyMonthlyDto get(Integer fyParam) {
		int fy = fyParam == null ? currentFy() : fyParam;
		LocalDateTime now = LocalDateTime.now(APP_ZONE);

		Cached hit = cache.get(fy);
		if (hit != null && now.isBefore(hit.expiresAt())) {
			return hit.dto();
		}

		ElectricFyMonthlyDto dto = build(fy, now);
		boolean running = fy >= currentFy();
		cache.put(fy, new Cached(now.plus(running ? RUNNING_TTL : CLOSED_TTL), dto));
		return dto;
	}

	private ElectricFyMonthlyDto build(int fy, LocalDateTime now) {
		int cutoff = properties.getBillingCutoffDay();
		YearMonth first = YearMonth.of(fy, FY_START_MONTH);

		// periods: month M = [day cutoff of M-1, day cutoff of M)
		List<YearMonth> months = new ArrayList<>(MONTHS);
		for (int i = 0; i < MONTHS; i++) {
			months.add(first.plusMonths(i));
		}
		LocalDateTime fyFrom = first.minusMonths(1).atDay(cutoff).atStartOfDay();
		LocalDateTime fyTo = months.get(MONTHS - 1).atDay(cutoff).atStartOfDay();
		LocalDateTime lastFullHour = now.truncatedTo(ChronoUnit.HOURS);
		LocalDateTime queryTo = fyTo.isBefore(lastFullHour) ? fyTo : lastFullHour;

		// line -> month -> kWh
		Map<Line, Map<YearMonth, BigDecimal>> sums = new EnumMap<>(Line.class);
		for (Line line : Line.values()) {
			sums.put(line, new HashMap<>());
		}

		// hourAt = pick_at hour - 1h (no hourOffset)
		List<MeterHour> rows = queryTo.isAfter(fyFrom)
				? hourlyCache.rows(fyFrom, queryTo)
				: List.of();
		Map<String, MeterStats> stats = meterStats(rows);
		// a bill month with any reading (outliers included): null vs 0 below
		Map<YearMonth, Boolean> seen = new HashMap<>();

		for (MeterHour row : rows) {
			YearMonth month = billMonthOf(row.hourAt().toLocalDate());
			seen.put(month, true);

			MeterStats s = stats.get(row.meter());
			if (GridSolarSplit.isOutlier(row.kwh(), row.solar(), s.median(), s.p90(), properties)) {
				continue;
			}

			Line line = row.solar() ? Line.SOLAR : lineOf(row.meter());
			sums.get(line).merge(month, row.kwh(), BigDecimal::add);
		}

		// totals (Solar is inside the sub-meters already, never added)
		for (YearMonth month : months) {
			BigDecimal infra = sumOf(sums, month, Line.AIR_COND, Line.LIGHT, Line.OTHER);
			if (infra != null) {
				sums.get(Line.INFRA).put(month, infra);
			}
			BigDecimal metered = sumOf(sums, month, Line.AIR_COND, Line.LIGHT, Line.OTHER, Line.MACHINE);
			// Total KVH = KPI card of that bill month; Loss = the rest
			BigDecimal kvh = periodTotalKwh(month, now);

			if (kvh != null) {
				sums.get(Line.TOTAL).put(month, kvh);
				sums.get(Line.LOSS).put(month, metered == null ? kvh : kvh.subtract(metered));
			} else if (metered != null) {
				sums.get(Line.TOTAL).put(month, metered);
			} else if (seen.containsKey(month)) {
				sums.get(Line.TOTAL).put(month, BigDecimal.ZERO);
			}
		}

		List<Month> monthDtos = new ArrayList<>(MONTHS);
		List<String> statuses = new ArrayList<>(MONTHS);
		for (YearMonth month : months) {
			LocalDate from = month.minusMonths(1).atDay(cutoff);
			LocalDate to = month.atDay(cutoff);
			String status = !now.isBefore(to.atStartOfDay()) ? "COMPLETE"
					: !now.isBefore(from.atStartOfDay()) ? "RUNNING"
					: "FUTURE";
			statuses.add(status);
			monthDtos.add(new Month(
					month.toString(),
					month.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
					from.toString(),
					to.toString(),
					status));
		}

		List<Row> rowDtos = new ArrayList<>(Line.values().length);
		for (Line line : Line.values()) {
			List<BigDecimal> values = new ArrayList<>(MONTHS);
			BigDecimal completeSum = BigDecimal.ZERO;
			int completeCount = 0;

			for (int i = 0; i < MONTHS; i++) {
				YearMonth month = months.get(i);
				// no reading at all in that period -> null (not 0)
				boolean hasData = sums.get(Line.TOTAL).containsKey(month);
				BigDecimal value = "FUTURE".equals(statuses.get(i)) || !hasData
						? null
						: sums.get(line).getOrDefault(month, BigDecimal.ZERO);

				values.add(value == null ? null : value.setScale(1, RoundingMode.HALF_UP));

				// average: closed periods from history-start-date on (before it the
				// meters were still being installed, totals far too low)
				if (value != null && "COMPLETE".equals(statuses.get(i)) && inHistory(month)) {
					completeSum = completeSum.add(value);
					completeCount++;
				}
			}

			rowDtos.add(new Row(
					line.name(),
					line.label,
					line.total,
					values,
					completeCount == 0
							? null
							: completeSum.divide(BigDecimal.valueOf(completeCount), 1, RoundingMode.HALF_UP)));
		}

		return new ElectricFyMonthlyDto(
				fy,
				"FY" + String.format("%02d", fy % 100),
				monthDtos,
				rowDtos,
				now.atZone(APP_ZONE).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
	}

	// grid meter -> report line; unknown / SOLAR-marked grid meter -> OTHER
	private Line lineOf(String boxDeviceId) {
		Category category = categoryService.of(boxDeviceId)
				.map(BoxCategory::category)
				.orElse(Category.OTHER);

		return switch (category) {
			case AIR_COND -> Line.AIR_COND;
			case LIGHTING -> Line.LIGHT;
			case MACHINING, COMPRESSED_AIR, HEAT_FURNACE -> Line.MACHINE;
			case OTHER, SOLAR -> Line.OTHER;
		};
	}

	/**
	 * kWh of the "Period to date" KPI of scope KVH for that bill month:
	 * officialTotalMwh (else dailyTotalMwh).total of the default
	 * /electric-consumption request. null = period not started, entirely
	 * before history-start-date, no total, or the request failed.
	 */
	private BigDecimal periodTotalKwh(YearMonth month, LocalDateTime now) {
		int cutoff = properties.getBillingCutoffDay();
		LocalDate from = month.minusMonths(1).atDay(cutoff);
		LocalDate to = month.atDay(cutoff);
		LocalDate historyStart = properties.getHistoryStartDate();

		if (from.atStartOfDay().isAfter(now) || (historyStart != null && !to.isAfter(historyStart))) {
			return null;
		}

		try {
			ElectricConsumptionResponseDto dto = consumptionService.getElectricConsumption(month.toString(), null, null);

			for (Scope scope : dto.scopes()) {
				if (!KVH_SCOPE.equals(scope.code())) {
					continue;
				}

				Values values = scope.officialTotalMwh() != null ? scope.officialTotalMwh() : scope.dailyTotalMwh();
				return values == null || values.total() == null ? null : values.total().multiply(THOUSAND);
			}
		} catch (RuntimeException e) {
			log.warn("fy-monthly: Total KVH of {} from /electric-consumption failed, using sub-meters: {}",
					month, e.toString());
		}

		return null;
	}

	// bill period starts on / after history-start-date (null = every period)
	private boolean inHistory(YearMonth month) {
		LocalDate historyStart = properties.getHistoryStartDate();
		return historyStart == null
				|| !month.minusMonths(1).atDay(properties.getBillingCutoffDay()).isBefore(historyStart);
	}

	/** Drops the cached tables (EVN import / loss calibration changed the totals). */
	public void clear() {
		cache.clear();
	}

	// median (grid) / P90 (SOLAR) kWh per hour of each meter over the rows,
	// same as ElectricConsumptionCalculator.cachedEnergy
	private static Map<String, MeterStats> meterStats(List<MeterHour> rows) {
		Map<String, List<BigDecimal>> byMeter = new HashMap<>();
		Map<String, Boolean> solarMeter = new HashMap<>();

		for (MeterHour row : rows) {
			byMeter.computeIfAbsent(row.meter(), key -> new ArrayList<>()).add(row.kwh());
			solarMeter.putIfAbsent(row.meter(), row.solar());
		}

		Map<String, MeterStats> stats = new HashMap<>(byMeter.size() * 2);

		byMeter.forEach((meter, values) -> {
			Collections.sort(values);
			boolean solar = solarMeter.get(meter);
			stats.put(meter, new MeterStats(
					solar ? null : GridSolarSplit.percentile(values, 0.5),
					solar ? GridSolarSplit.percentile(values, 0.9) : null));
		});

		return stats;
	}

	// sum of the lines that have a value for that month; null when none has
	private BigDecimal sumOf(Map<Line, Map<YearMonth, BigDecimal>> sums, YearMonth month, Line... lines) {
		BigDecimal total = null;
		for (Line line : lines) {
			BigDecimal value = sums.get(line).get(month);
			if (value != null) {
				total = total == null ? value : total.add(value);
			}
		}
		return total;
	}

	private YearMonth billMonthOf(LocalDate day) {
		YearMonth month = YearMonth.from(day);
		return day.getDayOfMonth() >= properties.getBillingCutoffDay() ? month.plusMonths(1) : month;
	}
}
