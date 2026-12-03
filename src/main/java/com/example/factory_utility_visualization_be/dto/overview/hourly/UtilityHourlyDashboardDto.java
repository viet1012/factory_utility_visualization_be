package com.example.factory_utility_visualization_be.dto.overview.hourly;


import java.time.LocalDateTime;
import java.util.List;

public record UtilityHourlyDashboardDto(
		String facId,

		LocalDateTime generatedAt,

		// Điện tiêu thụ, không bao gồm Solar
		// (solar theo giờ: GET /api/solar/hourly)
		List<HourlyCompareDto> electricity,

		// Water
		List<HourlyTempCompareDto> water,

		// Air
		List<HourlyTempCompareDto> air,

		// true = some electricity hour has kWh but no tariff version
		// (its yesterdayUsd / todayUsd is null, not 0)
		boolean priceMissing,

		// Khung giờ (cao điểm / thấp điểm / bình thường) 24 giờ của HÔM NAY;
		// rỗng khi hôm nay không có bảng giá
		List<HourlyTouBandDto> touBands
) {
}