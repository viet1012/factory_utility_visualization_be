package com.example.factory_utility_visualization_be.controller.overview.electric;

import com.example.factory_utility_visualization_be.dto.overview.electric.ElectricFyMonthlyDto;
import com.example.factory_utility_visualization_be.service.overview.electric.ElectricConsumptionService;
import com.example.factory_utility_visualization_be.service.overview.electric.ElectricFyMonthlyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/utility")
@RequiredArgsConstructor
public class ElectricConsumptionController {

	private final ElectricConsumptionService service;
	private final ElectricFyMonthlyService fyMonthlyService;

	// "Elec. Daily Consumption" charts (F2 electric consumption.xlsx):
	// KVH / Fac A&B / Fac C, MWh + K$, monthly per-day average + daily bars.
	//	http://localhost:9999/api/utility/electric-consumption?month=2026-09&months=12
	//	hour stamp check: ...?month=2026-08&months=0&hourOffset=-1 (and 0, +1)
	//	layers: ...?view=measured (meter data only) | ...?view=official (EVN, else measured)
	//	no view = every layer (ElectricConsumptionResponseDto, unchanged)
	@GetMapping("/electric-consumption")
	public ResponseEntity<Object> electricConsumption(
			@RequestParam(required = false) String month,   // bill month yyyy-MM, default = current bill month
			@RequestParam(required = false) Integer months,  // previous bill periods in "monthly", default 12
			@RequestParam(required = false) Integer hourOffset, // -3..3, default utility.electricity.hour-offset
			@RequestParam(required = false) String view      // measured | official, default = full
	) {
		return ResponseEntity.ok(service.getElectricConsumption(month, months, hourOffset, view));
	}

	// Report table "Electric saving PJ": kWh per use group (Air Conditioner,
	// Light, WWTS / Other, Total Infra, Machine, Solar, Total KVH) per bill
	// month of the fiscal year (April .. March) + FY average.
	//	http://localhost:9999/api/utility/electric-consumption/fy-monthly?fy=2026
	@GetMapping("/electric-consumption/fy-monthly")
	public ResponseEntity<ElectricFyMonthlyDto> fyMonthly(
			@RequestParam(required = false) Integer fy // 2026 = Apr 2026 .. Mar 2027, default = current
	) {
		if (fy != null && (fy < 2000 || fy > 2100)) {
			return ResponseEntity.badRequest().build();
		}
		return ResponseEntity.ok(fyMonthlyService.get(fy));
	}
}
