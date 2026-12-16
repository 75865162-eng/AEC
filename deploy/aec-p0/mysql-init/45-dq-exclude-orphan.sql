-- 【2026-12-16 孤儿口径固化】PRODUCT_KEY_MISSING 精确排除无锚点历史孤儿商品。
-- 背景：34 条 P1 孤儿（sku/asin/站点/账号/oldid 全空、仅 name，且大量同名）无法从 API 按名回填，
-- 判定为不可补录的历史残留，已由受控迁移 019 清除存量问题。本脚本把检测口径固化到部署链路，
-- 以新编号增量执行（不改 44 的历史 checksum），防止后续部署/重建库时口径回退到"全空也命中"。
-- 幂等：常量 UPDATE + 标志串判断，重复执行结果一致；检测 SQL 仍为只读 SELECT，不改业务数据。
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT sku AS object_id, asin AS asin, marketplaceid AS marketplace FROM db_amazon.t_product_info WHERE (sku IS NULL OR sku = '''' OR asin IS NULL OR asin = '''' OR marketplaceid IS NULL OR marketplaceid = '''') AND NOT ((sku IS NULL OR sku = '''') AND (asin IS NULL OR asin = '''') AND (marketplaceid IS NULL OR marketplaceid = '''') AND (amazonAuthId IS NULL)) /* EXCL_ORPHAN_20261216 */',
    updated_at = NOW()
WHERE rule_code = 'PRODUCT_KEY_MISSING'
  AND (check_sql IS NULL OR check_sql NOT LIKE '%EXCL_ORPHAN_20261216%');

SELECT '=== 45-dq-exclude-orphan applied ===' AS result;
