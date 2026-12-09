-- 产品管理基础详情：新增 workbook_detail 列，承载参考站商品详情的工作簿数据
-- 结构对齐参考站 TrialProductDraft（单一 JSON 列，含利润试算行/竞品/供应商报价/产品改进点含淡旺季12月权重/关键词/备注）
-- 采用单一 LONGTEXT JSON 列：便于整体读写、避免主表结构膨胀；淡旺季为 12 元素数组。
-- 幂等：先查 information_schema，列不存在才 ADD；可重复执行。
-- 本库迁移在 db_admin/db_ai 连接上执行，故用 db_erp. 全限定名跨库操作。
SET NAMES utf8mb4;

SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_erp' AND TABLE_NAME='t_erp_material' AND COLUMN_NAME='workbook_detail'
);
SET @sql = IF(@col_exists = 0,
  'ALTER TABLE db_erp.t_erp_material ADD COLUMN `workbook_detail` LONGTEXT NULL COMMENT ''商品详情工作簿JSON(利润试算/竞品/供应商/改进点与淡旺季/关键词)''',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
