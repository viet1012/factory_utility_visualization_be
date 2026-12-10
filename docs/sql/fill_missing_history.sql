/* =====================================================================
   BÙ DATA BỊ MẤT bằng data cùng giờ của NGÀY TRƯỚC.

   Mặc định @apply = 0: chạy thử trong transaction, in kết quả rồi ROLLBACK,
   không đổi gì. Xem kỹ kết quả rồi mới đặt @apply = 1.

   Bảng:
     PHẦN A - F2_Utility_Para_History_Main (theo giờ; Daily / Hourly / Monthly,
              kWh, Signal Health History đều đọc bảng này).
     PHẦN B - F2_Utility_Para_History (raw theo phút; chart Minutes và Hourly
              Today / 24h đọc bảng này). Lấy số từ History_Main của giờ đó
              (1 điểm / giờ) vì bảng raw không giữ data ngày trước.

   Cách bù:
     - Mỗi thanh ghi x giờ bị thiếu -> lấy dòng cùng thanh ghi, cùng giờ của
       ngày trước. Ngày trước cũng thiếu thì lùi tiếp, tối đa 7 ngày.
       Không có nguồn thì bỏ qua (in ra ở bước xem trước).
     - Copy MỌI cột của dòng nguồn (trừ id). Các cột ngày giờ (pick_at,
       recorded_at, cur_recorded_at, ...) dời sang đúng giờ bị thiếu.
     - Mọi dòng thêm vào được ghi vào dbo.F2_Utility_History_Fill_Log
       (batch_id) -> xoá lại được, xem PHẦN C.

   THANH GHI ĐIỆN NĂNG (COUNTER, cate_id = 'E_EneCon') - PHẦN A2:
     Công tơ cộng dồn: dòng thật đầu tiên SAU khoảng mất có
     value = chỉ số hiện tại - chỉ số trước khoảng mất, tức là chứa kWh của CẢ
     khoảng mất (vd cột 07:00 = 18.704 kWh trên "Today by hour").
     -> KHÔNG copy kWh ngày trước (sẽ tính 2 lần). Thay vào đó CHIA LẠI phần
        kWh dồn đó cho các giờ bị mất + giờ của dòng đó, theo tỉ lệ kWh cùng
        giờ của ngày trước (không có thì chia đều). Tổng kWh giữ nguyên;
        cur_value / prev_value nối liền, không nhảy.
     Chỉ chia khi prev_recorded_at của dòng đó cách pick_at > 90 phút (đúng là
     chỉ số trước khoảng mất). Khoảng mất chưa có dòng thật phía sau -> bỏ qua.
     Giá trị cũ của dòng bị sửa được lưu ở F2_Utility_History_Fill_Update_Log
     để hoàn tác.

   Trước khi chạy:
     - Chạy docs/sql/find_missing_history.sql để xem box nào thiếu.
     - Kiểm tra id của 2 bảng là IDENTITY (bước 0 bên dưới). Nếu không phải
       IDENTITY thì DỪNG, vì script không tự sinh id.
     - Sau khi COMMIT: khởi động lại BE (hoặc chờ cache hết hạn) để số liệu
       mới hiện lên.
   ===================================================================== */

SET NOCOUNT ON;
SET XACT_ABORT ON;

DECLARE @from          DATETIME      = '2026-12-09T00:00:00';  -- giờ đầu cần xét
DECLARE @to            DATETIME      = '2026-12-10T08:00:00';  -- hết khoảng (không tính)
DECLARE @fac           NVARCHAR(50)  = NULL;   -- vd N'Fac_A'
DECLARE @boxDeviceId   NVARCHAR(100) = NULL;   -- vd N'DB-P7_MFM384'
DECLARE @maxDaysBack   INT           = 7;      -- lùi tối đa bao nhiêu ngày để tìm nguồn
DECLARE @fillCounters  BIT           = 1;      -- chia lại kWh dồn của E_EneCon (PHẦN A2)
DECLARE @fillRaw       BIT           = 1;      -- bù cả bảng raw (PHẦN B)
DECLARE @apply         BIT           = 0;      -- 0 = chạy thử + ROLLBACK, 1 = COMMIT

