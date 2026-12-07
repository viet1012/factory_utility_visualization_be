package com.example.factory_utility_visualization_be.model;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Static data of one electrical cabinet (1 row per box_id), from UTILITI.xlsx.
 * Joined to live data by box_id (= f2_utility_scada_channel.box_id).
 * Table script: docs/sql/F2_Utility_Box_Master.sql
 */
@Entity
@Table(name = "F2_Utility_Box_Master")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class F2UtilityBoxMaster {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "id")
	private Long id;

	@Column(name = "fac", length = 20, nullable = false)
	private String fac;

	@Column(name = "box_id", length = 100, nullable = false, unique = true)
	private String boxId;

	@Column(name = "box_name", length = 100, nullable = false)
	private String boxName;

	@Column(name = "cate", length = 50)
	private String cate;

	@Column(name = "area", length = 100)
	private String area;

	@Column(name = "phase", length = 20)
	private String phase;

	@Column(name = "control", length = 10)
	private String control;

	@Column(name = "source_box", length = 100)
	private String sourceBox;

	@Column(name = "voltage_v")
	private Integer voltageV;

	@Column(name = "rated_current_a", precision = 10, scale = 2)
	private BigDecimal ratedCurrentA;

	@Column(name = "warn_pct", precision = 5, scale = 2)
	private BigDecimal warnPct;

	@Column(name = "alarm_pct", precision = 5, scale = 2)
	private BigDecimal alarmPct;

	@Column(name = "status", length = 50)
	private String status;

	@Column(name = "note", length = 255)
	private String note;

	@Column(name = "is_active")
	private Boolean isActive;

	@Column(name = "updated_at")
	private LocalDateTime updatedAt;
}
