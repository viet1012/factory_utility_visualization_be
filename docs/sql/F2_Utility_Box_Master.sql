/* =====================================================================
   F2_Utility_Box_Master: thông tin tĩnh của từng tủ điện (1 dòng / tủ)
   - Nguồn: UTILITI.xlsx (sheet Sum), cột Name / From source / Fac / Area /
     Phase / Control / Status / Voltage / Current.
   - Nối với dữ liệu sống qua box_id (= f2_utility_scada_channel.box_id),
     KHÔNG phải tên trong Excel (Excel "DB-P2" -> box_id "DP-P2"...).
   - Dùng bởi GET /api/utility/box-current: dòng điện mới nhất (unit = 'A')
     của mọi box_device_id thuộc box_id, % tải = I_max / rated_current_a.
   - Thêm thuộc tính tủ về sau (công suất, cảm biến nhiệt...) = thêm cột.

   CHƯA CHẠY. Chạy BƯỚC 1 rồi BƯỚC 2. Các dòng map chưa chắc chắn ở BƯỚC 3
   đang comment: kiểm tra rồi bỏ comment.
   ===================================================================== */

-- BƯỚC 1: bảng
IF OBJECT_ID(N'dbo.F2_Utility_Box_Master', N'U') IS NULL
BEGIN
    CREATE TABLE dbo.F2_Utility_Box_Master (
        id               BIGINT IDENTITY(1, 1) NOT NULL PRIMARY KEY,
        fac              VARCHAR(20)    NOT NULL,          -- Fac_A / Fac_B / Fac_C
        box_id           VARCHAR(100)   NOT NULL,          -- = f2_utility_scada_channel.box_id
        box_name         NVARCHAR(100)  NOT NULL,          -- tên trong Excel (Name)
        cate             VARCHAR(50)    NULL,              -- Electricity / Water / Compressed Air
        area             NVARCHAR(100)  NULL,              -- HEAT, MTO, PACKING...
        phase            VARCHAR(20)    NULL,              -- Phase1 / Phase2 / Phase3 (giai đoạn lắp)
        control          VARCHAR(10)    NULL,              -- MA / GM
        source_box       VARCHAR(100)   NULL,              -- From source: MDB-2, P-6...
        voltage_v        INT            NULL,              -- 200 / 380
        rated_current_a  DECIMAL(10, 2) NULL,              -- dòng định mức (Excel Current)
        warn_pct         DECIMAL(5, 2)  NOT NULL CONSTRAINT df_box_master_warn  DEFAULT (80),
        alarm_pct        DECIMAL(5, 2)  NOT NULL CONSTRAINT df_box_master_alarm DEFAULT (100),
        status           NVARCHAR(50)   NULL,              -- Status trong Excel ("No need"...)
        note             NVARCHAR(255)  NULL,
        is_active        BIT            NOT NULL CONSTRAINT df_box_master_active DEFAULT (1),
        updated_at       DATETIME2(0)   NOT NULL CONSTRAINT df_box_master_updated DEFAULT (SYSDATETIME()),
        CONSTRAINT uq_box_master_box_id UNIQUE (box_id)
    );

    CREATE INDEX ix_box_master_fac ON dbo.F2_Utility_Box_Master (fac, is_active);
END
GO

-- BƯỚC 2: dữ liệu (box_id đã đối chiếu với f2_utility_scada_channel)
-- Chạy lại được: chỉ thêm box_id chưa có.
INSERT INTO dbo.F2_Utility_Box_Master
    (fac, box_id, box_name, cate, area, phase, control, source_box, voltage_v, rated_current_a, status, note)
