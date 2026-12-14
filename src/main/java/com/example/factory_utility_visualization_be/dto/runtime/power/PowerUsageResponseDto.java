package com.example.factory_utility_visualization_be.dto.runtime.power;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.List;

/**
 * GET /api/utility/power-usage. Timestamps are ISO-8601 with the plant
 * offset (+07:00), same format as /series/history. kWh = grid kWh (non-SOLAR
 * meters) + solar kWh; USD and rates are USD/kWh. changePct is null when the
 * previous value is 0.
 */
public record PowerUsageResponseDto(
		String period,
		String from,
		String to,
		String prevFrom,
		String prevTo,
		Total total,
		// period=day|month only
		@JsonInclude(JsonInclude.Include.NON_NULL) Forecast forecast,
		List<Factory> byFactory,
		// grid kWh by use category (ElectricBoxCategoryService, sheet
		// ElectricBoxUse): MACHINING, HEAT_FURNACE, AIR_COND, COMPRESSED_AIR,
		// LIGHTING, OTHER, always in this order (zeros when no meter)
		List<Purpose> byPurpose,
		// true = the meter category file is loaded
		boolean purposeConfigured,
		// kWh of every hour with data; grid of hours without a tariff version
		// in band UNPRICED (rate / usd null), see priceMissing
		List<Supply> supplyMix,
		List<DayTotal> last7Total,
		// true = some hour of the period with kWh has no tariff version: its kWh
		// is in supplyMix (grid as band UNPRICED, solar in SOLAR) but its money
		// is not in total.usd / supplyMix.usd (priced hours only)
		boolean priceMissing,
		// tariff band of each hour of day 0..23 (NORMAL | HIGH_PEAK |
		// LOW_PEAK, the band with the biggest part of that hour) on the first
		// day of the period; empty when no tariff
		List<String> hourBands,
		// tariff time windows (minute exact, overnight windows merged) of a
		// Monday..Saturday / a Sunday, version in effect at the period start;
		// empty when no tariff
		List<TouWindow> touWindows,
		List<TouWindow> touWindowsSunday
) {

	// band NORMAL | HIGH_PEAK | LOW_PEAK, from / to "HH:mm" ("24:00" = end of
	// day; to < from = runs past midnight)
	public record TouWindow(String band, String from, String to) {}

	// usd = priced hours only, null when no hour is priced; blendedRate =
	// usd / kWh of the priced hours
	public record Total(
			BigDecimal kwh,
			BigDecimal prevKwh,
			BigDecimal changePct,
			BigDecimal usd,
			BigDecimal blendedRate
	) {}

	public record Forecast(
			BigDecimal monthToDateKwh,
			BigDecimal projectedKwh,
			int dayOfMonth,
			int daysInMonth,
			BigDecimal changePctVsPrevMonth
	) {}

	public record Factory(
			String facId,
			BigDecimal kwh,
			BigDecimal prevKwh,
			BigDecimal sharePct,
			BigDecimal changePct
	) {}

	// sharePct = kwh / grid kWh of the period; byFactory: fac -> meters
	// (kWh desc), only meters with kWh in the current or previous period
	public record Purpose(
			String code,
			String name,
			String description,
			BigDecimal kwh,
			BigDecimal prevKwh,
			BigDecimal changePct,
			BigDecimal sharePct,
			List<BigDecimal> last7,
			List<PurposeFactory> byFactory,
			// grid kWh of the current period by hour of day 0..23 (the hour
			// starting at that time, summed over every day of the period)
			List<BigDecimal> hourOfDay,
			// grid kWh of the current period by tariff band (priced hours)
			BandKwh bands
	) {}

	// grid kWh by band = load minus the solar of its fac in that hour (same
	// grid as the Bill period view: max(load - solar, 0) per fac x hour; the
	// fac's solar is spread over its meters by their kWh); solar = that part
	//
	// allNormal / allHighPeak / allLowPeak = WHOLE load (grid + solar) by band,
	// split the same way (hour fractions); they add up to the kWh of the
	// priced hours and match hourOfDay (charts), unlike the grid-only fields
	public record BandKwh(
			BigDecimal normal,
			BigDecimal highPeak,
			BigDecimal lowPeak,
			BigDecimal solar,
			BigDecimal allNormal,
			BigDecimal allHighPeak,
			BigDecimal allLowPeak
	) {}

	public record PurposeFactory(
			String facId,
			BigDecimal kwh,
			BigDecimal prevKwh,
			BigDecimal changePct,
			List<PurposeMeter> meters,
			// same as Purpose.hourOfDay, this fac only
			List<BigDecimal> hourOfDay,
			// same as Purpose.bands, this fac only
			BandKwh bands
	) {}

	// label = cabinet name (Excel "Box"); costCenter null when not set
	public record PurposeMeter(
			String boxDeviceId,
			String label,
			String costCenter,
			BigDecimal kwh,
			BigDecimal prevKwh,
			BigDecimal changePct,
			// same as Purpose.hourOfDay, this meter only (drill-down of an hour)
			List<BigDecimal> hourOfDay
	) {}

	// band: HIGH_PEAK | NORMAL | LOW_PEAK | SOLAR
	public record Supply(
			String band,
			BigDecimal kwh,
			BigDecimal sharePct,
			BigDecimal rate,
			BigDecimal usd
	) {}

	// date: yyyy-MM-dd
	public record DayTotal(
			String date,
			BigDecimal kwh
	) {}
}
