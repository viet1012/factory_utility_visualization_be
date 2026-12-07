package com.example.factory_utility_visualization_be.dto.overview.period;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record UtilityPeriodDashboardDto(

		String facId,

		String utilityType,

		String period,

		LocalDate fromDate,

		LocalDate toDate,

		String unit,

		LocalDateTime generatedAt,

		// =====================================================
		// CURRENT PERIOD VS PREVIOUS SAME PROGRESS
		// =====================================================

		BigDecimal total,

		BigDecimal previousTotal,

		BigDecimal changePercent,

		// =====================================================
		// TREND
		// =====================================================

		List<UtilityPeriodTrendDto> trend,

		// =====================================================
		// BY BOX
		// =====================================================

		List<UtilityPeriodBoxDto> byBox,

		// =====================================================
		// HEATMAP
		// =====================================================

		List<String> columns,

		List<UtilityPeriodBoxTrendDto> boxTrend,

		List<BigDecimal> columnTotals,

		BigDecimal grandTotal,

		// =====================================================
		// ELECTRICITY: total / trend = điện lưới chính thức (OFFICIAL,
		// cùng số với monthly-summary / Overview: EVN nếu có, không thì
		// grid đo = Σ giờ max(load - solar, 0), bỏ outlier).
		// byBox / heatmap vẫn là kWh đo theo panel -> panelTotal = tổng
		// panel, để UI ghi chú chênh lệch (solar, hao hụt, meter chung).
		// Water / Air: totalSource = MEASURED, panelTotal = null.
		// =====================================================

		String totalSource,

		BigDecimal panelTotal

) {
}