SELECT v.fac, v.box_id, v.box_name, v.cate, v.area, v.phase, v.control, v.source_box, v.voltage_v, v.rated_current_a, v.status, v.note
FROM (VALUES
    -- Fac A
    ('Fac_A', 'DB-P1',          N'DB-P1',     'Electricity', N'JNC',        'Phase1', 'MA', 'MDB-2', 200,  400, NULL, N'meter DP-P1_MFM384'),
    ('Fac_A', 'MCCB BOX PANEL', N'MCCB BOX',  'Electricity', N'FORGING 2',  'Phase1', 'MA', 'MDB-1', 380,  250, NULL, NULL),
    ('Fac_A', 'DB-03',          N'DB-03',     'Electricity', N'UPSETTER 2', 'Phase1', 'MA', 'MDB-6', 200, 1000, NULL, NULL),
    ('Fac_A', 'DP-P2',          N'DB-P2',     'Electricity', N'UPSETTER 2', 'Phase1', 'MA', 'MDB-2', 200,  400, NULL, NULL),
    ('Fac_A', 'DP-P3',          N'DB-P3',     'Electricity', N'HEAT',       'Phase1', 'MA', 'MDB-2', 200,  400, NULL, NULL),
    ('Fac_A', 'PLATING 1',      N'PLATING 1', 'Electricity', N'DP-ROUGH',   'Phase1', 'MA', 'MDB-2', 200,  400, NULL, NULL),
    ('Fac_A', 'DB-P7',          N'DB-P7',     'Electricity', N'HEAT',       'Phase1', 'MA', 'MDB-2', 200,  400, NULL, NULL),
    ('Fac_A', 'DP-P8',          N'DB-P8',     'Electricity', N'HEAT',       'Phase1', 'MA', 'MDB-2', 200, 1000, NULL, NULL),
    ('Fac_A', 'DP-P10',         N'DB-P10',    'Electricity', N'LINE 5-6',   'Phase1', 'MA', 'MDB-2', 200,  400, NULL, NULL),
    ('Fac_A', 'P-7-3P',         N'P-7-3P',    'Electricity', N'LINE D3',    'Phase1', 'MA', 'MDB-4', 200,  400, NULL, NULL),
    ('Fac_A', 'DP-P4',          N'DB-P4',     'Electricity', N'DP-FINE',    'Phase1', 'MA', 'MDB-2', 200,  400, NULL, NULL),
    ('Fac_A', 'DB-P5',          N'DB-P5',     'Electricity', N'FINE BUSH',  'Phase1', 'MA', 'MDB-2', 200,  400, NULL, NULL),
    ('Fac_A', 'DB-P9',          N'DB-P9',     'Electricity', N'PACKING',    'Phase1', 'MA', 'MDB-2', 200,  400, NULL, NULL),
    ('Fac_A', 'DB-P6',          N'DB-P6',     'Electricity', N'MTO',        'Phase1', 'MA', 'MDB-2', 200,  400, NULL, NULL),
    ('Fac_A', 'DB-04',          N'DB-04',     'Electricity', N'MTO',        'Phase1', 'MA', 'MDB-3', 200,  800, NULL, NULL),
    -- Fac B
    ('Fac_B', 'P-1',            N'P-1',       'Electricity', N'PACKING',    'Phase2', 'MA', 'MDB-4', 200,  400, N'No need', N'Excel ghi No need nhưng DB đã có meter P-1_MFM384'),
    ('Fac_B', 'P-2',            N'P-2',       'Electricity', N'SPL',        'Phase2', 'MA', 'MDB-4', 200,  400, NULL, NULL),
    ('Fac_B', 'P-2.1',          N'P-2.1',     'Electricity', N'SPL',        'Phase2', 'MA', 'P-2',   200,  250, NULL, NULL),
    ('Fac_B', 'P-6',            N'P-6',       'Electricity', N'HEAT Guide', 'Phase2', 'MA', 'MDB-4', 200, 1250, N'No need', N'meter P-6_MFM383'),
    ('Fac_B', 'P-6.2',          N'P-6.2',     'Electricity', N'HEAT Guide', 'Phase2', 'MA', 'P-6',   200,  250, NULL, NULL),
    ('Fac_B', 'P-5',            N'P-5',       'Electricity', N'SG-BUSH',    'Phase2', 'MA', 'MDB-4', 200,  400, N'No need', NULL),
    ('Fac_B', 'P-4',            N'P-4',       'Electricity', N'SG-BUSH',    'Phase2', 'MA', 'MDB-4', 200,  400, N'No need', NULL),
    ('Fac_B', 'P-3.1',          N'P-3.1',     'Electricity', N'SG-BUSH',    'Phase2', 'MA', 'P-4',   200,  250, NULL, NULL),
    ('Fac_B', 'P-3',            N'P-3',       'Electricity', N'DOWEL PIN',  'Phase2', 'MA', 'MDB-4', 200,  250, N'No need', NULL),
    ('Fac_B', 'ACP-1',          N'ACP-1',     'Compressed Air', N'AIR COMPRESSOR ROOM B', 'Phase2', 'MA', 'MDB-1', 380, NULL, NULL, N'Excel chưa có dòng định mức'),
    -- Fac C
    ('Fac_C', 'P1-2',           N'P1-2',      'Electricity', N'PLS',        'Phase2', 'MA', 'MDB-7', 200,  500, N'No need', NULL),
    ('Fac_C', 'P1-3',           N'P1-3',      'Electricity', N'TAPER LOCK', 'Phase2', 'MA', 'MDB-7', 200,  500, NULL, NULL),
    ('Fac_C', 'P1-4',           N'P1-4',      'Electricity', N'RETAINER',   'Phase2', 'MA', 'MDB-7', 200,  500, NULL, NULL),
    ('Fac_C', 'P1-5',           N'P1-5',      'Electricity', N'HEAT C',     'Phase2', 'MA', 'MDB-7', 200, 1000, NULL, NULL)
) v (fac, box_id, box_name, cate, area, phase, control, source_box, voltage_v, rated_current_a, status, note)
WHERE NOT EXISTS (
    SELECT 1 FROM dbo.F2_Utility_Box_Master m WHERE m.box_id = v.box_id
);
GO