DECLARE @batch UNIQUEIDENTIFIER = NEWID();

-- ---------------------------------------------------------------------
-- BƯỚC 0: id phải là IDENTITY (is_identity = 1)
-- ---------------------------------------------------------------------
SELECT OBJECT_NAME(c.object_id) AS table_name, c.name, c.is_identity
FROM sys.columns c
WHERE c.object_id IN (OBJECT_ID('dbo.F2_Utility_Para_History_Main'),
                      OBJECT_ID('dbo.F2_Utility_Para_History'))
  AND c.name = 'id';

-- Bảng log (tạo 1 lần)
IF OBJECT_ID('dbo.F2_Utility_History_Fill_Log') IS NULL
BEGIN
    CREATE TABLE dbo.F2_Utility_History_Fill_Log (
        log_id         BIGINT IDENTITY(1, 1) PRIMARY KEY,
        batch_id       UNIQUEIDENTIFIER NOT NULL,
        table_name     VARCHAR(20)      NOT NULL,   -- 'MAIN' | 'RAW'
        row_id         BIGINT           NOT NULL,   -- id dòng đã thêm
        box_device_id  NVARCHAR(100)    NOT NULL,
        plc_address    NVARCHAR(50)     NOT NULL,
        filled_at      DATETIME         NOT NULL,   -- giờ được bù
        source_at      DATETIME         NOT NULL,   -- giờ của dòng nguồn
        is_counter     BIT              NOT NULL,
        created_at     DATETIME         NOT NULL DEFAULT GETDATE()
    );
    CREATE INDEX IX_Fill_Log_Batch ON dbo.F2_Utility_History_Fill_Log (batch_id, table_name);
END;

-- Giá trị cũ của dòng thật bị sửa ở PHẦN A2 (để hoàn tác)
IF OBJECT_ID('dbo.F2_Utility_History_Fill_Update_Log') IS NULL
BEGIN
    CREATE TABLE dbo.F2_Utility_History_Fill_Update_Log (
        log_id          BIGINT IDENTITY(1, 1) PRIMARY KEY,
        batch_id        UNIQUEIDENTIFIER NOT NULL,
        row_id          BIGINT           NOT NULL,
        old_value       DECIMAL(19, 6)   NULL,
        old_prev_value  DECIMAL(19, 6)   NULL,
        created_at      DATETIME         NOT NULL DEFAULT GETDATE()
    );
END;

-- ---------------------------------------------------------------------
-- Thanh ghi cần có data + các giờ trong khoảng
-- ---------------------------------------------------------------------
IF OBJECT_ID('tempdb..#sig') IS NOT NULL DROP TABLE #sig;

SELECT p.box_device_id,
       p.plc_address,
       MAX(CASE WHEN UPPER(LTRIM(RTRIM(p.cate_id))) = 'E_ENECON' THEN 1 ELSE 0 END) AS is_counter
INTO #sig
FROM dbo.F2_Utility_Para p
INNER JOIN dbo.F2_Utility_Scada_Channel ch ON ch.box_device_id = p.box_device_id
INNER JOIN dbo.F2_Utility_Scada sc         ON sc.scada_id = ch.scada_id
WHERE (p.name_en IS NULL OR p.name_en NOT LIKE 'Slave%')
  AND (@fac IS NULL OR sc.fac = @fac)
  AND (@boxDeviceId IS NULL OR p.box_device_id = @boxDeviceId)
GROUP BY p.box_device_id, p.plc_address;

IF OBJECT_ID('tempdb..#hour') IS NOT NULL DROP TABLE #hour;

