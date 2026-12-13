# AEC ERP 长期规则：amzn.gr. 开头的 SKU 永不拉取、永不入库

> 生效日期：2026-12-14。**永久规则，以后所有数据同步/报告拉取任务必须遵守。**
> 这是"以后都不要拉取"的硬性要求，来源用户明确指令。任何新增/修改的数据同步、报告拉取、商品同步代码，都不得把 `amzn.gr.` 开头的 SKU 写回系统。

---

## 规则：SKU 以 `amzn.gr.` 开头一律过滤

- **背景**：`amzn.gr.` 是 amazon.gr（希腊站）生成的一批虚拟物流 SKU（形如 `amzn.gr.1U-0DPF-HD9X-7-...`）。这批商品早已不在卖家 listing/pricing 中存在（历史 404），属于残留的残缺商品数据（name/price 多为 NULL）。它们随官方报告（库存/订单/财务/FBA 费用等）被拉回并入库，反复污染商品主数据与各业务表，且会被数据质量中心扫成"成本缺失"等问题显示在首页。
- **要求**：任何来源、任何模块，只要 SKU（含 sku / msku / SellerSKU / fnsku 等 SKU 语义字段）以 `amzn.gr.` 开头（**大小写不敏感**），一律**不入库、不落库、不展示**。
- **判断口径**：字段值（trim 后、允许前置引号）以 `amzn.gr.` 开头即命中；普通文本中偶然出现 amzn.gr 字样（描述、邮箱域名如 support@amzn.gr.com）不构成字段起始，**不误伤**。

## 已落实的代码防线（两处，务必保留）

1. **报告拉取公共入口**：`aec/aec-amazon/amazon-boot/src/main/java/com/aec/amazon/report/service/impl/ReportServiceImpl.java` 的 `download()` 中，传给 `treatResponse()` 的 BufferedReader 被包装为 `SkuFilteringBufferedReader`。
   - 工具类：`aec/aec-amazon/amazon-boot/src/main/java/com/aec/amazon/report/util/SkuFilteringBufferedReader.java`
   - 覆盖全部基于 `readLine()` 的报告解析器（39+ 个：库存/订单/财务/FBA 费用/退货等），在入库最上游丢弃 amzn.gr. 数据行。
2. **商品 listing 同步入口**：`aec/aec-amazon/amazon-boot/src/main/java/com/aec/amazon/product/service/impl/ProductBatchSyncServiceImpl.java` 的 `syncOne()` 中，拿到 sku 后若以 `amzn.gr.` 开头直接跳过。
   - 单测：`aec/aec-amazon/amazon-boot/src/test/java/com/aec/amazon/report/SkuFilteringBufferedReaderTest.java`（4 项全绿）。

## 数据清理（2026-12-14 已执行）

- 生产 `db_amazon` 共 25 张业务表约 4807 行 amzn.gr. 数据已删除；另有 `t_dq_issue` 15 条、`t_dq_issue_evidence` 30 条关联数据已删除。
- 删除前均已备份到 `db_amazon._bak_amzngr_*`（28+ 张备份表 + `_bak_amzngr_dq_issue`/`_bak_amzngr_dq_evidence`），可回退。
- 清理后全库业务表 amzn.gr. 残留 = 0；首页数据质量中心 OPEN 问题数 1181 → 1166（减少的 15 条即 amzn.gr. 残缺商品）。
- 注意：历史备份表（表名含 `_bak_`、`_archive`、`_bak_pre_backfill_` 等）中可能仍保留 amzn.gr. 数据用于追溯，**不删除备份表**；这些备份表不参与前端展示。

## 以后新增同步代码时的检查清单

- [ ] 新增的报告解析器是否继承 `ReportServiceImpl`？若是，自动受 `SkuFilteringBufferedReader` 保护。
- [ ] 若不走报告（如直连 SP-API、广告 API、第三方库存），写入前必须显式过滤 `sku` 以 `amzn.gr.` 开头的行。
- [ ] 严禁用"删除后依赖定时任务重算"代替源头过滤——必须从拉取入口杜绝。
