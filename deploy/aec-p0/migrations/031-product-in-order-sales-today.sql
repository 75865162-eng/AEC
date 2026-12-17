-- =============================================================================
-- 迁移 031：销量采集表 t_product_in_order 新增「当日销量」sales_today 列
-- 背景：置信度诊断弹窗显示"今日销量"全部缺失。经核查 Quartz 采集任务健全
--       (AEC-SYNC-ORDER 15min / AEC-SYNC-SUMMARY-ORDER 30min / AEC-SYNC-REPLENISH-CALC 每天8:10)，
--       但 sales_today 这一档从未接入采集链路：t_product_in_order 无该列、
--       selectByAuth 聚合 SQL 只算 7/15/30 天、补货源 SQL 只取三档。
-- 方案：新增 sales_today 列，采集任务按 purchase_date>=CURDATE() 聚合当日销量落库，
--       补货引擎读取并写入 t_replenish_result.sales_today（该列已存在）。
--       今日销量保留 NULL 语义：无当日数据不补零、不臆造（诊断口径）。
-- 执行：sudo docker exec -i wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" --default-character-set=utf8mb4 < 本文件
--       执行前确认列不存在：SELECT COUNT(*) FROM information_schema.COLUMNS
--       WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_product_in_order' AND COLUMN_NAME='sales_today'; 应为 0。
-- 回滚：rollback-031-product-in-order-sales-today.sql
-- =============================================================================

-- 1)新增列（MySQL 8.0 无 ADD COLUMN IF NOT EXISTS，执行前人工确认列不存在）
ALTER TABLE `db_amazon`.`t_product_in_order`
  ADD COLUMN `sales_today` INT DEFAULT NULL
  COMMENT '当日销量(订单口径),purchase_date>=CURDATE()聚合,NULL=无当日数据' AFTER `lastupdate`;

-- 2)校验输出
SELECT COUNT(*) AS total_rows,
       SUM(sales_today IS NOT NULL) AS with_today
FROM `db_amazon`.`t_product_in_order`;

-- 3)确认补货结果表已有 sales_today 列（应>=1）
SELECT COUNT(*) AS result_has_sales_today
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='sales_today';
