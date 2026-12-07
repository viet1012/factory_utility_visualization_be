package com.example.factory_utility_visualization_be.repository.overview.abnormal_signal.projection;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Giá trị dòng (A) / áp (V) của 1 box device tại 1 mốc giờ - để suy ra trạng thái điện. */
public interface UtilityPowerContextProjection {

	String getBoxDeviceId();

	LocalDateTime getPickAt();

	String getUnit();

	BigDecimal getValue();
}
