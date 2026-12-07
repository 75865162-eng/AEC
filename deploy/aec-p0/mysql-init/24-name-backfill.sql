-- 产品分析宽表-残缺商品名补全自愈：新增一条无参 quartz 任务，定时补全 name 为空但有 asin 的商品名。
-- 背景：产品分析页默认按建议补货量降序，一批残缺商品(name/price 均为 NULL，SKU 形如 amzn.gr./case)
--       被顶到第一页导致名称/销量/售价大量显示空。这批 SKU 在卖家 listing/pricing 里已不存在，
--       syncListings 补不到；但官方 Catalog API 按 ASIN 可查到商品名(实测约 70% 可补)。
-- 能力：复用已有 IProductCatalogItemService.fillMissingNames(auth, marketplaceid, limit)——
--       官方 Catalog getCatalogItem(summaries) 按 ASIN 回填 name，单条容错、600ms 限速、仅补 name IS NULL。
--       新增无参 refreshAllMissingNames() 遍历所有残缺商品按(授权,站点)分组循环补全，
--       controller GET /amazon/api/v1/report/product/amzProductRefresh/refreshAllMissingNames 异步触发。
-- 配套：宽表 SQL(ProductInfoMapper.analysisWideWhere) 增加 name 非空过滤，补不回名的残缺商品从分析页隐藏。
-- 幂等：fillMissingNames 仅补 name IS NULL，重复执行不覆盖；quartz 按 name 判重(NOT EXISTS)。
-- 防乱码：description 中文用 UNHEX(utf8) 写入，避免连接字符集导致二次编码。
SET NAMES utf8mb4;

-- 商品名补全自愈任务（每周日凌晨 2:00 低频执行，纯 HTTP path 调用）
-- id 284 为当前 max(283, 评论洞察任务已占283) 之后的空闲号；按 name 判重，重复执行不新增。
INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 284, 'AEC-SYNC-NAME-BACKFILL', 'aec-sync', '#', 5,
       UNHEX('E59586E59381E5908DE8A1A5E585A8E887AAE68488'),
       '0 0 2 ? * SUN', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/report/product/amzProductRefresh/refreshAllMissingNames', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-NAME-BACKFILL');
