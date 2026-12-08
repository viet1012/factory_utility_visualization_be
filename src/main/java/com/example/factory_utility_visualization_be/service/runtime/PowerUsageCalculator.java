package com.example.factory_utility_visualization_be.service.runtime;

import com.example.factory_utility_visualization_be.dto.runtime.power.PowerCategoryReportDto;
import com.example.factory_utility_visualization_be.dto.runtime.power.PowerUsageResponseDto;
import com.example.factory_utility_visualization_be.dto.runtime.power.PowerUsageResponseDto.DayTotal;
import com.example.factory_utility_visualization_be.dto.runtime.power.PowerUsageResponseDto.Factory;
import com.example.factory_utility_visualization_be.dto.runtime.power.PowerUsageResponseDto.Forecast;
import com.example.factory_utility_visualization_be.dto.runtime.power.PowerUsageResponseDto.Purpose;
import com.example.factory_utility_visualization_be.dto.runtime.power.PowerUsageResponseDto.Supply;
import com.example.factory_utility_visualization_be.dto.runtime.power.PowerUsageResponseDto.Total;
import com.example.factory_utility_visualization_be.repository.runtime.PowerUsageRepo;
import com.example.factory_utility_visualization_be.repository.runtime.projection.PowerUsageHourProjection;
import com.example.factory_utility_visualization_be.service.runtime.ElectricityPricingService.Pricing;
import com.example.factory_utility_visualization_be.service.runtime.TouTariffService.TouShare;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Builds GET /api/utility/power-usage from one hourly History_Main query
 * (fac x SOLAR flag x hour), priced by ElectricityPricingService.
 *
 * Same meter split as the KVH daily data: grid = devices without any SOLAR
 * channel, solar = SOLAR devices, MTD rows with value > 0. Every kWh figure
 * (total, byFactory, last7Total, forecast) is grid + solar. Supply mix: grid
 * kWh by tariff band (no solar deduction) and SOLAR, both priced by
 * ElectricityPricingService (same rules as every other electricity
 * endpoint). Bands come from the 3 distinct VND rates of the tariff version
 * of that day (TouTariffService); no usable tariff leaves supplyMix empty,
 * hours without a version are left out and flagged with priceMissing.
 *
 * Current period runs up to the last complete hour; the previous period
 * gets the same length (capped at the current period start).
 */
@Service
@RequiredArgsConstructor
public class PowerUsageCalculator {

	private static final ZoneId APP_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

	private static final String ENERGY_NAME = "Total Energy Consumption";

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private static final int LAST_DAYS = 7;

	private final PowerUsageRepo repo;
	private final ElectricityPricingService pricingService;
	private final ElectricBoxCategoryService categoryService;

	private enum Band {
		HIGH_PEAK,
		NORMAL,
		LOW_PEAK,
		SOLAR,
		// grid kWh of hours without a tariff version (see supplyMix)
		UNPRICED
	}

	// [from, to)
	private record Window(LocalDateTime from, LocalDateTime to) {
		boolean contains(LocalDateTime hour) {
			return !hour.isBefore(from) && hour.isBefore(to);
		}

		long hours() {
			return ChronoUnit.HOURS.between(from, to);
		}
	}

	// consumption of one hour, all facs
	private static final class HourUsage {
		// grid + solar per fac
		private final Map<String, BigDecimal> totalByFac = new HashMap<>();
		// grid kWh per meter
		private final Map<MeterKey, BigDecimal> gridByMeter = new HashMap<>();
		private BigDecimal grid = BigDecimal.ZERO;
		private BigDecimal solar = BigDecimal.ZERO;

		private BigDecimal total() {
			return grid.add(solar);
		}
	}

	// one grid meter (History_Main box_device_id) of a fac
	private record MeterKey(String fac, String boxDeviceId) {
	}

	// kWh of one meter: current / previous period, last 7 days
	private static final class MeterSums {
		private BigDecimal current = BigDecimal.ZERO;
		private BigDecimal previous = BigDecimal.ZERO;
		private final BigDecimal[] days = new BigDecimal[LAST_DAYS];

