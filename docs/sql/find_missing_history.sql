/* =====================================================================
   TÌM BOX / THANH GHI BỊ THIẾU DATA trong F2_Utility_Para_History_Main
   (bảng theo giờ, mỗi giờ 1 dòng / thanh ghi tại pick_at = đầu giờ).

   CHỈ ĐỌC (không ghi gì). Đổi @from / @to / @fac / @boxDeviceId rồi chạy cả file.
   Thanh ghi "phải có" = F2_Utility_Para (bỏ 'Slave%') có trong Scada_Channel,
   giống danh sách Signal Health đang dùng.

   Kết quả:
     (1) Tổng hợp theo box: bao nhiêu giờ mất HẾT data / mất một phần.
     (2) Các khoảng mất data theo box (từ giờ nào tới giờ nào).
     (3) Các khoảng mất data theo từng thanh ghi.
     (4) (tuỳ chọn) Bảng raw F2_Utility_Para_History: giờ nào không có bản ghi.
   ===================================================================== */

SET NOCOUNT ON;

DECLARE @from        DATETIME      = DATEADD(DAY, -7, DATEADD(HOUR, DATEDIFF(HOUR, 0, GETDATE()), 0));
DECLARE @to          DATETIME      = DATEADD(HOUR, DATEDIFF(HOUR, 0, GETDATE()), 0); -- không tính giờ hiện tại
DECLARE @fac         NVARCHAR(50)  = NULL;  -- vd N'Fac_A'
DECLARE @boxDeviceId NVARCHAR(100) = NULL;  -- vd N'DB-P7_MFM384'

-- ---------------------------------------------------------------------
-- Thanh ghi cần có data
-- ---------------------------------------------------------------------
IF OBJECT_ID('tempdb..#sig') IS NOT NULL DROP TABLE #sig;

SELECT MAX(sc.fac)          AS fac,
       MAX(sc.scada_id)     AS scada_id,
       MAX(ch.cate)         AS cate,
       p.box_device_id,
       p.plc_address,
       MAX(p.name_en)       AS name_en,
       MAX(p.cate_id)       AS cate_id
INTO #sig
FROM dbo.F2_Utility_Para p
INNER JOIN dbo.F2_Utility_Scada_Channel ch ON ch.box_device_id = p.box_device_id
INNER JOIN dbo.F2_Utility_Scada sc         ON sc.scada_id = ch.scada_id
WHERE (p.name_en IS NULL OR p.name_en NOT LIKE 'Slave%')
  AND (@fac IS NULL OR sc.fac = @fac)
  AND (@boxDeviceId IS NULL OR p.box_device_id = @boxDeviceId)
GROUP BY p.box_device_id, p.plc_address;

-- ---------------------------------------------------------------------
-- Các mốc giờ trong khoảng
-- ---------------------------------------------------------------------
IF OBJECT_ID('tempdb..#hour') IS NOT NULL DROP TABLE #hour;

WITH h AS (
    SELECT DATEADD(HOUR, DATEDIFF(HOUR, 0, @from), 0) AS at
    UNION ALL
    SELECT DATEADD(HOUR, 1, at) FROM h WHERE DATEADD(HOUR, 1, at) < @to
)
SELECT at INTO #hour FROM h WHERE at >= @from AND at < @to
OPTION (MAXRECURSION 0);

-- ---------------------------------------------------------------------
-- Thanh ghi x giờ KHÔNG có dòng trong History_Main
-- ---------------------------------------------------------------------
IF OBJECT_ID('tempdb..#miss') IS NOT NULL DROP TABLE #miss;

SELECT s.fac, s.scada_id, s.cate, s.box_device_id, s.plc_address, s.name_en, h.at
INTO #miss
FROM #sig s
CROSS JOIN #hour h
WHERE NOT EXISTS (
    SELECT 1
    FROM dbo.F2_Utility_Para_History_Main m
    WHERE m.box_device_id = s.box_device_id
      AND m.plc_address   = s.plc_address
      AND m.pick_at       = h.at
);

IF OBJECT_ID('tempdb..#box_hour') IS NOT NULL DROP TABLE #box_hour;

SELECT mi.box_device_id,
       mi.at,
       COUNT(*)  AS missing_regs,
       r.regs,
       CASE WHEN COUNT(*) = r.regs THEN 1 ELSE 0 END AS all_missing
