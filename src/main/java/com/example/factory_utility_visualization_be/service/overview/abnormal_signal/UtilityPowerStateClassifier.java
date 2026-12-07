package com.example.factory_utility_visualization_be.service.overview.abnormal_signal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Phân loại {@link UtilityPowerState} của 1 box device từ các giá trị dòng (A) và áp (V).
 *
 * <p>Ngưỡng cấu hình được (application.yml, có mặc định):
 * <pre>
 * utility.signal-health.zero-current-a: 0.5     # I &lt;= 0.5 A coi như 0
 * utility.signal-health.zero-voltage-v: 10      # V &lt;= 10 V coi như 0
 * utility.signal-health.live-voltage-min-v: 150 # V &gt;= 150 V coi như có điện (200/220/380/400)
 * </pre>
 */
@Component
public class UtilityPowerStateClassifier {

	private final BigDecimal zeroCurrentA;
	private final BigDecimal zeroVoltageV;
	private final BigDecimal liveVoltageMinV;

	public UtilityPowerStateClassifier(
			@Value("${utility.signal-health.zero-current-a:0.5}") BigDecimal zeroCurrentA,
			@Value("${utility.signal-health.zero-voltage-v:10}") BigDecimal zeroVoltageV,
			@Value("${utility.signal-health.live-voltage-min-v:150}") BigDecimal liveVoltageMinV
	) {
		this.zeroCurrentA = zeroCurrentA;
		this.zeroVoltageV = zeroVoltageV;
		this.liveVoltageMinV = liveVoltageMinV;
	}

	/** Mặc định (dùng trong test / khi không có Spring). */
	public static UtilityPowerStateClassifier defaults() {
		return new UtilityPowerStateClassifier(
				new BigDecimal("0.5"), new BigDecimal("10"), new BigDecimal("150"));
	}

	public static boolean isCurrentUnit(String unit) {
		return "A".equals(normalize(unit));
	}

	public static boolean isVoltageUnit(String unit) {
		return "V".equals(normalize(unit));
	}

	public static boolean isEnergyUnit(String unit) {
		return "KWH".equals(normalize(unit));
	}

	/** Phân loại từ danh sách (unit, value) của cùng 1 box device. */
	public <T> UtilityPowerState classify(
			Collection<T> signals,
			java.util.function.Function<T, String> unitOf,
			java.util.function.Function<T, BigDecimal> valueOf
	) {
		List<BigDecimal> currents = new ArrayList<>();
		List<BigDecimal> voltages = new ArrayList<>();
		for (T signal : signals) {
			String unit = unitOf.apply(signal);
			BigDecimal value = valueOf.apply(signal);
			if (value == null) {
				continue;
			}
			if (isCurrentUnit(unit)) {
				currents.add(value);
			} else if (isVoltageUnit(unit)) {
				voltages.add(value);
			}
		}
		return classify(currents, voltages);
	}

	public UtilityPowerState classify(List<BigDecimal> currents, List<BigDecimal> voltages) {
		List<BigDecimal> i = currents.stream().filter(Objects::nonNull).toList();
		List<BigDecimal> v = voltages.stream().filter(Objects::nonNull).toList();

		if (i.isEmpty()) {
			return UtilityPowerState.UNKNOWN;
		}

		boolean anyCurrent = i.stream().anyMatch(value -> value.abs().compareTo(zeroCurrentA) > 0);
		if (anyCurrent) {
			return UtilityPowerState.RUNNING;
		}

		// I = 0 trên mọi pha: xét điện áp để phân biệt máy dừng / SCADA lỗi.
		if (v.isEmpty()) {
			return UtilityPowerState.UNKNOWN;
		}
		if (v.stream().allMatch(value -> value.abs().compareTo(zeroVoltageV) <= 0)) {
			return UtilityPowerState.SCADA_FAULT;
		}
		if (v.stream().anyMatch(value -> value.compareTo(liveVoltageMinV) >= 0)) {
			return UtilityPowerState.STOPPED;
		}
		return UtilityPowerState.UNKNOWN;
	}

	private static String normalize(String value) {
		return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
	}
}