		private MeterSums() {
			java.util.Arrays.fill(days, BigDecimal.ZERO);
		}
	}

	@Transactional(readOnly = true)
	public PowerUsageResponseDto calculate(PowerUsagePeriod period, LocalDate date) {
		LocalDateTime now = LocalDateTime.now(APP_ZONE);
		LocalDateTime lastFullHour = now.truncatedTo(ChronoUnit.HOURS);
		LocalDate today = now.toLocalDate();

		LocalDateTime start = period.start(date);
		LocalDateTime end = period.end(start);
		boolean running = end.isAfter(lastFullHour);

		Window current = new Window(start, running ? max(start, lastFullHour) : end);
		Duration length = Duration.between(current.from(), current.to());
		LocalDateTime prevStart = period.previousStart(start);
		Window previous = new Window(prevStart, min(prevStart.plus(length), start));

		// last day shown in last7Total
		LocalDate lastDay = period == PowerUsagePeriod.DAY
				? date
				: running ? today : end.toLocalDate().minusDays(1);
		LocalDate last7First = lastDay.minusDays(LAST_DAYS - 1L);

		boolean withForecast = period != PowerUsagePeriod.WEEK;
		LocalDateTime monthStart = date.withDayOfMonth(1).atStartOfDay();
		LocalDateTime prevMonthStart = monthStart.minusMonths(1);

		LocalDateTime queryFrom = min(previous.from(), last7First.atStartOfDay());

		if (withForecast) {
			queryFrom = min(queryFrom, prevMonthStart);
		}

		Map<LocalDateTime, HourUsage> hours = loadHours(queryFrom, current.to());

		BigDecimal kwh = totalKwh(hours, current);
		BigDecimal prevKwh = totalKwh(hours, previous);

		Optional<Pricing> pricing = pricingService.load();
		List<Supply> supplyMix = supplyMix(hours, current, pricing);
		boolean priceMissing = priceMissing(hours, current, pricing);
		// USD of the priced hours only; null when no hour is priced
		List<BigDecimal> bandUsd = supplyMix.stream().map(Supply::usd).filter(Objects::nonNull).toList();
		BigDecimal usd = bandUsd.isEmpty() ? null : sum(bandUsd);

		Total total = new Total(
				kwh(kwh),
				kwh(prevKwh),
				changePct(kwh, prevKwh),
				usd,
				// over the priced kWh, so unpriced hours do not dilute the rate
				usd == null ? null : rate(usd, pricedKwh(hours, current, pricing))
		);

		return new PowerUsageResponseDto(
				period.label(),
				formatTs(current.from()),
				formatTs(current.to()),
				formatTs(previous.from()),
				formatTs(previous.to()),
				total,
				withForecast
						? forecast(hours, period, date, today, running, current, monthStart, prevMonthStart)
						: null,
				byFactory(hours, current, previous, kwh),
				byPurpose(hours, current, previous, last7First),
				categoryService.configured(),
				supplyMix,
				last7(hours, last7First),
				priceMissing
		);
	}

