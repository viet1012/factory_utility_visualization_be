package com.example.factory_utility_visualization_be.dto.runtime.power;

import java.math.BigDecimal;
import java.util.List;

/**
 * GET /api/utility/power-usage/category-report: grid kWh and USD by use
 * category (sheet ElectricBoxUse) over [from, to], for the "Report" view
 * ("SPC daily consumption by category").
 *
 * @param from         first day, yyyy-MM-dd
 * @param to           last day (inclusive), yyyy-MM-dd
 * @param dataUntil    end of the data used (last complete hour), ISO offset
 * @param days         calendar days of [from, to] already started
 * @param daysWithData days with at least one grid kWh
 * @param kwh          grid kWh of every category
 * @param usd          USD of the priced hours, null when none is priced
 * @param priceMissing some hour with kWh has no tariff version
 */
public record PowerCategoryReportDto(
		String from,
		String to,
		String dataUntil,
		int days,
		int daysWithData,
		BigDecimal kwh,
		BigDecimal usd,
		BigDecimal avgDayKwh,
		BigDecimal avgDayUsd,
		boolean configured,
		boolean priceMissing,
		List<Category> categories
) {

	/**
	 * @param sharePct    share of the grid kWh
	 * @param usdSharePct share of the USD (null when no USD)
	 * @param avgDayKwh   kWh / daysWithData
	 * @param meters      grid meters of the category with kWh
	 */
	public record Category(
			String code,
			String name,
			BigDecimal kwh,
			BigDecimal sharePct,
			BigDecimal usd,
			BigDecimal usdSharePct,
			BigDecimal avgDayKwh,
			BigDecimal avgDayUsd,
			int meters
	) {}
}
