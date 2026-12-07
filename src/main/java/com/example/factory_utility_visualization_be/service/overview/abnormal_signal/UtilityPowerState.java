package com.example.factory_utility_visualization_be.service.overview.abnormal_signal;

/**
 * Trạng thái điện của 1 box device, suy ra từ dòng điện (unit A) và điện áp (unit V)
 * cùng thời điểm. Dùng để diễn giải rule STUCK (giá trị đứng yên):
 *
 * <ul>
 *   <li>{@link #RUNNING}: có dòng (I &gt; 0) → giá trị đứng yên là bất thường thật.</li>
 *   <li>{@link #STOPPED}: I = 0, V có điện (200/220/380…) → máy dừng, kWh đứng yên là bình thường.</li>
 *   <li>{@link #SCADA_FAULT}: I = 0, V = 0 → tủ SCADA hoặc chương trình lỗi (mất dữ liệu đo).</li>
 *   <li>{@link #UNKNOWN}: box không có tín hiệu I/V, hoặc V lưng chừng → giữ logic cũ.</li>
 * </ul>
 */
public enum UtilityPowerState {
	RUNNING,
	STOPPED,
	SCADA_FAULT,
	UNKNOWN
}