	/*
	 * Report view: grid kWh / USD by use category over the days [from, to]
	 * (to inclusive), capped at the last complete hour. Same meters and
	 * categories as byPurpose; USD = each meter's hourly grid kWh priced by
	 * the tariff band of that hour (same as supplyMix, without solar).
	 * Averages / day are over the days that have grid kWh.
	 */
	@Transactional(readOnly = true)
	public PowerCategoryReportDto categoryReport(LocalDate from, LocalDate to) {
		LocalDateTime lastFullHour = LocalDateTime.now(APP_ZONE).truncatedTo(ChronoUnit.HOURS);
		LocalDateTime end = min(to.plusDays(1).atStartOfDay(), lastFullHour);
		Window window = new Window(from.atStartOfDay(), max(from.atStartOfDay(), end));

		Map<LocalDateTime, HourUsage> hours = loadHours(window.from(), window.to());
		Optional<Pricing> pricing = pricingService.load();

		Map<ElectricBoxCategoryService.Category, BigDecimal> kwhBy =
				new EnumMap<>(ElectricBoxCategoryService.Category.class);
		Map<ElectricBoxCategoryService.Category, BigDecimal> usdBy =
				new EnumMap<>(ElectricBoxCategoryService.Category.class);
		Map<ElectricBoxCategoryService.Category, java.util.Set<MeterKey>> metersBy =
				new EnumMap<>(ElectricBoxCategoryService.Category.class);
		java.util.Set<LocalDate> daysWithData = new java.util.HashSet<>();
		boolean priceMissing = false;

		for (Map.Entry<LocalDateTime, HourUsage> entry : hours.entrySet()) {
			LocalDateTime hourAt = entry.getKey();
			if (!window.contains(hourAt)) {
				continue;
			}

			HourUsage usage = entry.getValue();
			if (usage.grid.signum() != 0) {
				daysWithData.add(hourAt.toLocalDate());
			}

			List<TouShare> shares = pricing.map(p -> p.shares(hourAt)).orElse(List.of());
			if (shares.isEmpty() && usage.grid.signum() != 0) {
				priceMissing = true;
			}

			for (Map.Entry<MeterKey, BigDecimal> meter : usage.gridByMeter.entrySet()) {
				ElectricBoxCategoryService.Category category = categoryOf(meter.getKey());
				BigDecimal value = meter.getValue();

				kwhBy.merge(category, value, BigDecimal::add);
				if (value.signum() != 0) {
					metersBy.computeIfAbsent(category, key -> new java.util.HashSet<>()).add(meter.getKey());
				}

				for (TouShare share : shares) {
					usdBy.merge(category, pricing.get().gridUsd(value, share), BigDecimal::add);
				}
			}
		}

		BigDecimal totalKwh = sum(kwhBy.values().stream().toList());
		BigDecimal totalUsd = usdBy.isEmpty() ? null : sum(usdBy.values().stream().toList());
		int dataDays = daysWithData.size();

		List<PowerCategoryReportDto.Category> categories = new ArrayList<>();
		for (ElectricBoxCategoryService.Category category : ElectricBoxCategoryService.Category.values()) {
			if (category == ElectricBoxCategoryService.Category.SOLAR) {
				continue;
			}

			BigDecimal kwh = kwhBy.getOrDefault(category, BigDecimal.ZERO);
			BigDecimal usd = usdBy.get(category);

			categories.add(new PowerCategoryReportDto.Category(
					category.name(),
					category.label(),
					kwh(kwh),
					sharePct(kwh, totalKwh),
					usd == null ? null : usd(usd),
					usd == null ? null : sharePct(usd, totalUsd),
					perDay(kwh, dataDays, 1),
					usd == null ? null : perDay(usd, dataDays, 2),
					metersBy.getOrDefault(category, java.util.Set.of()).size()
			));
		}

		long started = window.hours() <= 0
				? 0
				: ChronoUnit.DAYS.between(from, window.to().minusNanos(1).toLocalDate()) + 1;

		return new PowerCategoryReportDto(
				from.toString(),
				to.toString(),
				formatTs(window.to()),
				(int) started,
				dataDays,
				kwh(totalKwh),
				totalUsd == null ? null : usd(totalUsd),
				perDay(totalKwh, dataDays, 1),
				totalUsd == null ? null : perDay(totalUsd, dataDays, 2),
				categoryService.configured(),
				priceMissing,
				categories
		);
	}

	// null when no day has data
	private BigDecimal perDay(BigDecimal value, int days, int scale) {
		return days <= 0 ? null : value.divide(BigDecimal.valueOf(days), scale, RoundingMode.HALF_UP);
	}

	// ---------------------------------------------------------------------
	// Data loading
	// ---------------------------------------------------------------------

	// Hours of whole CLOSED days (before today) are cached per day: the
	// current-period cache only lives 60 s, and without this every refresh
	// re-read 5+ weeks of hourly History_Main (forecast needs the previous
	// month) although only today's hours can change. Now a refresh queries
	// today only. Entries expire after CLOSED_DAY_TTL to pick up late
	// backfilled rows; the cache resets when the excluded meters change.
	private static final Duration CLOSED_DAY_TTL = Duration.ofHours(1);
	private static final int CLOSED_DAY_KEEP_DAYS = 120;

