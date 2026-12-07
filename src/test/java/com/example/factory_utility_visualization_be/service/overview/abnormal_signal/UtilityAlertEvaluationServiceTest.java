package com.example.factory_utility_visualization_be.service.overview.abnormal_signal;

import com.example.factory_utility_visualization_be.dto.overview.abnormal_signal.UtilitySignalEvaluation;
import com.example.factory_utility_visualization_be.model.F2UtilityAlertMaster;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UtilityAlertEvaluationServiceTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 21, 12, 0);
	private final UtilityAlertEvaluationService service = new UtilityAlertEvaluationService(
			Clock.fixed(Instant.parse("2026-09-21T12:00:00Z"), ZoneOffset.UTC));

	@Test
	void temperatureGtThresholdHonorsExclusiveBoundary() {
		F2UtilityAlertMaster rule = threshold("E_Temp", "GT", null, "60");

		assertThat(evaluate("59", "58", List.of(rule), Map.of()).alert()).isFalse();
		assertThat(evaluate("60", "59", List.of(rule), Map.of()).alert()).isFalse();
		assertThat(evaluate("60.1", "60", List.of(rule), Map.of()).alert()).isTrue();
	}

	@Test
	void temperatureJumpUsesAbsoluteDifferenceAndConfiguredThreshold() {
		F2UtilityAlertMaster jump = rule("E_Temp", "JUMP", "GT", "10", null);
		jump.setAggregateType("DIFF");

		assertThat(evaluate("31", "20", List.of(jump), Map.of()).alert()).isTrue();
		assertThat(evaluate("29", "20", List.of(jump), Map.of()).alert()).isFalse();
	}

	@Test
	void temperatureStuckUsesConfiguredWindowRange() {
		F2UtilityAlertMaster stuck = rule("E_Temp", "STUCK", "LTE", "0", 30);
		stuck.setAggregateType("RANGE");

		assertThat(evaluate("20", "20", List.of(stuck),
				Map.of(30, stats("20", "20"))).alert()).isTrue();
		assertThat(evaluate("21", "20", List.of(stuck),
				Map.of(30, stats("20", "21"))).alert()).isFalse();
	}

	@Test
	void temperatureNoDataUsesConfiguredAge() {
		F2UtilityAlertMaster noData = rule("E_Temp", "NO_DATA", null, null, 60);
		UtilitySignalSnapshot old = snapshot("20", "20", NOW.minusMinutes(61), "E_Temp");

		assertThat(service.evaluate(old, List.of(noData), Map.of()).alert()).isTrue();
		assertThat(service.evaluate(snapshot("20", "20", NOW.minusMinutes(60), "E_Temp"),
				List.of(noData), Map.of()).alert()).isFalse();
	}

	@Test
	void humidityDoesNotInheritRulesThatAreAbsentFromMaster() {
		F2UtilityAlertMaster humidityThreshold = threshold("E_Humity", "GT", null, "80");

		UtilitySignalEvaluation result = service.evaluate(
				snapshot("70", "1", NOW.minusHours(4), "E_Humity"),
				List.of(humidityThreshold),
				Map.of(30, stats("70", "70")));

		assertThat(result.alert()).isFalse();
		assertThat(result.ruleType()).isNull();
	}

	@Test
	void ltZeroDoesNotAlertAtZero() {
		F2UtilityAlertMaster rule = threshold("E_Cur1", "LT", "0", null);
		assertThat(evaluate("0", "1", List.of(rule), Map.of()).alert()).isFalse();
		assertThat(evaluate("-0.1", "0", List.of(rule), Map.of()).alert()).isTrue();
	}

	// ------------------------------------------------------------
	// STUCK + trạng thái điện (I, V) của box device
	// ------------------------------------------------------------

	private final UtilityPowerStateClassifier classifier = UtilityPowerStateClassifier.defaults();

	@Test
	void classifierDistinguishesRunningStoppedAndScadaFault() {
		assertThat(classifier.classify(decimals("0", "12.5", "0"), decimals("394")))
				.isEqualTo(UtilityPowerState.RUNNING);
		assertThat(classifier.classify(decimals("0", "0.2", "0"), decimals("394", "395", "393")))
				.isEqualTo(UtilityPowerState.STOPPED);
		assertThat(classifier.classify(decimals("0", "0", "0"), decimals("203")))
				.isEqualTo(UtilityPowerState.STOPPED);
		assertThat(classifier.classify(decimals("0", "0", "0"), decimals("0", "0", "0")))
				.isEqualTo(UtilityPowerState.SCADA_FAULT);
		// Không có tín hiệu dòng / áp, hoặc áp lưng chừng -> không kết luận.
		assertThat(classifier.classify(List.of(), decimals("394")))
				.isEqualTo(UtilityPowerState.UNKNOWN);
		assertThat(classifier.classify(decimals("0"), List.of()))
				.isEqualTo(UtilityPowerState.UNKNOWN);
		assertThat(classifier.classify(decimals("0"), decimals("80")))
				.isEqualTo(UtilityPowerState.UNKNOWN);
	}

	@Test
	void energyStuckWhileMachineStoppedIsNotAnAlert() {
		F2UtilityAlertMaster stuck = energyStuck();

		UtilitySignalEvaluation result = service.evaluate(
				snapshot("1900699", "1900699", NOW, "E_Energy"), List.of(stuck),
				Map.of(60, stats("1900699", "1900699")), UtilityPowerState.STOPPED);

		assertThat(result.alert()).isFalse();
		assertThat(result.status()).isEqualTo(UtilityAlertEvaluationService.STATUS_STOPPED);
	}

	@Test
	void energyStuckWithZeroCurrentAndVoltageIsScadaFault() {
		UtilitySignalEvaluation result = service.evaluate(
				snapshot("1900699", "1900699", NOW, "E_Energy"), List.of(energyStuck()),
				Map.of(60, stats("1900699", "1900699")), UtilityPowerState.SCADA_FAULT);

		assertThat(result.alert()).isTrue();
		assertThat(result.description()).isEqualTo(UtilityAlertEvaluationService.DESC_SCADA_FAULT);
	}

	@Test
	void energyStuckWhileRunningOrUnknownStillAlerts() {
		for (UtilityPowerState state : List.of(UtilityPowerState.RUNNING, UtilityPowerState.UNKNOWN)) {
			UtilitySignalEvaluation result = service.evaluate(
					snapshot("1900699", "1900699", NOW, "E_Energy"), List.of(energyStuck()),
					Map.of(60, stats("1900699", "1900699")), state);
			assertThat(result.alert()).as(state.name()).isTrue();
			assertThat(result.description()).isEqualTo("STUCK alert");
		}
	}

	@Test
	void zeroEnergyStuckIsStillAnAlertEvenWhenStopped() {
		UtilitySignalEvaluation result = service.evaluate(
				snapshot("0", "0", NOW, "E_Energy"), List.of(energyStuck()),
				Map.of(60, stats("0", "0")), UtilityPowerState.STOPPED);

		assertThat(result.alert()).isTrue();
	}

	@Test
	void stoppedDoesNotHideOtherRuleTypes() {
		F2UtilityAlertMaster noData = rule("E_Energy", "NO_DATA", null, null, 30);
		UtilitySignalEvaluation result = service.evaluate(
				snapshot("100", "100", NOW.minusMinutes(90), "E_Energy"),
				List.of(energyStuck(), noData),
				Map.of(60, stats("100", "100")), UtilityPowerState.STOPPED);

		assertThat(result.alert()).isTrue();
		assertThat(result.ruleType()).isEqualTo("NO_DATA");
	}

	private F2UtilityAlertMaster energyStuck() {
		F2UtilityAlertMaster stuck = rule("E_Energy", "STUCK", "LTE", "0", 60);
		stuck.setAggregateType("RANGE");
		return stuck;
	}

	private List<BigDecimal> decimals(String... values) {
		return java.util.Arrays.stream(values).map(BigDecimal::new).toList();
	}

	private UtilitySignalEvaluation evaluate(
			String current,
			String previous,
			List<F2UtilityAlertMaster> rules,
			Map<Integer, UtilitySignalWindowStats> stats
	) {
		return service.evaluate(snapshot(current, previous, NOW, rules.get(0).getParameterCode()), rules, stats);
	}

	private UtilitySignalSnapshot snapshot(String current, String previous, LocalDateTime recordedAt, String code) {
		return new UtilitySignalSnapshot("F1", "SCADA", "Electric", 1L, code, "Signal", "unit",
				"device", "D1", recordedAt, decimal(current), decimal(previous));
	}

	private UtilitySignalWindowStats stats(String min, String max) {
		return new UtilitySignalWindowStats(3, decimal(min), decimal(max), null, null);
	}

	private F2UtilityAlertMaster threshold(String code, String operator, String min, String max) {
		F2UtilityAlertMaster rule = rule(code, "THRESHOLD", operator, null, null);
		rule.setMinValue(decimal(min));
		rule.setMaxValue(decimal(max));
		return rule;
	}

	private F2UtilityAlertMaster rule(
			String code, String type, String operator, String threshold, Integer window
	) {
		F2UtilityAlertMaster rule = new F2UtilityAlertMaster();
		rule.setIsActive(true);
		rule.setParameterCode(code);
		rule.setRuleType(type);
		rule.setCompareOperator(operator);
		rule.setThresholdValue(decimal(threshold));
		rule.setWindowMinutes(window);
		rule.setAlertLevel("ALERT");
		rule.setAlertDescription(type + " alert");
		return rule;
	}

	private BigDecimal decimal(String value) {
		return value == null ? null : new BigDecimal(value);
	}
}
