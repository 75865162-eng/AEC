-- DHC：清除「商品关键字段关联完整性」历史孤儿问题 + 精确修正检测口径（受控手动执行，不进自动链路）
-- ============================================================
-- 背景（2026-12-16 生产只读审计）：
--   PRODUCT_KEY_MISSING 当前命中 34 条 P1（OPEN）。逐条核实生产主档 db_amazon.t_product_info：
--   这 34 条 sku / asin / marketplaceid / amazonAuthId / fnsku / parentAsin / oldid 全部为 NULL，
--   仅 name 有值，且商品名为葡语（疑似巴西站）、大量同名重复（2~4 条同名）。
--   即无任何 SKU/站点/授权账号锚点，无法从亚马逊 API 按商品名唯一回填 ASIN（强行回填=臆造，违反数据真实性红线）。
--   经判定为不可补录的历史孤儿数据，予以清除，不修改任何商品主档业务数据。
--
-- 处置（两步闭环，缺一不可）：
--   1) 修正检测口径：排除「sku/asin/marketplaceid/amazonAuthId 全空且仅有 name」的孤儿记录，
--      防止定时扫描（06/12/18 点）再次把这批孤儿扫成问题（清了又复发）。
--      有任一标识（可补录）的商品仍照常检出，口径精确不误伤（实测新口径命中 0，全库符合孤儿口径正好 33 条）。
--   2) 清除现有 34 条 OPEN 问题：先整表备份到 t_dq_issue_orphan_bak_20261216，再删除，可回滚。
--
-- 幂等：check_sql 为常量 UPDATE；备份表 IF NOT EXISTS；DELETE 重复执行影响 0 行。
-- 安全：不改任何商品主档；检测 SQL 仍为只读 SELECT；删除对象仅限该规则 OPEN 状态问题。
-- 回滚：执行 rollback-019-dq-exclude-orphan-product-key.sql。
SET NAMES utf8mb4;

-- 0) 前置核对（人工确认命中范围）：应为 34 条 OPEN、全部 rule_code=PRODUCT_KEY_MISSING
SELECT issue_status, COUNT(*) c
FROM db_amazon.t_dq_issue
WHERE rule_code = 'PRODUCT_KEY_MISSING'
GROUP BY issue_status;

-- 1) 备份将被清除的 34 条问题（幂等，保留原始记录供回滚/审计）
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_issue_orphan_bak_20261216 AS
SELECT * FROM db_amazon.t_dq_issue
WHERE rule_code = 'PRODUCT_KEY_MISSING' AND issue_status = 'OPEN';

-- 2) 修正检测口径：精确排除无锚点孤儿（有任一标识仍检出）；标志串与 44 种子脚本一致
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT sku AS object_id, asin AS asin, marketplaceid AS marketplace FROM db_amazon.t_product_info WHERE (sku IS NULL OR sku = '''' OR asin IS NULL OR asin = '''' OR marketplaceid IS NULL OR marketplaceid = '''') AND NOT ((sku IS NULL OR sku = '''') AND (asin IS NULL OR asin = '''') AND (marketplaceid IS NULL OR marketplaceid = '''') AND (amazonAuthId IS NULL)) /* EXCL_ORPHAN_20261216 */',
    updated_at = NOW()
WHERE rule_code = 'PRODUCT_KEY_MISSING';

-- 3) 清除现有 34 条 OPEN 孤儿问题（仅该规则 OPEN 状态）
DELETE FROM db_amazon.t_dq_issue
WHERE rule_code = 'PRODUCT_KEY_MISSING' AND issue_status = 'OPEN';

-- 4) 校验输出
SELECT 'check_sql_excl_orphan' AS item,
       (SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='PRODUCT_KEY_MISSING' AND check_sql LIKE '%EXCL_ORPHAN_20261216%') AS ok;
SELECT 'remaining_OPEN_product_key' AS item,
       (SELECT COUNT(*) FROM db_amazon.t_dq_issue WHERE rule_code='PRODUCT_KEY_MISSING' AND issue_status='OPEN') AS cnt;
SELECT 'backup_rows' AS item,
       (SELECT COUNT(*) FROM db_amazon.t_dq_issue_orphan_bak_20261216) AS cnt;

SELECT '=== DHC exclude-orphan PRODUCT_KEY_MISSING applied ===' AS result;
