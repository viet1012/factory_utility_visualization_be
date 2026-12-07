package com.example.factory_utility_visualization_be.repository.runtime;

import com.example.factory_utility_visualization_be.model.F2UtilityBoxMaster;
import com.example.factory_utility_visualization_be.repository.runtime.projection.BoxCurrentSignalProjection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface BoxCurrentRepo extends JpaRepository<F2UtilityBoxMaster, Long> {

	/*
	 * Every active box of F2_Utility_Box_Master + the latest value of each
	 * current signal (para unit = 'A') of every meter whose channel has the
	 * same box_id. Same "latest" rule as F2UtilityParaHistoryRepo.latestPerKey
	 * (TOP 1 by recorded_at DESC, id DESC).
	 */
	@Query(value = """
			SELECT
			    m.fac              AS fac,
			    m.box_id           AS boxId,
			    m.box_name         AS boxName,
			    m.cate             AS cate,
			    m.area             AS area,
			    m.source_box       AS sourceBox,
			    m.voltage_v        AS voltageV,
			    m.rated_current_a  AS ratedCurrentA,
			    m.warn_pct         AS warnPct,
			    m.alarm_pct        AS alarmPct,
			    sig.box_device_id  AS boxDeviceId,
			    sig.plc_address    AS plcAddress,
			    sig.cate_id        AS cateId,
			    sig.value          AS value,
			    sig.recorded_at    AS recordedAt
			FROM dbo.F2_Utility_Box_Master m
			OUTER APPLY (
			    SELECT
			        p.box_device_id,
			        p.plc_address,
			        LTRIM(RTRIM(p.cate_id)) AS cate_id,
			        latest.value,
			        latest.recorded_at
			    FROM (
			        SELECT DISTINCT ch.box_device_id
			        FROM dbo.f2_utility_scada_channel ch
			        WHERE ch.box_id = m.box_id
			    ) dev
			    INNER JOIN dbo.f2_utility_para p
			            ON p.box_device_id = dev.box_device_id
			    OUTER APPLY (
			        SELECT TOP (1)
			            h.value,
			            h.recorded_at
			        FROM dbo.f2_utility_para_history h
			        WHERE h.box_device_id = p.box_device_id
			          AND h.plc_address = p.plc_address
			        ORDER BY h.recorded_at DESC, h.id DESC
			    ) latest
			    WHERE LTRIM(RTRIM(p.unit)) = 'A'
			) sig
			WHERE m.is_active = 1
			  AND (:facId IS NULL OR m.fac = :facId)
			ORDER BY m.fac, m.box_name, sig.box_device_id, sig.cate_id, sig.plc_address
			""", nativeQuery = true)
	List<BoxCurrentSignalProjection> findLatestCurrents(@Param("facId") String facId);
}