WITH h AS (
    SELECT DATEADD(HOUR, DATEDIFF(HOUR, 0, @from), 0) AS at
    UNION ALL
    SELECT DATEADD(HOUR, 1, at) FROM h WHERE DATEADD(HOUR, 1, at) < @to
)
SELECT at INTO #hour FROM h WHERE at >= @from AND at < @to
OPTION (MAXRECURSION 0);

IF OBJECT_ID('tempdb..#days') IS NOT NULL DROP TABLE #days;
SELECT TOP (@maxDaysBack) ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) AS d
INTO #days
FROM sys.all_objects;

BEGIN TRANSACTION;

/* =====================================================================
   PHẦN A - F2_Utility_Para_History_Main
   ===================================================================== */

-- Kế hoạch: giờ thiếu -> dòng nguồn (ngày trước gần nhất có data)
IF OBJECT_ID('tempdb..#plan') IS NOT NULL DROP TABLE #plan;

SELECT s.box_device_id,
       s.plc_address,
       s.is_counter,
       h.at,
       src.id      AS src_id,
       src.pick_at AS src_at
INTO #plan
FROM #sig s
CROSS JOIN #hour h
OUTER APPLY (
    SELECT TOP 1 m.id, m.pick_at
    FROM #days dd
    INNER JOIN dbo.F2_Utility_Para_History_Main m
            ON m.box_device_id = s.box_device_id
           AND m.plc_address   = s.plc_address
           AND m.pick_at       = DATEADD(DAY, -dd.d, h.at)
    ORDER BY dd.d, m.id DESC
) src
WHERE NOT EXISTS (
          SELECT 1
          FROM dbo.F2_Utility_Para_History_Main m
          WHERE m.box_device_id = s.box_device_id
            AND m.plc_address   = s.plc_address
            AND m.pick_at       = h.at)
  AND s.is_counter = 0;   -- COUNTER: xem PHẦN A2

-- Xem trước: bao nhiêu dòng sẽ bù / không tìm được nguồn, theo box
SELECT box_device_id,
       COUNT(*)                                          AS missing_register_hours,
       SUM(CASE WHEN src_id IS NOT NULL THEN 1 ELSE 0 END) AS will_fill,
       SUM(CASE WHEN src_id IS NULL THEN 1 ELSE 0 END)     AS no_source,
       MIN(at) AS first_hour,
       MAX(at) AS last_hour
FROM #plan
GROUP BY box_device_id
ORDER BY box_device_id;

-- Danh sách cột (trừ IDENTITY / computed / rowversion); cột ngày giờ được
-- dời theo khoảng cách giữa giờ nguồn và giờ bù.
DECLARE @cols NVARCHAR(MAX), @sel NVARCHAR(MAX), @sql NVARCHAR(MAX);

SELECT @cols = STUFF((
           SELECT N', ' + QUOTENAME(c.name)
           FROM sys.columns c
           INNER JOIN sys.types t ON t.user_type_id = c.user_type_id
           WHERE c.object_id = OBJECT_ID('dbo.F2_Utility_Para_History_Main')
             AND c.is_identity = 0 AND c.is_computed = 0
             AND t.name NOT IN ('timestamp', 'rowversion')
           ORDER BY c.column_id
           FOR XML PATH(''), TYPE).value('.', 'NVARCHAR(MAX)'), 1, 2, N''),
       @sel = STUFF((
           SELECT N', ' +
                  CASE
                      WHEN c.name = 'pick_at' THEN N'p.at'
                      WHEN t.name IN ('datetime', 'datetime2', 'smalldatetime', 'datetimeoffset')
                          THEN N'DATEADD(MINUTE, DATEDIFF(MINUTE, p.src_at, p.at), s.' + QUOTENAME(c.name) + N')'
                      ELSE N's.' + QUOTENAME(c.name)
                  END
           FROM sys.columns c
           INNER JOIN sys.types t ON t.user_type_id = c.user_type_id
           WHERE c.object_id = OBJECT_ID('dbo.F2_Utility_Para_History_Main')
             AND c.is_identity = 0 AND c.is_computed = 0
             AND t.name NOT IN ('timestamp', 'rowversion')
           ORDER BY c.column_id
           FOR XML PATH(''), TYPE).value('.', 'NVARCHAR(MAX)'), 1, 2, N'');

