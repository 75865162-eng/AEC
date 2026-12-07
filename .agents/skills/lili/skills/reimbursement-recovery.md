---
name: reimbursement-recovery
description: "核查未核销库存事件及赔付记录，按可追溯来源区分已记录赔付、未匹配和无法确认。 Review unreconciled inventory events and reimbursement records with traceable evidence. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
---

# 索赔追回

分别查询库存事件、赔付报告与财务交易，识别需要核查的未核销库存事件。不得仅凭 SKU、数量或日期推断赔付关联或索赔资格。

## 步骤

1. 从 `amazon.stores.list` 选择本次授权的单个 ERP sellerAccountId 与 marketplaceId。不得用 Amazon Seller ID 代替 ERP 账号 ID。
2. 用 `data_list_tables`、`data_describe_table` 和 `data_sync_status` 检查 `inventory_events`、`reimbursements`、`finance_transactions` 的实际可用性、字段、日期语义和最近同步状态。
3. 优先用 `reimbursement_analyze` 对同一 sellerAccountId、marketplaceId 和日期范围执行分析。若当前 MCP 未暴露该专用工具，则用 `data_query` 分别分页读取 `inventory_events`、`reimbursements`、`finance_transactions`，并用 `data_sync_status` 核对报告发布、失败及覆盖状态。
4. 若分析为 `PARTIAL_DATA` 或达到每域 20 页上限，用 `reimbursement_get_events`、`reimbursement_get_payments`、`finance_get_transactions` 独立续读。核对各页总数；若查询未返回、失败、未归因或未发布，停止相关结论并报告具体状态。空数组不能当作零业务量。
5. 只按来源定义明确、且代码/契约验证过的共同事件标识关联。不能用 sellerSku、ASIN、数量、金额、日期接近或 reimbursement-id 与 event reference-id 的文本相似性建立关联。
6. 对未核销量为非零的事件列入核查。没有可靠赔付关联时标记 `UNMATCHED`，支付状态标记 `UNABLE_TO_CONFIRM`；数量缺失或无法解析时标记 `NEEDS_REVIEW`。未匹配不能推断为未赔付。
7. 将赔付报告记录与财务交易分别列示。只有可靠共同标识才能确认财务交易属于特定事件；否则标为 `UNMATCHED`。赔付报告中的记录本身不自动证明已入账或已收款。
8. 原始数量和金额保持字符串精度；金额仅在币种已知、格式可安全解析时按币种汇总。按 reportId 分组，不跨重叠报告相加；币种缺失或金额格式不明确时保留原文并停止该行金额合计。
9. 最终输出店铺/站点、各数据源、查询区间及日期语义、页数/总数、覆盖和缺失状态、未核销量、按报告/币种分组的赔付数量与金额、未匹配记录、证据引用及限制。没有有效赔付关联时不得声称 `PAID`、`PARTIALLY_PAID` 或 `UNPAID`。
10. 若任务已成功但状态为 `ARCHIVED_SITE_PENDING`，或覆盖为 `ATTRIBUTION_PENDING` / `NO_PUBLISHED_REPORT`，按“原件已采集并隔离，等待站点归属核验”处理；不要重复请求相同报告，不把 0 行当作无事件。转入现有报告归属恢复审批，只有行级站点证据通过并发布后才继续查询。
11. 只有报告创建失败、解析失败或数据确实未请求时才考虑补采；先查看 `data_sync_status`。`data_sync_start` 只创建有界审批申请；未获批并成功发布前，不得声称补采已执行。

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `data_list_tables` — START HERE whenever the user asks anything about their Amazon business — 销量/订单/广告花费/ACOS/库存/退货/换货/利润/流量 (sales, orders, ad spend, inventory, returns, exchanges, profit, traffic). Lists the SQL tables in this seller's REAL store extract (orders, inventory, returns, replacements = FBA exchanges, ads daily metrics, finance, restock engine outputs) with row counts and descriptions. Use data_describe_table for columns, then data_query to run SQL.（无入参）
- `data_describe_table` — Column names and types for one table in the store extract, plus what the table means. Call before writing SQL against an unfamiliar table.
  - 类别：只读
  - 参数：
    - `table`（必填）
- `data_sync_status` — Status of the account's data syncs: the latest run per kind (orders, inventory, returns, finance, insights) with success/failure and row counts, plus when the SQL extract was last built. Poll after data_sync_start.（无入参）
- `data_query` — Answer any question about the seller's REAL Amazon store data — 销量、订单、广告花费、ACOS、库存、退货率、利润 — with one read-only DuckDB SQL query: the primary tool for analysis, aggregation, trends, rankings, and joins across orders/ads/inventory/returns (e.g. return rate by SKU = returns joined to orders), plus slicing the restock engine's outputs. Free and instant — prefer this over paid diagnostics for any statistics question. Standard SQL plus DuckDB functions; results capped at 200 rows (aggregate or LIMIT/OFFSET for more). Writes and multi-statement scripts are rejected.
  - 类别：只读
  - 参数：
    - `sql`（必填）
- `reimbursement_get_events` — （工具定义未在 catalog 中找到，可能需在线 meta_load_skill 获取）
- `reimbursement_get_payments` — （工具定义未在 catalog 中找到，可能需在线 meta_load_skill 获取）
- `finance_get_transactions` — （工具定义未在 catalog 中找到，可能需在线 meta_load_skill 获取）
- `reimbursement_analyze` — （工具定义未在 catalog 中找到，可能需在线 meta_load_skill 获取）
- `data_sync_start` — Sync ALL account data from Amazon SP-API into the store extract: orders, inventory, returns, FBA exchanges, finance (fees, settlements, reimbursements), traffic reports, storage costs, listings, buy box, sales rank and the rest. Runs in the background — poll data_sync_status; when runs succeed, data_query sees the fresh data automatically. Use when the seller wants up-to-date numbers. (Ads reports sync separately via ads_start_sync.)（无入参）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
