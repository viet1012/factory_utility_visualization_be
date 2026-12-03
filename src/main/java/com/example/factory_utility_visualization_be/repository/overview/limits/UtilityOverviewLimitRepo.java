package com.example.factory_utility_visualization_be.repository.overview.limits;

import com.example.factory_utility_visualization_be.model.DummyEntity;
import com.example.factory_utility_visualization_be.repository.overview.limits.projection.OverviewLimitSignalProjection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface UtilityOverviewLimitRepo extends JpaRepository<DummyEntity, Long> {

	/*
	 * Same sensor filter as the overview SQL (minute / hourly / daily
	 * dashboard): water = name_en LIKE 'Cooling tank%', air = name_en =
	 * 'Sensor compressed air pressure Data'. Para rows without a real
	 * category (NULL / blank / '0') have no threshold and are skipped.
	 */
	@Query(value = """
			SELECT DISTINCT
			       sc.fac AS fac,
			       CASE
			           WHEN pa.name_en LIKE 'Cooling tank%' THEN 'WATER'
			           ELSE 'AIR'
			       END AS utility,
			       LTRIM(RTRIM(pa.cate_id)) AS parameterCode
			FROM dbo.F2_Utility_Para pa
			INNER JOIN dbo.F2_Utility_Scada_Channel ch
			        ON ch.box_device_id = pa.box_device_id
			INNER JOIN dbo.F2_Utility_Scada sc
			        ON sc.scada_id = ch.scada_id
			WHERE (
			        pa.name_en LIKE 'Cooling tank%'
			     OR pa.name_en = 'Sensor compressed air pressure Data'
			      )
			  AND pa.cate_id IS NOT NULL
			  AND LTRIM(RTRIM(pa.cate_id)) NOT IN ('', '0')
			""", nativeQuery = true)
	List<OverviewLimitSignalProjection> findOverviewSignals();
}
