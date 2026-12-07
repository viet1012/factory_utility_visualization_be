package com.example.factory_utility_visualization_be.service.overview.abnormal_signal;

import com.example.factory_utility_visualization_be.dto.overview.abnormal_signal.UtilitySignalEvaluation;
import com.example.factory_utility_visualization_be.model.F2UtilityAlertMaster;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class UtilityAlertEvaluationService {

	private final Clock clock;

	public UtilityAlertEvaluationService() {
		this(Clock.systemDefaultZone());
	}

	UtilityAlertEvaluationService(Clock clock) {
		this.clock = clock;
	}

	public UtilitySignalEvaluation evaluate(
			UtilitySignalSnapshot signal,
			List<F2UtilityAlertMaster> rules,
			Map<Integer, UtilitySignalWindowStats> windowStats
	) {
		return evaluate(signal, rules, windowStats, LocalDateTime.now(clock));
	}

	public UtilitySignalEvaluation evaluate(
			UtilitySignalSnapshot signal,
			List<F2UtilityAlertMaster> rules,
			Map<Integer, UtilitySignalWindowStats> windowStats,
			LocalDateTime evaluationAt
	) {
		return evaluate(signal, rules, windowStats, evaluationAt, UtilityPowerState.UNKNOWN);
	}

	public UtilitySignalEvaluation evaluate(
			UtilitySignalSnapshot signal,
			List<F2UtilityAlertMaster> rules,
			Map<Integer, UtilitySignalWindowStats> windowStats,
			UtilityPowerState powerState
	) {
		return evaluate(signal, rules, windowStats, LocalDateTime.now(clock), powerState);
	}

	/**
	 * Đánh giá 1 signal, có xét trạng thái điện của box device ({@link UtilityPowerState}).
	 *
	 * <p>Chỉ rule STUCK (giá trị đứng yên) bị diễn giải lại:
	 * <ul>
	 *   <li>STOPPED (I = 0, V có điện) và giá trị khác 0 → máy dừng, không báo NG,
	 *       status {@value #STATUS_STOPPED}.</li>
	 *   <li>SCADA_FAULT (I = 0, V = 0) → vẫn NG, mô tả rõ lỗi tủ SCADA / chương trình.</li>
	 * </ul>
	 * Các rule khác (THRESHOLD, JUMP, NO_DATA) giữ nguyên.
	 */
	public UtilitySignalEvaluation evaluate(
			UtilitySignalSnapshot signal,
			List<F2UtilityAlertMaster> rules,
			Map<Integer, UtilitySignalWindowStats> windowStats,
			LocalDateTime evaluationAt,
			UtilityPowerState powerState
	) {
		BigDecimal jumpSize = signal.currentValue() == null || signal.prevValue() == null
				? null
				: signal.currentValue().subtract(signal.prevValue()).abs();

		boolean reinterpretStuck = powerState == UtilityPowerState.STOPPED
				|| powerState == UtilityPowerState.SCADA_FAULT;

		F2UtilityAlertMaster matched = rules.stream()
				.filter(rule -> !reinterpretStuck || !isStuck(rule))
				.filter(rule -> isTriggered(signal, rule, windowStats, evaluationAt))
				.findFirst()
				.orElse(null);

		if (matched == null && reinterpretStuck) {
			F2UtilityAlertMaster stuck = rules.stream()
					.filter(this::isStuck)
					.filter(rule -> isTriggered(signal, rule, windowStats, evaluationAt))
					.findFirst()
					.orElse(null);

			if (stuck != null) {
				if (powerState == UtilityPowerState.SCADA_FAULT) {
					return result(signal, jumpSize, true, statusOf(stuck),
							DESC_SCADA_FAULT, stuck.getRuleType(), stuck.getAlertLevel());
				}
				// STOPPED: kWh = 0 mà đứng yên thì không phải "máy dừng" -> vẫn NG.
				if (signal.currentValue() != null && signal.currentValue().signum() != 0) {
					return result(signal, jumpSize, false, STATUS_STOPPED,
							DESC_STOPPED, stuck.getRuleType(), null);
				}
				return result(signal, jumpSize, true, statusOf(stuck),
						descriptionOf(stuck), stuck.getRuleType(), stuck.getAlertLevel());
			}
		}

		return result(signal, jumpSize,
				matched != null,
				matched == null ? "OK" : statusOf(matched),
				matched == null ? "Normal" : descriptionOf(matched),
				matched == null ? null : matched.getRuleType(),
				matched == null ? null : matched.getAlertLevel());
	}

	/** Status cho signal đứng yên vì máy dừng (không phải NG). */
	public static final String STATUS_STOPPED = "STOPPED";

	static final String DESC_STOPPED =
			"Machine stopped (I = 0, voltage present) - value not changing is normal";

	static final String DESC_SCADA_FAULT =
			"I = 0 and V = 0 - SCADA panel or program error (no measurement)";

	private boolean isStuck(F2UtilityAlertMaster rule) {
		return "STUCK".equals(normalize(rule.getRuleType()));
	}

	private UtilitySignalEvaluation result(
			UtilitySignalSnapshot signal,
			BigDecimal jumpSize,
			boolean alert,
			String status,
			String description,
			String ruleType,
			String alertLevel
	) {
		return new UtilitySignalEvaluation(
				signal.fac(), signal.scadaId(), signal.cate(), signal.paraId(),
				signal.parameterCode(), signal.signalName(), signal.unit(),
				signal.boxDeviceId(), signal.plcAddress(), signal.recordedAt(),
				signal.currentValue(), signal.prevValue(), jumpSize,
				alert, status, description, ruleType, alertLevel);
	}

	private boolean isTriggered(
			UtilitySignalSnapshot signal,
			F2UtilityAlertMaster rule,
			Map<Integer, UtilitySignalWindowStats> windowStats,
			LocalDateTime evaluationAt
	) {
		if (!Boolean.TRUE.equals(rule.getIsActive()) || rule.getRuleType() == null) {
			return false;
		}

		return switch (normalize(rule.getRuleType())) {
			case "THRESHOLD" -> thresholdTriggered(signal.currentValue(), rule);
			case "JUMP" -> jumpTriggered(signal, rule);
			case "STUCK" -> isStuckTriggered(rule, windowStats);
			case "NO_DATA" -> noDataTriggered(signal.recordedAt(), rule.getWindowMinutes(), evaluationAt);
			default -> false;
		};
	}

	private boolean thresholdTriggered(BigDecimal actual, F2UtilityAlertMaster rule) {
		if (actual == null) {
			return false;
		}
		return switch (normalize(rule.getCompareOperator())) {
			case "GT" -> compare(actual, rule.getMaxValue(), value -> value > 0);
			case "GTE" -> compare(actual, rule.getMaxValue(), value -> value >= 0);
			case "LT" -> compare(actual, rule.getMinValue(), value -> value < 0);
			case "LTE" -> compare(actual, rule.getMinValue(), value -> value <= 0);
			case "OUTSIDE_RANGE" -> rule.getMinValue() != null && rule.getMaxValue() != null
					&& (actual.compareTo(rule.getMinValue()) < 0 || actual.compareTo(rule.getMaxValue()) > 0);
			default -> false;
		};
	}

	private boolean jumpTriggered(UtilitySignalSnapshot signal, F2UtilityAlertMaster rule) {
		if (!"DIFF".equals(normalize(rule.getAggregateType()))
				|| signal.currentValue() == null || signal.prevValue() == null) {
			return false;
		}
		BigDecimal diff = signal.currentValue().subtract(signal.prevValue()).abs();
		return compareByOperator(diff, rule.getThresholdValue(), rule.getCompareOperator());
	}

	private boolean isStuckTriggered(
			F2UtilityAlertMaster rule,
			Map<Integer, UtilitySignalWindowStats> windowStats
	) {
		if (!"RANGE".equals(normalize(rule.getAggregateType())) || rule.getWindowMinutes() == null) {
			return false;
		}
		UtilitySignalWindowStats stats = windowStats.get(rule.getWindowMinutes());
		if (stats == null || stats.sampleCount() == 0 || stats.minValue() == null || stats.maxValue() == null) {
			return false;
		}
		BigDecimal range = stats.maxValue().subtract(stats.minValue());
		return compareByOperator(range, rule.getThresholdValue(), rule.getCompareOperator());
	}

	private boolean noDataTriggered(
			LocalDateTime recordedAt,
			Integer windowMinutes,
			LocalDateTime evaluationAt
	) {
		if (recordedAt == null) {
			return true;
		}
		return windowMinutes != null && windowMinutes > 0
				&& Duration.between(recordedAt, evaluationAt)
				.compareTo(Duration.ofMinutes(windowMinutes)) > 0;
	}

	private boolean compareByOperator(BigDecimal actual, BigDecimal threshold, String operator) {
		return switch (normalize(operator)) {
			case "GT" -> compare(actual, threshold, value -> value > 0);
			case "GTE" -> compare(actual, threshold, value -> value >= 0);
			case "LT" -> compare(actual, threshold, value -> value < 0);
			case "LTE" -> compare(actual, threshold, value -> value <= 0);
			default -> false;
		};
	}

	private boolean compare(BigDecimal actual, BigDecimal expected, IntCondition condition) {
		return expected != null && condition.test(actual.compareTo(expected));
	}

	private String statusOf(F2UtilityAlertMaster rule) {
		return rule.getAlertLevel() == null || rule.getAlertLevel().isBlank()
				? normalize(rule.getRuleType())
				: rule.getAlertLevel();
	}

	private String descriptionOf(F2UtilityAlertMaster rule) {
		return rule.getAlertDescription() == null || rule.getAlertDescription().isBlank()
				? rule.getRuleName()
				: rule.getAlertDescription();
	}

	private String normalize(String value) {
		return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
	}

	@FunctionalInterface
	private interface IntCondition {
		boolean test(int value);
	}
}
