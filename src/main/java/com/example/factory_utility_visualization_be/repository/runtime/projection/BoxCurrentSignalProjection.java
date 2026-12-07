package com.example.factory_utility_visualization_be.repository.runtime.projection;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * One row per (box master, current signal); signal columns are NULL when the
 * box has no current signal yet.
 */
public interface BoxCurrentSignalProjection {
	String getFac();

	String getBoxId();

	String getBoxName();

	String getCate();

	String getArea();

	String getSourceBox();

	Integer getVoltageV();

	BigDecimal getRatedCurrentA();

	BigDecimal getWarnPct();

	BigDecimal getAlarmPct();

	String getBoxDeviceId();

	String getPlcAddress();

	// E_Cur1 / E_Cur2 / E_Cur3, NULL on single-signal meters (DPA-*...)
	String getCateId();

	BigDecimal getValue();

	LocalDateTime getRecordedAt();
}
