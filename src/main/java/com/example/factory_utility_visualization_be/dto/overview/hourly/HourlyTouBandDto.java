package com.example.factory_utility_visualization_be.dto.overview.hourly;

/**
 * Time-of-use band of one hour of TODAY (F2_Utility_Cost_Master, same source
 * as the USD of the electricity rows).
 *
 * @param scaleHour hour of day 0..23 (hour starting at scaleHour:00)
 * @param band      NORMAL / HIGH_PEAK / LOW_PEAK: band covering most of the hour
 * @param fraction  part of the hour in that band (0..1; < 1 = mixed hour,
 *                  e.g. 09:00-10:00 when high peak starts at 09:30)
 */
public record HourlyTouBandDto(
		int scaleHour,
		String band,
		double fraction
) {
}
