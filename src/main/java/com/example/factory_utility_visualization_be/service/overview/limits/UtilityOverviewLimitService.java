package com.example.factory_utility_visualization_be.service.overview.limits;

import com.example.factory_utility_visualization_be.cache_config.UtilityCacheNames;
import com.example.factory_utility_visualization_be.dto.overview.limits.UtilityOverviewLimitDto;
import com.example.factory_utility_visualization_be.dto.overview.limits.UtilityOverviewLimitsDto;
import com.example.factory_utility_visualization_be.repository.overview.limits.UtilityOverviewLimitRepo;
import com.example.factory_utility_visualization_be.repository.overview.limits.projection.OverviewLimitSignalProjection;
import com.example.factory_utility_visualization_be.service.runtime.UtilityAlertThresholdCacheService;
import com.example.factory_utility_visualization_be.service.runtime.UtilityAlertThresholdCacheService.AlertRule;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Limit lines of the overview (water temperature, compressed air pressure)
 * from F2_Utility_Alert_Master, so the FE does not hard-code them.
 *
 * Per (utility, fac): every active THRESHOLD rule of the cate_ids of the
 * sensors the overview draws (UtilityOverviewLimitRepo), minus trivial
 * rules (low = 0 without high: temperature / pressure are never negative),
 * reduced to the innermost limits like /api/utility/water-check:
 * low = highest low, high = lowest high. KVH = innermost over all facs.
 *
 * Fac_A compressed air is measured by the Fac_B sensor (same mapping as the
 * hourly dashboard SQL, air_fac_match), so Fac_A AIR uses the Fac_B codes.
 *
 * Cached with the alert thresholds (60s).
 */
@Service
@RequiredArgsConstructor
public class UtilityOverviewLimitService {

	private static final ZoneId APP_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

	private static final String KVH = "KVH";
	private static final String FAC_A = "FAC_A";
	private static final String FAC_B = "FAC_B";
	private static final String AIR = "AIR";

	// same NEAR ratio as WaterCheckService
	private static final BigDecimal NEAR_RATIO = new BigDecimal("0.1");

	private final UtilityOverviewLimitRepo repo;
	private final UtilityAlertThresholdCacheService thresholdCache;

	private record Limits(BigDecimal low, BigDecimal high, Integer level, TreeSet<String> codes) {
		boolean isEmpty() {
			return low == null && high == null;
		}
	}

	@Cacheable(
			cacheNames = UtilityCacheNames.ALERT_THRESHOLD,
			key = "'overviewLimits'",
			sync = true
	)
	@Transactional(readOnly = true)
	public UtilityOverviewLimitsDto getOverviewLimits() {
		Map<String, List<AlertRule>> rulesByCode = thresholdCache.findActiveThresholdRulesByCode();

		// utility -> fac (display spelling) -> codes
		Map<String, Map<String, TreeSet<String>>> codes = new TreeMap<>();

		for (OverviewLimitSignalProjection row : repo.findOverviewSignals()) {
			String fac = row.getFac() == null ? "" : row.getFac().trim();
			String code = UtilityAlertThresholdCacheService.normalize(row.getParameterCode());
			String utility = UtilityAlertThresholdCacheService.normalize(row.getUtility());

			if (fac.isEmpty() || code.isEmpty() || utility.isEmpty()) {
				continue;
			}

			codes.computeIfAbsent(utility, u -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER))
					.computeIfAbsent(fac, f -> new TreeSet<>())
					.add(code);
		}

		// Fac_A air = Fac_B sensor
		Map<String, TreeSet<String>> air = codes.get(AIR);
		if (air != null) {
			TreeSet<String> facB = air.entrySet().stream()
					.filter(e -> FAC_B.equalsIgnoreCase(e.getKey()))
					.map(Map.Entry::getValue)
					.findFirst()
					.orElse(null);

			air.keySet().removeIf(FAC_A::equalsIgnoreCase);
			if (facB != null) {
				air.put("Fac_A", new TreeSet<>(facB));
			}
		}

		List<UtilityOverviewLimitDto> items = new ArrayList<>();

		codes.forEach((utility, byFac) -> {
			List<Limits> facLimits = new ArrayList<>();

			byFac.forEach((fac, facCodes) -> {
				Limits limits = limits(facCodes, rulesByCode);
				if (!limits.isEmpty()) {
					facLimits.add(limits);
					items.add(toDto(utility, fac, limits));
				}
			});

			Limits kvh = combine(facLimits);
			if (!kvh.isEmpty()) {
				items.add(toDto(utility, KVH, kvh));
			}
		});

		return new UtilityOverviewLimitsDto(LocalDateTime.now(APP_ZONE), List.copyOf(items));
	}

	private Limits limits(Collection<String> codes, Map<String, List<AlertRule>> rulesByCode) {
		List<AlertRule> rules = codes.stream()
				.flatMap(code -> rulesByCode.getOrDefault(code, List.of()).stream())
				.filter(rule -> !isTrivial(rule))
				.toList();

		BigDecimal low = rules.stream()
				.map(AlertRule::low)
				.filter(Objects::nonNull)
				.max(Comparator.naturalOrder())
				.orElse(null);

		BigDecimal high = rules.stream()
				.map(AlertRule::high)
				.filter(Objects::nonNull)
				.min(Comparator.naturalOrder())
				.orElse(null);

		Integer level = rules.stream()
				.map(AlertRule::level)
				.filter(Objects::nonNull)
				.max(Integer::compare)
				.orElse(null);

		TreeSet<String> used = new TreeSet<>();
		codes.stream()
				.filter(code -> rulesByCode.getOrDefault(code, List.of()).stream().anyMatch(r -> !isTrivial(r)))
				.forEach(used::add);

		return new Limits(low, high, level, used);
	}

	// innermost over facs (KVH)
	private Limits combine(List<Limits> facLimits) {
		BigDecimal low = facLimits.stream()
				.map(Limits::low)
				.filter(Objects::nonNull)
				.max(Comparator.naturalOrder())
				.orElse(null);

		BigDecimal high = facLimits.stream()
				.map(Limits::high)
				.filter(Objects::nonNull)
				.min(Comparator.naturalOrder())
				.orElse(null);

		Integer level = facLimits.stream()
				.map(Limits::level)
				.filter(Objects::nonNull)
				.max(Integer::compare)
				.orElse(null);

		TreeSet<String> used = new TreeSet<>();
		facLimits.forEach(l -> used.addAll(l.codes()));

		return new Limits(low, high, level, used);
	}

	// low = 0 without high never breaches a temperature / pressure
	private boolean isTrivial(AlertRule rule) {
		return rule.high() == null
				&& rule.low() != null
				&& rule.low().signum() == 0;
	}

	private UtilityOverviewLimitDto toDto(String utility, String fac, Limits limits) {
		BigDecimal near = limits.low() != null && limits.high() != null
				? limits.high().subtract(limits.low()).abs().multiply(NEAR_RATIO)
				: (limits.high() != null ? limits.high() : limits.low()).abs().multiply(NEAR_RATIO);

		return new UtilityOverviewLimitDto(
				utility,
				fac,
				limits.low(),
				limits.high(),
				near.stripTrailingZeros(),
				limits.level(),
				List.copyOf(limits.codes())
		);
	}
}
