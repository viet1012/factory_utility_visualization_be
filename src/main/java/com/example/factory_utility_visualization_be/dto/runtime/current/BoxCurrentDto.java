package com.example.factory_utility_visualization_be.dto.runtime.current;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Live current of one cabinet (GET /api/utility/box-current).
 *
 * currentA     = highest phase (the phase that trips the breaker first)
 * loadPct      = currentA / ratedCurrentA * 100, null when no rating
 * imbalancePct = max |phase - avg| / avg * 100 (NEMA / IEC current unbalance),
 *                null with < 2 phases
 * status       = OK | WARN (>= warnPct) | ALARM (>= alarmPct)
 *                | STALE (last value older than utility.box-current.stale-minutes)
 *                | NO_DATA (no current signal / no value yet)
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BoxCurrentDto {

	public enum Status {
		OK, WARN, ALARM, STALE, NO_DATA
	}

	private String fac;
	private String boxId;
	private String boxName;
	private String cate;
	private String area;
	private String sourceBox;

	private Integer voltageV;
	private BigDecimal ratedCurrentA;
	private BigDecimal warnPct;
	private BigDecimal alarmPct;

	private BigDecimal currentA;
	private BigDecimal avgCurrentA;
	private BigDecimal loadPct;
	private BigDecimal imbalancePct;

	private Status status;
	private LocalDateTime recordedAt;

	private List<PhaseDto> phases;

	@Data
	@Builder
	@NoArgsConstructor
	@AllArgsConstructor
	public static class PhaseDto {
		// L1 / L2 / L3, or I1.. when the para has no E_CurN cate_id
		private String phase;
		private String boxDeviceId;
		private String plcAddress;
		private BigDecimal value;
		private LocalDateTime recordedAt;
	}
}
