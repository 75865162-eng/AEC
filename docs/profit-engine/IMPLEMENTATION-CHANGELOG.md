# 实施变更记录（IMPLEMENTATION-CHANGELOG）

日期：2026-12-11

## 阶段一：全面审计（本次完成）
严格按执行纪律，本阶段**只读审计，未做任何实施**：
- 未修改生产数据（无 DML/DDL）。
- 未修改任何业务代码。
- 未重建数据库或替换业务模块。
- 未修改前端公式掩盖问题。
- 未用模拟数据、未用当前采购价覆盖历史成本。
- 未覆盖历史利润结果。

### 本阶段产出（docs/profit-engine/）
1. `P0-CURRENT-STATE-AUDIT.md` — 代码+数据库现状审计（含毛利0根因、三套口径、兜底补丁风险）
2. `API-FIELD-MAPPING.md` — SP-API/Ads API 字段级映射与状态
3. `PROFIT-FORMULA-SPEC.md` — 统一利润公式规范（目标）
4. `DATA-GAP-REPORT.md` — 差距清单（12 项，P0×5/P1×5/P2×2）
5. `DATABASE-MIGRATION-PLAN.md` — 数据库迁移方案草案
6. `PROFIT-DATA-CENTER-UI.md` — 利润数据中心六大模块规划稿
7. `PROFIT-ENGINE-TEST-REPORT.md` — 测试计划（待实施，无伪造结果）
8. 本文件 — 变更记录

### 关键发现摘要
- 毛利0根因：`SummaryOrderReportServiceImpl:1219` 在 sales7 缺失时写死 profit_week=0，但 margin_week 写真实值 → 37 行矛盾数据。
- 三套利润口径互不统一：选品预估(profit_week) / 结算财务(profit) / 单件明细(costDetail.profit)。
- 刚合入 187b7c29 引入 15% 硬编码佣金兜底（违反禁止硬编码原则，需复核）。
- 财务逐笔明细表全空、采购成本无历史版本、父ASIN关联89.6%缺失。

## 待用户确认（进入阶段二的前置）
1. 利润页面统一以哪套口径为准（建议结算真实财务利润）。
2. 15% 硬编码佣金兜底的处理（建议改可追溯费率+缺数据告警）。
3. 采购成本历史方案与数据回溯来源。
4. 是否新建 t_profit_result_v2 并存表（建议是）。
5. 财务明细补拉的历史区间与限流策略。

## 阶段二：统一利润引擎实施（2026-12-11，本轮完成）

### 用户拍板口径
1. 利润页面按**结算真实财务利润**（链路完整即为体系B）。
2. 15% 硬编码佣金兜底、毛利补零兜底**全部移除**；拉不到正确数值显示 `-`/`--`。
3. 采购成本历史表**不新建**，用现有 `t_product_info.price` 兜底；不建 `t_profit_result_v2` 并存表。
4. 财务明细补拉**最近三个月**。
5. 唯一标准公式（最终版）：毛利润 = 销售收入 − 销售调整收入 − 其他收入 − 平台交易费用 − 退款 − 广告 − 仓储服务 − 采购成本 − 头程 − 自定义费用；毛利率 = 毛利润/销售收入×100%，收入0显示 `--`。

### 落地改动（6 个代码文件 + 公式规范文档）
| 文件 | 改动 |
|---|---|
| `ProfitServiceImpl.java` | 移除 `calculateReferralFee` 15% 硬编码兜底（无费率返回 null）；3 处调用点加 null 防护，费率缺失整条利润返回 null |
| `SummaryOrderReportServiceImpl.java` | sales7 缺失、margin 缺失时 `profit_week/margin_week` 不再补 0，改 NULL（修复"毛利0/毛利率68%"根因） |
| `AmzSettlementSummarySkuMonthServiceImpl.java` | 表达式异常时 `setProfit(0)` 改 `setProfit(null)`，不伪装零利润 |
| `ProductInfoMapper.xml` | 宽表 `selectAnalysisWideList` 利润三列从 `t_product_in_profit.profit_week/margin_week` 切到结算表最近结算月真实财务利润；毛利率=profit/principal×100，收入0为NULL |
| `ProductAnalysisWideVo.java` | 利润字段注释改为结算真实财务口径 |
| `analysisWide/index.vue` | 公式 tooltip 改为唯一标准公式；毛利率缺数据/收入0显示 `--`；汇总毛利率改算术平均（不再用7日销售额加权） |

### 统一引擎说明
复用现有结算引擎（`AviatorEvaluator` 表达式 + 全科目 env），`profit = setincome − 成本项`，
抽样验证符合唯一标准公式（如 principal=24.99, commission=-3.75, fbafee=-5.22 → profit=16.02）。
不新建引擎服务/结果表，符合"最小改动+不新建并存表"。

### 链路完整性验证（生产只读）
- 结算表 3318 行，`profit` 无 NULL，SKU/ASIN 100% 有值；仅覆盖 US/CA/MX 三站点。
- 1293 在售自有商品中 174 个（13.5%）有结算数据；已覆盖站点内 SKU 关联率 99.5%。
- 切换后无结算数据的 SKU 毛利/毛利率显示 `-`/`--`（符合"拉不到就显示横杠"原则）。

### 编译/构建验证
- 后端 `mvn compile`（aec-amazon 模块）：EXIT=0。
- 前端 `pnpm build`（NODE_OPTIONS 4G 堆）：EXIT=0。

### 阶段三（部署后执行）
- commit/push → 部署 → 触发 transaction report 最近三个月补拉 → Playwright 前台验收利润列。

### 前台验收结果（首轮部署 99a40cef，已通过）
- wideList 返回 50 行：45 行有结算真实毛利（诊断 ok）、5 行无结算数据（missing_settlement，毛利/毛利率/单件毛利均为 null，前端显示 -/--）。
- 抽样核对 API 毛利 = 结算表真实 profit：`7W-V0ZN-G2LT` API 623.38 = 结算 11月 623.38；毛利率 33.56% = 623.38/1857.57；单件 4.359 = 623.38/143。取最近结算月（11月，非10月）正确。
- 缺数据行三字段均 null（不补零），符合规范。

### 财务明细拉取根因与修复（GAP-04）
- 触发 `/requestReportParam?type=GET_DATE_RANGE_FINANCIAL_TRANSACTION_DATA&start=2026-09-15&end=2026-12-11&ignore=true` 后，
  日志显示 `[TransactionReport] Found 0 reports`，`t_report_requestrecord` 无该类型记录，三张明细表仍为 0 行。
- **根因**：`ReportAmzTransactionServiceImpl.requestReport` 重写了基类，仅用 `getReportsAsync` 查询账号下"已存在"报表并登记，
  从不主动 `createReport` 申请；账号无现成报表时恒为 0。这正是三张财务明细表长期为空的根因。
- **修复**：在重写方法开头补 `super.requestReport(...)`，走基类标准 createReport 链路（写 t_report_requestrecord → refresh/download → treatResponse 落库），
  保留 getReportsAsync 兼容已存在报表。`recordReportRequest` 按 (sellerid,reportId,reportType) 查重，幂等无重复登记。
- 注意：SP-API 对 transaction 报表有 90 天窗口限制，起始日须在近 90 天内（2026-09-11 被拒 "more than 90 days old"，改 2026-09-15 成功）。
- 需二次部署后重新触发，验证 t_report_requestrecord 出现该类型记录、明细表开始落库。
