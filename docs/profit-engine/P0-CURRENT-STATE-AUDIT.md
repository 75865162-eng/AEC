# P0 现状审计报告 — Amazon ERP 利润引擎与财务数据底座

审计日期：2026-12-11
审计范围：代码（前端/后端/API/同步任务）+ 生产数据库只读结构检查
审计原则：只审计，不改任何生产数据、不改代码、不重建表。所有结论附真实证据。
证据来源：本地代码 `/workspace/aec`；生产库 `db_amazon`/`db_finance`/`db_admin`/`db_amazon_adv`（只读 SELECT/DESC/SHOW）。

---

## 0. 执行摘要（先看结论）

用户报告的"毛利润 0 元、毛利率 68%"是**真实存在的数据缺陷**，已定位到确定的代码根因与数据证据。它不是一个显示问题，而是暴露出三套互不相通的利润计算体系：

| 体系 | 表 | 口径 | 数据现状 | 被谁使用 |
|---|---|---|---|---|
| A. 选品预估利润 | `t_product_in_profit.profit_week` | 单件预估毛利 × 7日销量（基于 FBA Fee 报表估算，未扣广告） | 181 行中 79 行 NULL、39 行 0，仅 55 正 8 负；**37 行"毛利=0 但毛利率>0"** | 商品列表/产品分析利润列（用户所见的"核心利润页面"） |
| B. 财务结算利润 | `t_amz_settlement_summary_sku_month.profit` | 结算真实财务口径（principal/commission/fbafee/refund…全科目） | 279 行真实数据，226 正 51 负，健康 | 独立财务结算模块 `SettlementSummarySkuMonthController` |
| C. 单件成本明细 | `t_product_in_profit.costDetail`(JSON) | `getProfitByAmazonData` 单件推算 | 明细中 `profit` 有真实值（如 35.95） | 仅作 JSON 存储，未与 A 对齐 |

**核心结论**：A/B/C 三套利润互不核对。用户看到的"毛利0/毛利率68%"来自体系 A，其 `profit_week` 在 7 日销量缺失时被**写死为 0**（`SummaryOrderReportServiceImpl:1219`），而毛利率照常写入——这是"用 0 掩盖数据缺失"，违反最高原则第 5/6 条。同时体系 B（真实财务利润）有完整数据却**未接入利润页面**。

按用户原则第 4 条（不允许只改前端公式掩盖后端问题）、第 9 条（新旧结果可对比不覆盖），**第一阶段不修任何代码**，本报告仅审计。

---

## 1. 代码审计

### 1.1 利润页面前端组件

| 组件 | 路径 | 说明 |
|---|---|---|
| 产品分析宽表 | `aec-ui/src/views/amazon/listing/analysisWide/index.vue` | 毛利/毛利率列来自 API `analysis/wideList`；表头问号提示注明"复用 profit_week / margin_week，未扣广告费" |
| 利润计算器 | `aec-ui/src/views/amazon/profit/calculator/components/profit_deatils.vue` | 单件利润测算（选品口径） |
| 商品利润明细 | `aec-ui/src/views/amazon/listing/products/components/profit_details.vue`、`product_customs/components/profit_details.vue` | 展示 costDetail |
| 利润报表 | `aec-ui/src/views/amazon/payment/profitReport/` | 结算财务侧 |

### 1.2 利润统计 API 与后端服务

- 宽表 API：`/amazon/api/v1/report/product/analysis/wideList`
  - SQL 在 `ProductInfoMapper.xml:1058-1062`：`grossProfit = profit.profit_week`、`grossMargin = profit.margin_week`、`avgGrossProfit = profit_week / sales_seven`。
  - 明确注释："复用 AEC 商品维度生产口径 profit_week（单件毛利×7日销量,未扣广告）=毛利; margin_week=毛利率"。
  - **证据**：`ProductInfoMapper.xml` 第 918、1058-1062 行。
- 核心计算服务：`ProfitServiceImpl.java`（1700 行），入口 `getProfitByAmazonData()`（1145 行）。
  - 输入：`profitCfg`（利润方案）、`cost`（采购成本，来自 `t_product_info.price`）、`price`（售价，来自 buyprice）`、fbaFee`（FBA Estimated Fee 报表）、`ref`（佣金费率表）。
  - **这是"选品预估"口径，不是"实际销售+财务结算+广告"核算口径**。销售收入用的是 `price`（标价）而非真实销售收入；各项费用多为报表估算/费率推算。
  - **证据**：`ProfitServiceImpl.java:1145-1244`。
