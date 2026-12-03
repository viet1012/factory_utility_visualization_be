package com.example.factory_utility_visualization_be.controller.overview.limits;

import com.example.factory_utility_visualization_be.dto.overview.limits.UtilityOverviewLimitsDto;
import com.example.factory_utility_visualization_be.service.overview.limits.UtilityOverviewLimitService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/utility")
public class UtilityOverviewLimitController {

	private final UtilityOverviewLimitService service;

	// limit lines of the overview (water temp / air pressure), per fac + KVH
	@GetMapping("/overview-limits")
	public ResponseEntity<UtilityOverviewLimitsDto> getOverviewLimits() {
		return ResponseEntity.ok(service.getOverviewLimits());
	}
}