	private record DayHours(Map<LocalDateTime, HourUsage> hours, long loadedAtMs) {
		boolean fresh(long nowMs) {
			return nowMs - loadedAtMs < CLOSED_DAY_TTL.toMillis();
		}
	}

	private final ConcurrentHashMap<LocalDate, DayHours> closedDays = new ConcurrentHashMap<>();
	private volatile List<String> closedDaysExcluded = List.of();

	private Map<LocalDateTime, HourUsage> loadHours(LocalDateTime from, LocalDateTime to) {
		Map<LocalDateTime, HourUsage> hours = new HashMap<>();

		if (!from.isBefore(to)) {
			return hours;
		}

		List<String> excluded = pricingService.excludedMeterKeys();
		if (!excluded.equals(closedDaysExcluded)) {
			closedDays.clear();
			closedDaysExcluded = List.copyOf(excluded);
		}

		LocalDate today = LocalDate.now(APP_ZONE);
		long nowMs = System.currentTimeMillis();
		closedDays.keySet().removeIf(d -> d.isBefore(today.minusDays(CLOSED_DAY_KEEP_DAYS)));

		// whole days inside [from, to) that are before today
		LocalDateTime firstMidnight = from.toLocalDate().atStartOfDay();
		if (firstMidnight.isBefore(from)) {
			firstMidnight = firstMidnight.plusDays(1);
		}
		List<LocalDate> days = new ArrayList<>();
		for (LocalDate d = firstMidnight.toLocalDate();
				 d.isBefore(today) && !d.plusDays(1).atStartOfDay().isAfter(to);
				 d = d.plusDays(1)) {
			days.add(d);
		}

		if (days.isEmpty()) {
			return queryHours(from, to, excluded);
		}

		// missing / expired days: one query over their span, split per day
		List<LocalDate> missing = days.stream()
				.filter(d -> {
					DayHours cached = closedDays.get(d);
					return cached == null || !cached.fresh(nowMs);
				})
				.toList();
		if (!missing.isEmpty()) {
			LocalDate first = missing.get(0);
			LocalDate last = missing.get(missing.size() - 1);
			Map<LocalDateTime, HourUsage> loaded = queryHours(
					first.atStartOfDay(), last.plusDays(1).atStartOfDay(), excluded);
			Map<LocalDate, Map<LocalDateTime, HourUsage>> byDay = new HashMap<>();
			for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
				byDay.put(d, new HashMap<>());
			}
			loaded.forEach((hour, usage) -> byDay
					.computeIfAbsent(hour.toLocalDate(), key -> new HashMap<>())
					.put(hour, usage));
			byDay.forEach((d, map) -> closedDays.put(d, new DayHours(map, nowMs)));
		}

		for (LocalDate d : days) {
			DayHours cached = closedDays.get(d);
			if (cached != null) {
				hours.putAll(cached.hours());
			}
		}

		// partial hours before the first whole day / after the last one
		LocalDateTime cachedFrom = days.get(0).atStartOfDay();
		LocalDateTime cachedTo = days.get(days.size() - 1).plusDays(1).atStartOfDay();
		if (from.isBefore(cachedFrom)) {
			hours.putAll(queryHours(from, cachedFrom, excluded));
		}
		if (cachedTo.isBefore(to)) {
			hours.putAll(queryHours(cachedTo, to, excluded));
		}