- 各国站点独立实现：`USProfitServiceImpl`/`EUProfitServiceImpl`/`UKProfitServiceImpl` 等 12+ 个，`factoryProfitServiceByCountry()` 分派。

### 1.3 "毛利0但毛利率68%"确定根因（P0）

写入 `profit_week` 的唯一方法：`SummaryOrderReportServiceImpl.java` 约 1150-1227 行（方法内 `sys` 为 `ProductInProfit`）：

```java
// 1185-1190：deatail.getMargin() 为 null 时，profit_week 和 margin_week 双双补 0 并 return
String margin = deatail.getMargin();
if (margin == null) {
    sys.setProfitWeek(new BigDecimal("0"));      // ← 补零
    sys.setMarginWeek(new BigDecimal("0"));
    return;
}
...
// 1213-1221：sales7 为 null 时，profit_week 补 0，但 margin_week 仍写真实值
if (margin.length() >= 2) {
    margin = margin.substring(0, margin.length() - 1);
    if (map.get("sales7") != null) {
        sys.setProfitWeek(deatail.getProfit().multiply(new BigDecimal(map.get("sales7").toString())).setScale(6, ...));
        sys.setMarginWeek(new BigDecimal(margin));
    } else {
        sys.setProfitWeek(new BigDecimal("0"));   // ← 毛利被补零
        sys.setMarginWeek(new BigDecimal(margin)); // ← 毛利率照常写入 → 矛盾!
    }
}
```

- **因果链**：`sales7`（7日销量，来自订单汇总）缺失 → `profit_week=0`，但 `margin_week` 写入真实毛利率（如 65.89）→ 前端"毛利0/毛利率68%"。
- 同时 `costDetail`（1226 行 `sys.setCostdetail(GeneralUtil.toJSON(deatail))`）存的是 `deatail.profit`（真实单件毛利，如 35.95），**与 profit_week=0 直接冲突**。
- **证据**：代码 `SummaryOrderReportServiceImpl.java:1185-1226`；数据库 37 行矛盾数据（见 2.2）。

### 1.4 刚合入的"兜底补丁"风险（P0，须复核）

远端提交 `187b7c29`（2026-12-11 01:48）针对毛利算不出打了兜底：
- `ProfitServiceImpl.java:1153`：`ref==null` 时不再 NPE，`checkLight(..., null)`。
- `ProfitServiceImpl.java:1602`：费率表无匹配品类时 `return sellingPrice × 0.15`（**硬编码 15% 佣金兜底**）。
- 提交说明还提到"配合生产导入 9 张预置费率表"。

**审计意见**：
- 15% 硬编码属于用户明令禁止的"硬编码/假设"（原则第 5/11 条）；佣金是利润关键项，硬编码会系统性扭曲毛利，**必须复核并在统一引擎中改为可追溯的真实费率或缺数据标记**。
- 该补丁修的是"NPE 导致 detail=null"，与 `profit_week` 因 sales7 缺失补零是**两个不同问题**，合并合入不代表毛利0问题已解决。
- 需核实生产"9 张预置费率表"是否已导入、数据是否权威（本审计未验证其来源与准确性）。

### 1.5 Amazon SP-API / Ads API 接入

- 财务/结算：控制器 `amzFinAccount/refreshAmzFin`、`refreshAmzFinData`；报表申请 `requestReport/SettlementReport`、库存 `InventoryReport`、FBA Fee `FbaFeeReport`。同步任务见 1.7。
- 广告：独立服务 `amazonadv`，`advschedule/requestReport|readReport|requestSnapshot|readSnapshot|refreshSummaryAll|refreshListPortfolios`。
- 字段级映射见 `API-FIELD-MAPPING.md`。

### 1.6 SKU/ASIN/父ASIN 关联