INTO #box_hour
FROM #miss mi
INNER JOIN (SELECT box_device_id, COUNT(*) AS regs FROM #sig GROUP BY box_device_id) r
        ON r.box_device_id = mi.box_device_id
GROUP BY mi.box_device_id, mi.at, r.regs;

-- ---------------------------------------------------------------------
-- (1) Tổng hợp theo box
-- ---------------------------------------------------------------------
SELECT s.fac,
       s.scada_id,
       s.cate,
       bh.box_device_id,
       MAX(bh.regs)                                      AS registers,
       (SELECT COUNT(*) FROM #hour)                      AS hours_in_range,
       SUM(bh.all_missing)                               AS hours_no_data_all_registers,
       SUM(1 - bh.all_missing)                           AS hours_partly_missing,
       SUM(bh.missing_regs)                              AS missing_register_hours,
       MIN(bh.at)                                        AS first_missing_hour,
       MAX(bh.at)                                        AS last_missing_hour
FROM #box_hour bh
INNER JOIN (SELECT box_device_id, MAX(fac) fac, MAX(scada_id) scada_id, MAX(cate) cate
            FROM #sig GROUP BY box_device_id) s
        ON s.box_device_id = bh.box_device_id
GROUP BY s.fac, s.scada_id, s.cate, bh.box_device_id
ORDER BY hours_no_data_all_registers DESC, missing_register_hours DESC, bh.box_device_id;

-- ---------------------------------------------------------------------
-- (2) Khoảng mất data theo box (giờ liền nhau gộp lại)
--     gap_to = hết khoảng (không tính); kind ALL = mất hết thanh ghi.
-- ---------------------------------------------------------------------
WITH isl AS (
    SELECT bh.*,
           DATEADD(HOUR,
                   -ROW_NUMBER() OVER (PARTITION BY bh.box_device_id, bh.all_missing ORDER BY bh.at),
                   bh.at) AS grp
    FROM #box_hour bh
)
SELECT box_device_id,
       CASE MAX(all_missing) WHEN 1 THEN 'ALL registers' ELSE 'PARTIAL' END AS kind,
       MIN(at)                    AS gap_from,
       DATEADD(HOUR, 1, MAX(at))  AS gap_to,
       COUNT(*)                   AS hours,
       MAX(missing_regs)          AS max_missing_regs,
       MAX(regs)                  AS registers
FROM isl
GROUP BY box_device_id, all_missing, grp
ORDER BY box_device_id, gap_from;

-- ---------------------------------------------------------------------
-- (3) Khoảng mất data theo từng thanh ghi
-- ---------------------------------------------------------------------
WITH isl AS (
    SELECT mi.*,
           DATEADD(HOUR,
                   -ROW_NUMBER() OVER (PARTITION BY mi.box_device_id, mi.plc_address ORDER BY mi.at),
                   mi.at) AS grp
    FROM #miss mi
)
SELECT fac, scada_id, box_device_id, plc_address, MAX(name_en) AS signal_name,
       MIN(at)                   AS gap_from,
       DATEADD(HOUR, 1, MAX(at)) AS gap_to,
       COUNT(*)                  AS hours
FROM isl
GROUP BY fac, scada_id, box_device_id, plc_address, grp
ORDER BY box_device_id, plc_address, gap_from;

-- ---------------------------------------------------------------------
-- (4) TUỲ CHỌN - bảng raw F2_Utility_Para_History (dữ liệu theo phút,
--     dùng cho chart Minutes): box x giờ không có bản ghi nào.
--     Bỏ comment để chạy; có thể nặng nếu khoảng dài -> thu hẹp @from/@to.
-- ---------------------------------------------------------------------
/*
WITH raw_hour AS (
    SELECT r.box_device_id,
           DATEADD(HOUR, DATEDIFF(HOUR, 0, r.recorded_at), 0) AS at,
           COUNT(*) AS samples
    FROM dbo.F2_Utility_Para_History r
    INNER JOIN (SELECT DISTINCT box_device_id FROM #sig) b ON b.box_device_id = r.box_device_id
    WHERE r.recorded_at >= @from AND r.recorded_at < @to
    GROUP BY r.box_device_id, DATEADD(HOUR, DATEDIFF(HOUR, 0, r.recorded_at), 0)
),
gaps AS (
    SELECT b.box_device_id, h.at,
           DATEADD(HOUR, -ROW_NUMBER() OVER (PARTITION BY b.box_device_id ORDER BY h.at), h.at) AS grp
    FROM (SELECT DISTINCT box_device_id FROM #sig) b
    CROSS JOIN #hour h
    WHERE NOT EXISTS (SELECT 1 FROM raw_hour rh WHERE rh.box_device_id = b.box_device_id AND rh.at = h.at)
)
SELECT box_device_id, MIN(at) AS gap_from, DATEADD(HOUR, 1, MAX(at)) AS gap_to, COUNT(*) AS hours
FROM gaps
GROUP BY box_device_id, grp
ORDER BY box_device_id, gap_from;
*/