IF OBJECT_ID('tempdb..#ins_main') IS NOT NULL DROP TABLE #ins_main;
CREATE TABLE #ins_main (row_id BIGINT, box_device_id NVARCHAR(100), plc_address NVARCHAR(50), at DATETIME);

-- {SRC} = bảng kế hoạch (cột at, src_id, src_at); dùng lại ở PHẦN A2
DECLARE @tpl NVARCHAR(MAX) = N'
INSERT INTO dbo.F2_Utility_Para_History_Main (' + @cols + N')
OUTPUT INSERTED.id, INSERTED.box_device_id, INSERTED.plc_address, INSERTED.pick_at
  INTO #ins_main (row_id, box_device_id, plc_address, at)
SELECT ' + @sel + N'
FROM {SRC} p
INNER JOIN dbo.F2_Utility_Para_History_Main s ON s.id = p.src_id
WHERE p.src_id IS NOT NULL;';

SET @sql = REPLACE(@tpl, N'{SRC}', N'#plan');
EXEC sp_executesql @sql;

INSERT INTO dbo.F2_Utility_History_Fill_Log
       (batch_id, table_name, row_id, box_device_id, plc_address, filled_at, source_at, is_counter)
SELECT @batch, 'MAIN', i.row_id, i.box_device_id, i.plc_address, i.at, p.src_at, p.is_counter
FROM #ins_main i
INNER JOIN #plan p
        ON p.box_device_id = i.box_device_id
       AND p.plc_address   = i.plc_address
       AND p.at            = i.at;

SELECT 'MAIN' AS table_name, COUNT(*) AS rows_inserted FROM #ins_main;

/* =====================================================================
   PHẦN A2 - COUNTER (E_EneCon): chia lại kWh bị dồn vào giờ đầu sau khoảng mất
   ===================================================================== */
