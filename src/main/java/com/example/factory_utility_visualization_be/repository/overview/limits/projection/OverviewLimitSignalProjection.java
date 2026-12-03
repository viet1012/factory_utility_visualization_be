package com.example.factory_utility_visualization_be.repository.overview.limits.projection;

/** One (fac, utility, cate_id) of the sensors the overview charts draw. */
public interface OverviewLimitSignalProjection {

	String getFac();

	// WATER / AIR
	String getUtility();

	// F2_Utility_Para.cate_id = F2_Utility_Alert_Master.ParameterCode
	String getParameterCode();
}
