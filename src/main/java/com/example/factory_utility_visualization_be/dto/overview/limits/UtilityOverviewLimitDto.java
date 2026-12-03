package com.example.factory_utility_visualization_be.dto.overview.limits;

import java.math.BigDecimal;
import java.util.List;

/**
 * Limit lines of one utility on one site (overview charts / map / KPI).
 *
 * @param utility    WATER / AIR
 * @param facId      Fac_A / Fac_B / Fac_C, or KVH (strictest of all facs)
 * @param low        breach when value < low (null = no lower limit)
 * @param high       breach when value > high (null = no upper limit)
 * @param nearBand   NEAR when distance to the nearest limit < nearBand
 *                   (10% of high - low, or 10% of the single limit; same
 *                   ratio as /api/utility/water-check)
 * @param alertLevel highest AlertLevel among the rules used
 * @param codes      ParameterCodes (cate_id) the limits come from
 */
public record UtilityOverviewLimitDto(
		String utility,
		String facId,
		BigDecimal low,
		BigDecimal high,
		BigDecimal nearBand,
		Integer alertLevel,
		List<String> codes
) {
}