- 结算表 `t_amz_settlement_summary_sku_month` 含 `sku/msku/asin/parentasin`（字段存在），但**实际填充率**：279 行中 `sku`/`asin` 100% 有值，`parentasin` **250 行空（89.6%）**、`pid` **250 行空（89.6%）** → 父 ASIN 汇总、关联商品主档的能力严重不足（证据见 DATA-GAP-REPORT.md）。币种 USD 205 / CAD 68 / MXN 6。
- 利润宽表通过 `t_product_info.asin` 关联（`ProductInfoMapper.xml:918` 注释），pageviews 用 ASIN、广告用 SKU/MSKU——历史上多次出现 msku/ASIN 关联断裂（见既往修复）。

### 1.7 定时同步任务（db_admin.t_sys_quartz_task，46 个启用）

财务/结算/库存/广告相关：

| 任务 | cron | 端点 |
|---|---|---|
| AEC-SYNC-FIN | 0 40 4 * * ? | amzFinAccount/refreshAmzFin |
| AEC-SYNC-FIN-DATA | 0 45 4 * * ? | amzFinAccount/refreshAmzFinData |
| AEC-SYNC-REQ-SETTLEMENT | 0 10 5 * * ? | requestReport/SettlementReport |
| AEC-SYNC-REQ-INVENTORY | 0 5 5 * * ? | requestReport/InventoryReport |
| AEC-SYNC-REQ-FBAFEE | 0 15 5 * * ? | requestReport/FbaFeeReport |
| AEC-SYNC-INVENTORY | 0 15 1 * * ? | inventry/taskInventoryData |
| AEC-SYNC-ADV-REQ/READ/SNAPSHOT/READSNAP/SUMMARY/PORTFOLIO | 6:00 起，每 30 分钟 | amazonadv/advschedule/* |

### 1.8 缓存与刷新

- 利润结果按 `lastupdate` 判定新鲜度；`ProductInProfitMapper.xml:39` 有"7 天前置 profit_week=null"的清理逻辑（`update t_product_in_profit set profit_week=null where lastupdate < CURDATE()-7`）——这也可能是部分行 `profit_week` 为 NULL 的原因之一（数据过期被主动置空）。
- 仪表盘/宽表无统一利润结果服务，各 SQL 直接读快照表。

---

## 2. 数据库审计（生产只读）

### 2.1 全库表概览

- `db_amazon`：180+ 表，含完整结算/财务/库存/广告/FBA费用体系。
  - 结算类：`t_amz_settlement_*`（report/summary_day/summary_month/summary_sku/summary_sku_month 及 cny/usd 变体、archive）。
  - 财务类：`t_amz_transaction_report`、`t_amz_payment_report`、`t_orders_financial`、`t_amz_fin_account`、`t_amz_fin_user_item*`。
  - 库存类：`t_inventory_report`(2320 行)、`t_inventory_reserved_report`、`t_amz_rpt_inventory_*`、`t_amz_inventory_planning`。
  - 广告类：`t_product_in_adv`(247 行)、`t_amz_adv_*`。
  - 利润结果：`t_product_in_profit`(181 行)。
  - 汇率：`t_exchangerate`(31 行)、`t_exchangerate_his`。
- `db_finance`：45 表，总账/凭证/科目/发票/对账体系完整。
- `db_admin`：Quartz 任务、菜单、字段配置、迁移记录。
- `db_amazon_adv`：广告原始报表表（rpt2_sp_* 等 30+ 表）。

### 2.2 关键数据表真实状态（证据）

| 表 | 记录数 | 新鲜度/分布 | 判定 |
|---|---|---|---|
| `t_product_in_profit` | 181 | profit_week: 79 NULL / 39 零 / 55 正 / 8 负；**37 行零毛利正毛利率**；lastupdate 2026-12-11 02:47 | **异常**（用户所见页面数据源） |
| `t_amz_settlement_summary_sku_month` | 279 | profit: 226 正 / 51 负 / 2 零；posted_date 2026-10~12 | 健康（真实财务利润，未接入页面） |
| `t_amz_transaction_report` | **0** | 空表 | **P0 缺口**：财务交易明细未落库 |
| `t_amz_payment_report` | **0** | 空表 | **P0 缺口**：付款明细未落库 |
| `t_orders_financial` | **0** | 空表 | **P0 缺口**：订单财务流水未落库 |
| `t_product_in_adv` | 247 | adv_spend7 合计 3027.57；lastupdate 2026-12-10 11:07 | 健康 |
| `t_inventory_report` | 2320 | — | 有数据 |
| `t_inventory_reserved_report` | 2320 | 含 reserved_qty/customerorders/fc_transfers/fc_processing | 有数据，预留明细可用（需防与 reserved_qty 重复统计） |
| `t_amz_rpt_inventory_detail` | **0** | 空表 | 缺口：库存明细报告未落库 |
| `t_product_price_his` | **0** | 空表 | **P0 缺口**：采购成本无历史版本 |
| `t_exchangerate` | 31 | — | 有数据 |

### 2.3 成本/头程/自定义费用表缺失

- 采购成本：仅 `t_product_info.price`（单一当前价），`%cost%` 表为空 → **无成本历史版本**，违反原则第 6 条。
- 头程物流分摊：db_amazon 无 `%head%`/`%first%` 独立表；头程信息可能散在 `t_product_in_profit.shipmentfee`/`othersfee`，不可追溯批次。
- 自定义费用：`%custom%fee%` 无独立表；仅有 `t_manual_processing_fee`（亚马逊费用）、`t_product_in_profit.othersfee`。

### 2.4 FBA 可售天数公式差距

现有（`ProductInfoMapper.xml:257-270`）：
```
可售量 = afn_fulfillable_quantity + reserved_fc_transfers + reserved_fc_processing
日均 = sales_month×0.2/30 + sales_seven×0.5/7 + sales_fifteen×0.3/15
```
与目标差距：
- 缺少 `afn_inbound_shipped_quantity`、`afn_inbound_receiving_quantity`（目标公式要求纳入）。
- 日均仅 7/15/30 加权，不支持 7/30/60/90 独立周期。
- 已有 `nullif(...,0)` 防除零（这部分符合"日均0不除零"要求）。

---

## 3. 费用归类与金额标准化审计

- 结算表已有科目字段：`principal`（销售收入）、`commission`、`fbafee`、`refund`、`shipping`、`promotion`、`tax`、`otherfee`、多项 `share_*`（仓储/长期仓储/广告花费/优惠券/预留/赔付/处置/店铺其他费）分摊、`local_*`（本地成本/头程/FIFO）、`profit_*`（VAT/公司税/关税/汇损/滞销/平台费/其他）——**科目体系远比利润页面用的 profit_week 完整**。
- 但缺统一"财务科目映射表"与"归类规则版本"字段；交易唯一键、正负号约定、原始币种+标准化金额+汇率日期的完整性需逐字段核实（见 API-FIELD-MAPPING.md）。
- 风险点（原则第 7 条）：`share_adv_spend_fee`（分摊广告费）与 `rpt_adv_spend_fee`（报表广告费）并存，需确认不与广告表 `adv_spend7` 重复扣除；`rpt_adv_sales` 为广告归因销售额，不得当收入重复计入。

---

## 4. 待确认事项（需用户/数据负责人拍板）

1. 利润页面是否应以体系 B（结算真实财务利润 `settlement_summary_sku_month.profit`）为唯一口径，还是以体系 A 为基础重建统一引擎？
2. 刚合入的 15% 硬编码佣金兜底是否保留？如不保留，缺费率时如何标记（禁止补零）？
3. 采购成本历史：是否新增成本快照表（按月/按批次），并回溯历史月份？
4. 财务交易明细表（transaction/payment/orders_financial）为空：是否重新接入 SP-API Finance 拉取，还是以结算汇总为准？
5. 统一利润结果是否新建独立表（如 `t_profit_result_v2` + version 字段），保留旧结果以便对比（原则第 9 条）？

---

## 5. 审计方法与局限

- 全部结论基于 2026-12-11 生产库只读查询与本地代码；未做任何写操作。
- 未核实：9 张预置费率表的权威性与准确性；SP-API 各字段在生产环境的实际填充率（部分表 0 行）；广告归因与财务费用的重复计算细节——这些列为后续 P0 子任务。
- API 字段级逐项映射见 `API-FIELD-MAPPING.md`；差距清单见 `DATA-GAP-REPORT.md`；迁移方案见 `DATABASE-MIGRATION-PLAN.md`。