		return hours;
	}

	// Hours of [from, to) straight from History_Main. The returned
	// HourUsage objects are never modified afterwards (shared by the cache).
	private Map<LocalDateTime, HourUsage> queryHours(
			LocalDateTime from, LocalDateTime to, List<String> excluded) {
		Map<LocalDateTime, HourUsage> hours = new HashMap<>();

		if (!from.isBefore(to)) {
			return hours;
		}

		// rows are stamped at the end of their hour
		List<PowerUsageHourProjection> rows = repo.findHourlyEnergy(
				ENERGY_NAME, excluded,
				from.plusHours(1), to.plusHours(1));

		for (PowerUsageHourProjection row : rows) {
			if (row.getHourAt() == null || row.getKwh() == null || row.getHourAt().isBefore(from)) {
				continue;
			}

			HourUsage usage = hours.computeIfAbsent(row.getHourAt(), key -> new HourUsage());
			String fac = row.getFac() == null ? "" : row.getFac().trim();

			usage.totalByFac.merge(fac, row.getKwh(), BigDecimal::add);

			if (row.getSolar() != null && row.getSolar() == 1) {
				usage.solar = usage.solar.add(row.getKwh());
			} else {
				usage.grid = usage.grid.add(row.getKwh());

				if (row.getBoxDeviceId() != null && !row.getBoxDeviceId().isBlank()) {
					usage.gridByMeter.merge(
							new MeterKey(fac, row.getBoxDeviceId().trim()), row.getKwh(), BigDecimal::add);
				}
			}
		}

		return hours;
	}

	// ---------------------------------------------------------------------
	// Sections
	// ---------------------------------------------------------------------

	// grid + solar kWh of the hours of the window that have a tariff version
	private BigDecimal pricedKwh(Map<LocalDateTime, HourUsage> hours, Window window, Optional<Pricing> pricing) {
		if (pricing.isEmpty()) {
			return BigDecimal.ZERO;
		}

		return sum(hours.entrySet().stream()
				.filter(entry -> window.contains(entry.getKey()) && !pricing.get().shares(entry.getKey()).isEmpty())
				.map(entry -> entry.getValue().total())
				.toList());
	}

	// some hour of the window with kWh has no price (no version that day)
	private boolean priceMissing(Map<LocalDateTime, HourUsage> hours, Window window, Optional<Pricing> pricing) {
		return hours.entrySet().stream()
				.filter(entry -> window.contains(entry.getKey()) && entry.getValue().total().signum() != 0)
				.anyMatch(entry -> pricing.isEmpty() || pricing.get().shares(entry.getKey()).isEmpty());
	}

	/*
	 * kWh of EVERY hour with data, priced or not:
	 * - SOLAR: all solar kWh
	 * - HIGH_PEAK / NORMAL / LOW_PEAK: grid kWh of hours with a tariff version,
	 *   split by that version's time windows
	 * - UNPRICED: grid kWh of hours without a version (no band can be known);
	 *   only listed when such hours exist, rate / usd null
	 * USD (and rate = usd / priced kWh) only from priced hours; a band with no
	 * priced hour has usd / rate null. Hours without price -> priceMissing.
	 */
	private List<Supply> supplyMix(Map<LocalDateTime, HourUsage> hours, Window window, Optional<Pricing> pricing) {
		Map<Band, BigDecimal> kwhByBand = new EnumMap<>(Band.class);
		// kWh of priced hours / their USD, per band (rate base)
		Map<Band, BigDecimal> pricedKwhByBand = new EnumMap<>(Band.class);
		Map<Band, BigDecimal> usdByBand = new EnumMap<>(Band.class);

		for (Band band : Band.values()) {
			kwhByBand.put(band, BigDecimal.ZERO);
		}

		hours.forEach((hourAt, usage) -> {
			if (!window.contains(hourAt)) {
				return;
			}

			kwhByBand.merge(Band.SOLAR, usage.solar, BigDecimal::add);

			List<TouShare> shares = pricing.map(p -> p.shares(hourAt)).orElse(List.of());

			if (shares.isEmpty()) {
				kwhByBand.merge(Band.UNPRICED, usage.grid, BigDecimal::add);
				return;
			}

			Pricing p = pricing.get();
			pricedKwhByBand.merge(Band.SOLAR, usage.solar, BigDecimal::add);

			for (TouShare share : shares) {
				Band band = Band.valueOf(share.band().name());
				BigDecimal gridKwh = usage.grid.multiply(share.fraction());

				kwhByBand.merge(band, gridKwh, BigDecimal::add);
				pricedKwhByBand.merge(band, gridKwh, BigDecimal::add);
				usdByBand.merge(band, p.gridUsd(usage.grid, share), BigDecimal::add);
				usdByBand.merge(Band.SOLAR, p.solarUsd(usage.solar, share), BigDecimal::add);
			}
		});

		BigDecimal totalKwh = sum(kwhByBand.values().stream().toList());
		List<Supply> mix = new ArrayList<>(Band.values().length);

		for (Band band : Band.values()) {
			BigDecimal bandKwh = kwhByBand.get(band);

			if (band == Band.UNPRICED && bandKwh.signum() == 0) {
				continue;
			}

			BigDecimal bandUsd = usdByBand.get(band);

			mix.add(new Supply(
					band.name(),
					kwh(bandKwh),
					sharePct(bandKwh, totalKwh),
					bandUsd == null ? null : rate(bandUsd, pricedKwhByBand.get(band)),
					bandUsd == null ? null : usd(bandUsd)
			));
		}

		return mix;
	}

	private Forecast forecast(
			Map<LocalDateTime, HourUsage> hours,
			PowerUsagePeriod period,
			LocalDate date,
			LocalDate today,
			boolean running,
			Window current,
			LocalDateTime monthStart,
			LocalDateTime prevMonthStart
	) {
		LocalDateTime monthEnd = monthStart.plusMonths(1);
		Window monthToDate = new Window(monthStart, current.to());
		BigDecimal monthToDateKwh = totalKwh(hours, monthToDate);

		long elapsedHours = monthToDate.hours();
		long monthHours = ChronoUnit.HOURS.between(monthStart, monthEnd);

		BigDecimal projected;

		if (!monthToDate.to().isBefore(monthEnd)) {
			projected = monthToDateKwh;
		} else if (elapsedHours <= 0) {
			projected = null;
		} else {
			projected = monthToDateKwh
					.multiply(BigDecimal.valueOf(monthHours))
					.divide(BigDecimal.valueOf(elapsedHours), 6, RoundingMode.HALF_UP);
		}

		int daysInMonth = date.lengthOfMonth();
		int dayOfMonth = period == PowerUsagePeriod.DAY
				? date.getDayOfMonth()
				: running ? today.getDayOfMonth() : daysInMonth;

		BigDecimal prevMonthKwh = totalKwh(hours, new Window(prevMonthStart, monthStart));

		return new Forecast(
				kwh(monthToDateKwh),
				projected == null ? null : kwh(projected),
				dayOfMonth,
				daysInMonth,
				projected == null ? null : changePct(projected, prevMonthKwh)
		);
	}

	// kWh desc
	private List<Factory> byFactory(
			Map<LocalDateTime, HourUsage> hours,
			Window current,
			Window previous,
			BigDecimal totalKwh
	) {
		Map<String, BigDecimal> currentByFac = new TreeMap<>();
		Map<String, BigDecimal> previousByFac = new TreeMap<>();

		hours.forEach((hourAt, usage) -> {
			if (current.contains(hourAt)) {
				usage.totalByFac.forEach((fac, value) -> currentByFac.merge(fac, value, BigDecimal::add));
			}

			if (previous.contains(hourAt)) {
				usage.totalByFac.forEach((fac, value) -> previousByFac.merge(fac, value, BigDecimal::add));
			}
		});

		TreeSet<String> facs = new TreeSet<>(currentByFac.keySet());
		facs.addAll(previousByFac.keySet());

		return facs.stream()
				.map(fac -> {
					BigDecimal kwh = currentByFac.getOrDefault(fac, BigDecimal.ZERO);
					BigDecimal prevKwh = previousByFac.getOrDefault(fac, BigDecimal.ZERO);

					return new Factory(fac, kwh(kwh), kwh(prevKwh), sharePct(kwh, totalKwh), changePct(kwh, prevKwh));
				})
				.sorted(Comparator.comparing(Factory::kwh).reversed().thenComparing(Factory::facId))
				.toList();
	}

	/*
	 * Grid kWh by use category (ElectricBoxCategoryService = sheet
	 * ElectricBoxUse): one item per category except SOLAR, always in enum
	 * order (zeros when no meter). Meters missing from the file (or marked
	 * SOLAR there while being grid meters) count as OTHER. Each item has the
	 * fac -> meter tree of the meters with kWh in the current or previous
	 * period. sharePct = share of the grid kWh of the current period.
	 */
	private List<Purpose> byPurpose(
			Map<LocalDateTime, HourUsage> hours,
			Window current,
			Window previous,
			LocalDate last7First
	) {
		Map<MeterKey, MeterSums> sums = new HashMap<>();
		BigDecimal gridKwh = BigDecimal.ZERO;

		for (Map.Entry<LocalDateTime, HourUsage> entry : hours.entrySet()) {
			LocalDateTime hourAt = entry.getKey();
			boolean inCurrent = current.contains(hourAt);
			boolean inPrevious = previous.contains(hourAt);
			long day = ChronoUnit.DAYS.between(last7First, hourAt.toLocalDate());
			boolean inLast7 = day >= 0 && day < LAST_DAYS;

			if (inCurrent) {
				gridKwh = gridKwh.add(entry.getValue().grid);
			}

			if (!inCurrent && !inPrevious && !inLast7) {
				continue;
			}

			entry.getValue().gridByMeter.forEach((meter, value) -> {
				MeterSums s = sums.computeIfAbsent(meter, key -> new MeterSums());

				if (inCurrent) {
					s.current = s.current.add(value);
				}
				if (inPrevious) {
					s.previous = s.previous.add(value);
				}
				if (inLast7) {
					s.days[(int) day] = s.days[(int) day].add(value);
				}
			});
		}

		Map<ElectricBoxCategoryService.Category, List<MeterKey>> byCategory =
				new EnumMap<>(ElectricBoxCategoryService.Category.class);

		sums.forEach((meter, s) -> byCategory
				.computeIfAbsent(categoryOf(meter), key -> new ArrayList<>())
				.add(meter));

		List<Purpose> result = new ArrayList<>();

		for (ElectricBoxCategoryService.Category category : ElectricBoxCategoryService.Category.values()) {
			if (category == ElectricBoxCategoryService.Category.SOLAR) {
				continue;
			}

			List<MeterKey> meters = byCategory.getOrDefault(category, List.of());

			BigDecimal kwh = sum(meters.stream().map(m -> sums.get(m).current).toList());
			BigDecimal prevKwh = sum(meters.stream().map(m -> sums.get(m).previous).toList());

			List<BigDecimal> last7 = new ArrayList<>(LAST_DAYS);
			for (int i = 0; i < LAST_DAYS; i++) {
				final int d = i;
				last7.add(kwh(sum(meters.stream().map(m -> sums.get(m).days[d]).toList())));
			}

			// fac -> meters with kWh in the current or previous period
			Map<String, List<MeterKey>> byFac = new TreeMap<>();
			meters.stream()
					.filter(m -> sums.get(m).current.signum() != 0 || sums.get(m).previous.signum() != 0)
					.forEach(m -> byFac.computeIfAbsent(m.fac(), key -> new ArrayList<>()).add(m));

			List<PowerUsageResponseDto.PurposeFactory> factories = new ArrayList<>(byFac.size());

			byFac.forEach((fac, facMeters) -> {
				BigDecimal facKwh = sum(facMeters.stream().map(m -> sums.get(m).current).toList());
				BigDecimal facPrev = sum(facMeters.stream().map(m -> sums.get(m).previous).toList());

				List<PowerUsageResponseDto.PurposeMeter> meterDtos = facMeters.stream()
						.sorted(Comparator
								.comparing((MeterKey m) -> sums.get(m).current).reversed()
								.thenComparing(MeterKey::boxDeviceId))
						.map(m -> {
							MeterSums s = sums.get(m);
							var info = categoryService.of(m.boxDeviceId());

							return new PowerUsageResponseDto.PurposeMeter(
									m.boxDeviceId(),
									info.map(ElectricBoxCategoryService.BoxCategory::label).orElse(m.boxDeviceId()),
									info.map(ElectricBoxCategoryService.BoxCategory::costCenter).orElse(null),
									kwh(s.current),
									kwh(s.previous),
									changePct(s.current, s.previous)
							);
						})
						.toList();

				factories.add(new PowerUsageResponseDto.PurposeFactory(
						fac, kwh(facKwh), kwh(facPrev), changePct(facKwh, facPrev), meterDtos));
			});

			long meterCount = factories.stream().mapToLong(f -> f.meters().size()).sum();

			result.add(new Purpose(
					category.name(),
					category.label(),
					meterCount + " meter(s) · sheet ElectricBoxUse",
					kwh(kwh),
					kwh(prevKwh),
					changePct(kwh, prevKwh),
					sharePct(kwh, gridKwh),
					last7,
					factories
			));
		}

		return result;
	}

	// category of a grid meter; unknown / SOLAR-marked grid meter -> OTHER
	private ElectricBoxCategoryService.Category categoryOf(MeterKey meter) {
		return categoryService.of(meter.boxDeviceId())
				.map(ElectricBoxCategoryService.BoxCategory::category)
				.filter(c -> c != ElectricBoxCategoryService.Category.SOLAR)
				.orElse(ElectricBoxCategoryService.Category.OTHER);
	}

	private List<DayTotal> last7(Map<LocalDateTime, HourUsage> hours, LocalDate first) {
		List<DayTotal> days = new ArrayList<>(LAST_DAYS);

		for (int i = 0; i < LAST_DAYS; i++) {
			LocalDate day = first.plusDays(i);
			days.add(new DayTotal(day.toString(), kwh(totalKwh(hours, dayWindow(day)))));
		}

		return days;
	}

	// ---------------------------------------------------------------------
	// Helpers
	// ---------------------------------------------------------------------

	private Window dayWindow(LocalDate day) {
		return new Window(day.atStartOfDay(), day.plusDays(1).atStartOfDay());
	}

	// grid + solar
	private BigDecimal totalKwh(Map<LocalDateTime, HourUsage> hours, Window window) {
		return sumKwh(hours, window, HourUsage::total);
	}

	private BigDecimal sumKwh(
			Map<LocalDateTime, HourUsage> hours,
			Window window,
			Function<HourUsage, BigDecimal> value
	) {
		BigDecimal total = BigDecimal.ZERO;

		for (Map.Entry<LocalDateTime, HourUsage> entry : hours.entrySet()) {
			if (window.contains(entry.getKey())) {
				total = total.add(value.apply(entry.getValue()));
			}
		}

		return total;
	}

	// null when previous is 0
	private BigDecimal changePct(BigDecimal current, BigDecimal previous) {
		if (previous == null || previous.signum() == 0) {
			return null;
		}

		return current.subtract(previous)
				.multiply(HUNDRED)
				.divide(previous, 1, RoundingMode.HALF_UP);
	}

	private BigDecimal sharePct(BigDecimal part, BigDecimal total) {
		if (total == null || total.signum() == 0) {
			return null;
		}

		return part.multiply(HUNDRED).divide(total, 1, RoundingMode.HALF_UP);
	}

	// USD/kWh, null when kwh is 0
	private BigDecimal rate(BigDecimal usd, BigDecimal kwh) {
		if (kwh == null || kwh.signum() == 0) {
			return null;
		}

		return usd.divide(kwh, 4, RoundingMode.HALF_UP);
	}

	private BigDecimal kwh(BigDecimal value) {
		return value.setScale(1, RoundingMode.HALF_UP);
	}

	private BigDecimal usd(BigDecimal value) {
		return value.setScale(2, RoundingMode.HALF_UP);
	}

	private BigDecimal positive(BigDecimal value) {
		return value.signum() < 0 ? BigDecimal.ZERO : value;
	}

	private BigDecimal sum(List<BigDecimal> values) {
		return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	private LocalDateTime min(LocalDateTime first, LocalDateTime second) {
		return first.isBefore(second) ? first : second;
	}

	private LocalDateTime max(LocalDateTime first, LocalDateTime second) {
		return first.isAfter(second) ? first : second;
	}

	private String formatTs(LocalDateTime value) {
		return value.atZone(APP_ZONE).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
	}
}
