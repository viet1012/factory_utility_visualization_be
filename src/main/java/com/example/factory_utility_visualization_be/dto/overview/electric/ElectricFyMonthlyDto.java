package com.example.factory_utility_visualization_be.dto.overview.electric;

import java.math.BigDecimal;
import java.util.List;

/**
 * GET /api/utility/electric-consumption/fy-monthly: kWh per use group and bill
 * month of one fiscal year (April .. March), like the "Electric saving PJ"
 * report table.
 *
 * @param fy          fiscal year start (2026 = Apr 2026 .. Mar 2027)
 * @param label       "FY26"
 * @param months      12 bill months, April first
 * @param rows        AIR_COND, LIGHT, OTHER, INFRA (total), MACHINE, SOLAR,
 *                    TOTAL (total), always in this order
 * @param generatedAt ISO-8601 with the plant offset
 */
public record ElectricFyMonthlyDto(
		int fy,
		String label,
		List<Month> months,
		List<Row> rows,
		String generatedAt
) {

	/**
	 * @param month  'yyyy-MM' = month the bill period ends in
	 * @param label  "Apr"
	 * @param from   first day of the period (yyyy-MM-dd, inclusive)
	 * @param to     day after the last day (yyyy-MM-dd, exclusive)
	 * @param status COMPLETE | RUNNING | FUTURE
	 */
	public record Month(String month, String label, String from, String to, String status) {
	}

	/**
	 * @param kwh     one value per month; null = no data (future month, or no
	 *                meter reading at all in that period)
	 * @param avgKwh  average of the COMPLETE months that have a value
	 * @param total   sum row (INFRA, TOTAL)
	 */
	public record Row(
			String code,
			String name,
			boolean total,
			List<BigDecimal> kwh,
			BigDecimal avgKwh
	) {
	}
}
