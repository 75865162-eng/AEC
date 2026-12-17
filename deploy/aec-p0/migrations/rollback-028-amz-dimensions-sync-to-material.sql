-- ============================================================================
-- 028 回滚脚本：撤销亚马逊尺寸同步到本地产品
-- 依据持久日志表 t_dim_sync_028_log 精确回滚，只动本次同步的行
-- 步骤：① 把 material.pkgDimensions 置回 NULL（仅当指向本次new_dim_id）
--       ② 删除本次新增的 t_dimensions 记录
--       ③ 删除日志表
-- ============================================================================
SET NAMES utf8mb4;

-- 0. 前置核对
SELECT 'ROLLBACK_本次同步行数' AS chk, COUNT(*) AS n FROM db_erp.t_dim_sync_028_log;

-- 1. 还原物料主档（只还原仍指向本次new_dim_id的行，避免覆盖后续人工改动）
UPDATE db_erp.t_erp_material m
JOIN db_erp.t_dim_sync_028_log g ON g.material_id = m.id
SET m.pkgDimensions = NULL
WHERE m.pkgDimensions = g.new_dim_id;

-- 2. 删除本次新增的尺寸记录
DELETE d FROM db_erp.t_dimensions d
JOIN db_erp.t_dim_sync_028_log g ON g.new_dim_id = d.id;

-- 3. 删除日志表
DROP TABLE IF EXISTS db_erp.t_dim_sync_028_log;

-- 4. 回滚后核对
SELECT 'ROLLBACK_后pkg覆盖' AS chk,
       COUNT(*) AS total,
       SUM(pkgDimensions IS NOT NULL AND pkgDimensions > 0) AS has_pkg
FROM db_erp.t_erp_material WHERE isDelete = 0;
