package com.example.factory_utility_visualization_be.dto.overview.abnormal_signal;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Một khoảng lỗi liên tục của 1 thanh ghi (register): các mốc giờ liền nhau cùng
 * loại lỗi được gộp lại thành [startAt, endAt).
 *
 * @param startAt        mốc giờ đầu tiên bị lỗi
 * @param endAt          hết lỗi (mốc giờ lỗi cuối + 1h, không tính)
 * @param hours          số mốc giờ bị lỗi
 * @param ongoing        mốc giờ cuối của khoảng truy vấn vẫn đang lỗi
 * @param lastValue      giá trị tại mốc lỗi cuối (null khi NO_DATA)
 * @param lastRecordedAt lần ghi gần nhất tại mốc lỗi cuối (null = chưa từng có)
 */
public record UtilitySignalHealthIncidentDto(
		String fac,
		String cate,
		String scadaId,
		String boxDeviceId,
		String plcAddress,
		String signalName,
		String unit,
		String ruleType,
		String alertLevel,
		String status,
		String description,
		LocalDateTime startAt,
		LocalDateTime endAt,
		long hours,
		boolean ongoing,
		BigDecimal lastValue,
		LocalDateTime lastRecordedAt
) {
}
