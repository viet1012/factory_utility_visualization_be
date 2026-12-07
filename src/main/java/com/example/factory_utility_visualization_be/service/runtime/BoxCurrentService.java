package com.example.factory_utility_visualization_be.service.runtime;

import com.example.factory_utility_visualization_be.dto.runtime.current.BoxCurrentDto;
import com.example.factory_utility_visualization_be.dto.runtime.current.BoxCurrentDto.PhaseDto;
import com.example.factory_utility_visualization_be.dto.runtime.current.BoxCurrentDto.Status;
import com.example.factory_utility_visualization_be.repository.runtime.BoxCurrentRepo;
import com.example.factory_utility_visualization_be.repository.runtime.projection.BoxCurrentSignalProjection;
import com.example.factory_utility_visualization_be.service.util.FacilityValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Live current + load % of the cabinets in F2_Utility_Box_Master
 * (voltage / rated current from UTILITI.xlsx).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BoxCurrentService {

	private static final Pattern PHASE_CATE = Pattern.compile("^E_CUR(\\d+)$");
	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	private static final BigDecimal DEFAULT_WARN_PCT = BigDecimal.valueOf(80);
	private static final BigDecimal DEFAULT_ALARM_PCT = BigDecimal.valueOf(100);

	private final BoxCurrentRepo repo;

	@Value("${utility.box-current.stale-minutes:30}")
	private long staleMinutes;

	public List<BoxCurrentDto> getBoxCurrents(String facId) {
		String fac = FacilityValidator.normalizeOptionalOrNull(facId);

		List<BoxCurrentSignalProjection> rows;

		try {
			rows = repo.findLatestCurrents(fac);
		} catch (DataAccessException e) {
			// table not created yet (docs/sql/F2_Utility_Box_Master.sql): the
			// screen keeps working without the current line
			log.warn("box-current: cannot read F2_Utility_Box_Master: {}", e.getMostSpecificCause().getMessage());
			return List.of();
		}

		Map<String, List<BoxCurrentSignalProjection>> byBox = new LinkedHashMap<>();

		for (BoxCurrentSignalProjection row : rows) {
			byBox.computeIfAbsent(row.getBoxId(), key -> new ArrayList<>()).add(row);
		}

		LocalDateTime staleBefore = LocalDateTime.now().minusMinutes(staleMinutes);

		return byBox.values().stream()
				.map(boxRows -> toDto(boxRows, staleBefore))
				.toList();
	}

	private BoxCurrentDto toDto(List<BoxCurrentSignalProjection> rows, LocalDateTime staleBefore) {
		BoxCurrentSignalProjection head = rows.get(0);

		List<PhaseDto> phases = new ArrayList<>();
		int unnamed = 0;

		for (BoxCurrentSignalProjection row : rows) {
			if (row.getPlcAddress() == null) {
				continue; // box without current signal (OUTER APPLY empty)
			}

			String phase = phaseName(row.getCateId());

			if (phase == null) {
				phase = "I" + (++unnamed);
			}

			phases.add(PhaseDto.builder()
					.phase(phase)
					.boxDeviceId(row.getBoxDeviceId())
					.plcAddress(row.getPlcAddress())
					.value(row.getValue())
					.recordedAt(row.getRecordedAt())
					.build());
		}

		List<BigDecimal> values = phases.stream()
				.map(PhaseDto::getValue)
				.filter(v -> v != null)
				.toList();

		LocalDateTime recordedAt = phases.stream()
				.map(PhaseDto::getRecordedAt)
				.filter(t -> t != null)
				.max(LocalDateTime::compareTo)
				.orElse(null);

		BigDecimal max = values.stream().max(BigDecimal::compareTo).orElse(null);
		BigDecimal min = values.stream().min(BigDecimal::compareTo).orElse(null);
		BigDecimal avg = values.isEmpty()
				? null
				: values.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
						.divide(BigDecimal.valueOf(values.size()), 2, RoundingMode.HALF_UP);

		BigDecimal rated = head.getRatedCurrentA();
		BigDecimal loadPct = (max != null && rated != null && rated.signum() > 0)
				? max.multiply(HUNDRED).divide(rated, 1, RoundingMode.HALF_UP)
				: null;

		// NEMA / IEC current unbalance: largest deviation from the average / average
		BigDecimal imbalancePct = null;

		if (values.size() >= 2 && avg != null && avg.signum() > 0) {
			BigDecimal deviation = max.subtract(avg).max(avg.subtract(min));
			imbalancePct = deviation.multiply(HUNDRED).divide(avg, 1, RoundingMode.HALF_UP);
		}

		BigDecimal warnPct = head.getWarnPct() == null ? DEFAULT_WARN_PCT : head.getWarnPct();
		BigDecimal alarmPct = head.getAlarmPct() == null ? DEFAULT_ALARM_PCT : head.getAlarmPct();

		return BoxCurrentDto.builder()
				.fac(head.getFac())
				.boxId(head.getBoxId())
				.boxName(head.getBoxName())
				.cate(head.getCate())
				.area(head.getArea())
				.sourceBox(head.getSourceBox())
				.voltageV(head.getVoltageV())
				.ratedCurrentA(rated)
				.warnPct(warnPct)
				.alarmPct(alarmPct)
				.currentA(max == null ? null : max.setScale(1, RoundingMode.HALF_UP))
				.avgCurrentA(avg)
				.loadPct(loadPct)
				.imbalancePct(imbalancePct)
				.status(status(max, recordedAt, staleBefore, loadPct, warnPct, alarmPct))
				.recordedAt(recordedAt)
				.phases(phases)
				.build();
	}

	static Status status(
			BigDecimal current,
			LocalDateTime recordedAt,
			LocalDateTime staleBefore,
			BigDecimal loadPct,
			BigDecimal warnPct,
			BigDecimal alarmPct
	) {
		if (current == null || recordedAt == null) {
			return Status.NO_DATA;
		}
		if (recordedAt.isBefore(staleBefore)) {
			return Status.STALE;
		}
		if (loadPct == null) {
			return Status.OK;
		}
		if (loadPct.compareTo(alarmPct) >= 0) {
			return Status.ALARM;
		}
		if (loadPct.compareTo(warnPct) >= 0) {
			return Status.WARN;
		}
		return Status.OK;
	}

	// E_Cur1 -> L1 ...; anything else -> null
	static String phaseName(String cateId) {
		if (cateId == null) {
			return null;
		}

		Matcher matcher = PHASE_CATE.matcher(cateId.trim().toUpperCase(Locale.ROOT));

		return matcher.matches() ? "L" + matcher.group(1) : null;
	}
}