IF @fillCounters = 1
BEGIN
    -- Giờ thiếu của công tơ, gom thành từng khoảng liền nhau
    IF OBJECT_ID('tempdb..#cmiss') IS NOT NULL DROP TABLE #cmiss;

    SELECT s.box_device_id, s.plc_address, h.at,
           DATEADD(HOUR,
                   -ROW_NUMBER() OVER (PARTITION BY s.box_device_id, s.plc_address ORDER BY h.at),
                   h.at) AS grp
    INTO #cmiss
    FROM #sig s
    CROSS JOIN #hour h
    WHERE s.is_counter = 1
      AND NOT EXISTS (
          SELECT 1 FROM dbo.F2_Utility_Para_History_Main m
          WHERE m.box_device_id = s.box_device_id
            AND m.plc_address   = s.plc_address
            AND m.pick_at       = h.at);

    -- Mỗi khoảng + dòng thật ngay sau (chứa kWh dồn)
    IF OBJECT_ID('tempdb..#clump') IS NOT NULL DROP TABLE #clump;

    SELECT g.box_device_id, g.plc_address, g.gap_start, g.gap_end, g.hours,
           r.id AS r_id, r.pick_at AS r_at,
           CAST(r.[value]     AS DECIMAL(19, 6)) AS lump,
           CAST(r.cur_value   AS DECIMAL(19, 6)) AS r_cur,
           CAST(r.prev_value  AS DECIMAL(19, 6)) AS r_prev,
           r.prev_recorded_at
    INTO #clump
    FROM (
        SELECT box_device_id, plc_address, MIN(at) AS gap_start, MAX(at) AS gap_end, COUNT(*) AS hours
        FROM #cmiss
        GROUP BY box_device_id, plc_address, grp
    ) g
    CROSS APPLY (
        SELECT TOP 1 x.*
        FROM dbo.F2_Utility_Para_History_Main x
        WHERE x.box_device_id = g.box_device_id
          AND x.plc_address   = g.plc_address
          AND x.pick_at       = DATEADD(HOUR, 1, g.gap_end)
        ORDER BY x.id DESC
    ) r
    WHERE r.[value] > 0
      AND r.cur_value IS NOT NULL
      AND r.prev_value IS NOT NULL
      AND r.prev_recorded_at IS NOT NULL
      AND DATEDIFF(MINUTE, r.prev_recorded_at, r.pick_at) > 90;

    -- Các giờ cần chia (giờ thiếu + giờ của dòng thật), trọng số = kWh cùng
    -- giờ ngày trước gần nhất (> 0)
    IF OBJECT_ID('tempdb..#cslot') IS NOT NULL DROP TABLE #cslot;

    SELECT c.r_id, c.box_device_id, c.plc_address, t.at, t.is_real,
           ISNULL(w.v, 0) AS w
    INTO #cslot
    FROM #clump c
    CROSS APPLY (
        SELECT m.at, 0 AS is_real FROM #cmiss m
        WHERE m.box_device_id = c.box_device_id
          AND m.plc_address   = c.plc_address
          AND m.at BETWEEN c.gap_start AND c.gap_end
        UNION ALL
        SELECT c.r_at, 1
    ) t
    OUTER APPLY (
        SELECT TOP 1 CAST(x.[value] AS DECIMAL(19, 6)) AS v
        FROM #days dd
        INNER JOIN dbo.F2_Utility_Para_History_Main x
                ON x.box_device_id = c.box_device_id
               AND x.plc_address   = c.plc_address
               AND x.pick_at       = DATEADD(DAY, -dd.d, t.at)
        WHERE x.[value] > 0
        ORDER BY dd.d, x.id DESC
    ) w;

    -- Phần kWh của từng giờ + chỉ số cộng dồn nối tiếp
    IF OBJECT_ID('tempdb..#cplan') IS NOT NULL DROP TABLE #cplan;

    WITH tot AS (
        SELECT r_id, SUM(w) AS sw, COUNT(*) AS n FROM #cslot GROUP BY r_id
    ),
    sh AS (
        SELECT s.*, c.lump, c.r_prev, c.r_cur, c.r_at,
               CAST(c.lump * CASE WHEN t.sw > 0 THEN s.w / t.sw ELSE 1.0 / t.n END
                    AS DECIMAL(19, 6)) AS share
        FROM #cslot s
        INNER JOIN #clump c ON c.r_id = s.r_id
        INNER JOIN tot t    ON t.r_id = s.r_id
    )
    SELECT sh.*,
           sh.r_prev + SUM(sh.share) OVER (PARTITION BY sh.r_id ORDER BY sh.at
                                           ROWS UNBOUNDED PRECEDING) AS cur_new,
           sh.r_id AS src_id,
           sh.r_at AS src_at
    INTO #cplan
    FROM sh;

    -- Xem trước: kWh dồn sẽ được chia thế nào
    SELECT c.box_device_id, c.plc_address,
           c.gap_start, DATEADD(HOUR, 1, c.gap_end) AS gap_to, c.hours AS missing_hours,
           c.r_at AS lumped_row_pick_at, c.lump AS lumped_kwh,
           (SELECT share FROM #cplan p WHERE p.r_id = c.r_id AND p.is_real = 1) AS kwh_left_on_that_hour
    FROM #clump c
    ORDER BY c.lump DESC;

    -- Thêm dòng cho các giờ thiếu (copy mọi cột từ dòng thật làm khuôn)
    IF OBJECT_ID('tempdb..#cnew') IS NOT NULL DROP TABLE #cnew;
    SELECT * INTO #cnew FROM #cplan WHERE is_real = 0;

    DELETE FROM #ins_main;
    SET @sql = REPLACE(@tpl, N'{SRC}', N'#cnew');
    EXEC sp_executesql @sql;

    UPDATE m
       SET m.[value]    = p.share,
           m.cur_value  = p.cur_new,
           m.prev_value = p.cur_new - p.share
    FROM dbo.F2_Utility_Para_History_Main m
    INNER JOIN #ins_main i ON i.row_id = m.id
    INNER JOIN #cnew p
            ON p.box_device_id = i.box_device_id
           AND p.plc_address   = i.plc_address
           AND p.at            = i.at;

    INSERT INTO dbo.F2_Utility_History_Fill_Log
           (batch_id, table_name, row_id, box_device_id, plc_address, filled_at, source_at, is_counter)
    SELECT @batch, 'MAIN', i.row_id, i.box_device_id, i.plc_address, i.at, p.r_at, 1
    FROM #ins_main i
    INNER JOIN #cnew p
            ON p.box_device_id = i.box_device_id
           AND p.plc_address   = i.plc_address
           AND p.at            = i.at;

    -- Dòng thật: chỉ giữ phần kWh của giờ đó (lưu giá trị cũ để hoàn tác)
    INSERT INTO dbo.F2_Utility_History_Fill_Update_Log (batch_id, row_id, old_value, old_prev_value)
    SELECT @batch, c.r_id, c.lump, c.r_prev
    FROM #clump c;

    -- cur_value giữ nguyên (chỉ số thật); prev = cur - phần kWh của giờ đó
    UPDATE m
       SET m.[value]    = p.share,
           m.prev_value = p.r_cur - p.share
    FROM dbo.F2_Utility_Para_History_Main m
    INNER JOIN #cplan p ON p.r_id = m.id AND p.is_real = 1;

    SELECT 'COUNTER' AS part,
           (SELECT COUNT(*) FROM #clump) AS lumped_rows_split,
           (SELECT COUNT(*) FROM #ins_main) AS rows_inserted;
END;


/* =====================================================================
   PHẦN B - F2_Utility_Para_History (raw theo phút), chỉ khi @fillRaw = 1

   Bảng raw chỉ giữ data gần đây (data cũ bị xoá dần), nên KHÔNG lấy được
   ngày trước từ chính bảng raw. Thay vào đó: mỗi thanh ghi x giờ không có bản
   ghi raw nào -> thêm 1 bản ghi tại đúng đầu giờ, giá trị = số của giờ đó
   trong History_Main (đã được bù ở PHẦN A, cùng transaction):
   COALESCE(cur_value, value), giống chart 7d / Daily đang đọc.
   -> chart Minutes / Hourly (Today, 24h) có 1 điểm mỗi giờ trong khoảng mất.

   Chỉ xét từ bản ghi raw cũ nhất còn giữ trở đi (trước đó là đã bị xoá theo
   lịch, không phải mất). COUNTER luôn bỏ qua ở bảng raw.
   ===================================================================== */
IF @fillRaw = 1
BEGIN
    DECLARE @rawOldest DATETIME =
        (SELECT TOP (1) h.recorded_at FROM dbo.F2_Utility_Para_History h ORDER BY h.id ASC);

    IF OBJECT_ID('tempdb..#rplan') IS NOT NULL DROP TABLE #rplan;

    SELECT s.box_device_id, s.plc_address, h.at, src.reading
    INTO #rplan
    FROM #sig s
    CROSS JOIN #hour h
    OUTER APPLY (
        SELECT TOP 1 COALESCE(m.cur_value, m.[value]) AS reading
        FROM dbo.F2_Utility_Para_History_Main m
        WHERE m.box_device_id = s.box_device_id
          AND m.plc_address   = s.plc_address
          AND m.pick_at       = h.at
        ORDER BY m.id DESC
    ) src
    WHERE s.is_counter = 0
      AND h.at >= DATEADD(HOUR, DATEDIFF(HOUR, 0, @rawOldest), 0)
      AND NOT EXISTS (
          SELECT 1 FROM dbo.F2_Utility_Para_History r
          WHERE r.box_device_id = s.box_device_id
            AND r.plc_address   = s.plc_address
            AND r.recorded_at  >= h.at
            AND r.recorded_at  <  DATEADD(HOUR, 1, h.at));

    SELECT @rawOldest AS raw_oldest_kept,
           box_device_id,
           COUNT(*) AS missing_register_hours,
           SUM(CASE WHEN reading IS NOT NULL THEN 1 ELSE 0 END) AS will_fill,
           SUM(CASE WHEN reading IS NULL THEN 1 ELSE 0 END)     AS no_source
    FROM #rplan
    GROUP BY box_device_id
    ORDER BY box_device_id;

    IF OBJECT_ID('tempdb..#ins_raw') IS NOT NULL DROP TABLE #ins_raw;
    CREATE TABLE #ins_raw (row_id BIGINT, box_device_id NVARCHAR(100), plc_address NVARCHAR(50), recorded_at DATETIME);

    INSERT INTO dbo.F2_Utility_Para_History (box_device_id, plc_address, [value], recorded_at)
    OUTPUT INSERTED.id, INSERTED.box_device_id, INSERTED.plc_address, INSERTED.recorded_at
      INTO #ins_raw (row_id, box_device_id, plc_address, recorded_at)
    SELECT p.box_device_id, p.plc_address, p.reading, p.at
    FROM #rplan p
    WHERE p.reading IS NOT NULL;

    INSERT INTO dbo.F2_Utility_History_Fill_Log
           (batch_id, table_name, row_id, box_device_id, plc_address, filled_at, source_at, is_counter)
    SELECT @batch, 'RAW', i.row_id, i.box_device_id, i.plc_address, i.recorded_at, i.recorded_at, 0
    FROM #ins_raw i;

    SELECT 'RAW' AS table_name, COUNT(*) AS rows_inserted FROM #ins_raw;
END;

-- ---------------------------------------------------------------------
-- Kết thúc
-- ---------------------------------------------------------------------
IF @apply = 1
BEGIN
    COMMIT TRANSACTION;
    SELECT 'COMMITTED' AS result, @batch AS batch_id;   -- GHI LẠI batch_id để hoàn tác
END
ELSE
BEGIN
    ROLLBACK TRANSACTION;
    SELECT 'DRY RUN - rolled back, nothing changed' AS result;
END;

/* =====================================================================
   PHẦN C - HOÀN TÁC một lần bù (xoá đúng các dòng đã thêm)
   =====================================================================
DECLARE @undo UNIQUEIDENTIFIER = '00000000-0000-0000-0000-000000000000'; -- batch_id

BEGIN TRANSACTION;

DELETE m
FROM dbo.F2_Utility_Para_History_Main m
INNER JOIN dbo.F2_Utility_History_Fill_Log l
        ON l.row_id = m.id AND l.table_name = 'MAIN' AND l.batch_id = @undo;

DELETE r
FROM dbo.F2_Utility_Para_History r
INNER JOIN dbo.F2_Utility_History_Fill_Log l
        ON l.row_id = r.id AND l.table_name = 'RAW' AND l.batch_id = @undo;

UPDATE m
   SET m.[value] = u.old_value, m.prev_value = u.old_prev_value
FROM dbo.F2_Utility_Para_History_Main m
INNER JOIN dbo.F2_Utility_History_Fill_Update_Log u
        ON u.row_id = m.id AND u.batch_id = @undo;

DELETE FROM dbo.F2_Utility_History_Fill_Update_Log WHERE batch_id = @undo;
DELETE FROM dbo.F2_Utility_History_Fill_Log WHERE batch_id = @undo;

COMMIT TRANSACTION;

-- Các lần bù đã làm:
SELECT batch_id, table_name, COUNT(*) AS rows_, MIN(filled_at) AS from_, MAX(filled_at) AS to_, MIN(created_at) AS run_at
FROM dbo.F2_Utility_History_Fill_Log
GROUP BY batch_id, table_name
ORDER BY run_at DESC;
*/