-- BƯỚC 3: map CHƯA CHẮC CHẮN (tên Excel khác box_id trong DB): kiểm tra rồi bỏ comment
/*
INSERT INTO dbo.F2_Utility_Box_Master
    (fac, box_id, box_name, cate, area, phase, control, source_box, voltage_v, rated_current_a, status, note)
VALUES
    ('Fac_B', 'P-1.1',   N'P1.1',     'Electricity',    N'PACKING',               'Phase2', 'MA', 'P-1',   200, NULL, NULL,      N'Excel Current = #REF!'),
    ('Fac_B', 'P-31',    N'DB-31',    'Electricity',    N'HEAT Guide',            'Phase2', 'MA', 'MDB-5', 380,  250, N'No need', N'meter P-31_MFM383'),
    ('Fac_C', 'P-1.6',   N'P1-6',     'Electricity',    N'EJECTOR PIN',           'Phase2', 'MA', 'MDB-7', 200,  500, NULL,      NULL),
    ('Fac_C', 'P-1.7',   N'P1-7',     'Electricity',    N'SPRUE BUSH',            'Phase2', 'MA', 'MDB-7', 200,  500, N'No need', NULL),
    ('Fac_B', 'ACP1',    N'ACP-2',    'Compressed Air', N'AIR COMPRESSOR ROOM B', 'Phase2', 'MA', 'MDB-5', 380, NULL, NULL,      NULL),
    ('Fac_B', 'DB-COMP', N'ACP-Comp', 'Compressed Air', N'AIR COMPRESSOR ROOM B', 'Phase2', 'MA', 'MDB-2', 200, NULL, NULL,      NULL),
    ('Fac_C', 'ACP',     N'DP-ACP',   'Compressed Air', N'AIR COMPRESSOR ROOM C', 'Phase2', 'MA', 'MDB-8', 380, NULL, NULL,      NULL);
*/
-- Excel có nhưng DB chưa có box_id: P1-1 (Fac C, OILLESS, 200V, 500A).
-- DB có nhưng Excel không có: P-3.2, P-6.1, P-C1.1.
-- Tủ GM (DPA-*, DPB-*, DPC-*): Excel không ghi điện áp, mỗi tủ chỉ có 1 tín hiệu
-- 'A' (D114, cate_id NULL); thêm sau nếu cần, ví dụ:
--   ('Fac_A', 'DPA-AC3', N'DPA-AC3', 'Electricity', N'DP-FINE', 'Phase1', 'GM', NULL, NULL, 100, NULL, NULL)

-- Kiểm tra: tủ trong master không có tín hiệu dòng điện (box_id sai / chưa có meter)
SELECT m.fac, m.box_id, m.box_name
FROM dbo.F2_Utility_Box_Master m
WHERE NOT EXISTS (
    SELECT 1
    FROM dbo.f2_utility_scada_channel ch
    JOIN dbo.f2_utility_para p ON p.box_device_id = ch.box_device_id
    WHERE ch.box_id = m.box_id
      AND LTRIM(RTRIM(p.unit)) = 'A'
);
