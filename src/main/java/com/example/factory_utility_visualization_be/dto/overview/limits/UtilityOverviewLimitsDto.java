package com.example.factory_utility_visualization_be.dto.overview.limits;

import java.time.LocalDateTime;
import java.util.List;

/**
 * GET /api/utility/overview-limits. A (utility, facId) without any active
 * non-trivial THRESHOLD rule is not listed (FE keeps its fallback).
 */
public record UtilityOverviewLimitsDto(
		LocalDateTime generatedAt,
		List<UtilityOverviewLimitDto> items
) {
}
