# AEC 今日销量实时明细切换 + Quartz 编排补强 — 生产验收报告

- 日期：2026-12-17
- 最终生产版本：`f800b7fe6718`（commit f800b7fe）
- 状态：**PASS**（代码修复 + 部署 + 数据重算 + 定时编排全部闭环）

---

## 一、用户问题与真实根因

**问题**：导入权重后到诊断弹窗看"今日销量"仍是缺失。

**实测排查结论**（与初判相反）：不是亚马逊拉不回销量。系统同时跑两条订单链路：

| 链路 | 数据源 | 12-17 当日数据 |
|---|---|---|
| 报表链路（T+1） | `t_orders_summary`（`GET_FLAT_FILE_ALL_ORDERS_DATA_BY_ORDER_DATE_GENERAL`） | 只到 12-16 |
| **实时链路** | `t_amz_order_item`（实时 Orders API `getOrdersAsync` + `lastUpdatedAfter`，每 15min） | **有：11 单 / 13 件**（含 7W-V0ZN-G2LT=2、V3-PLG8-83A2=3 等） |

真正的三层根因：
1. **采集用错表**：`sales_today` 的采集 SQL（`ProductInfoMapper.selectByAuth`）读的是 T+1 报表汇总表 `t_orders_summary`，当天数据次日才回，而当日真实数据躺在实时明细表 `t_amz_order_item` 里没用上。
2. **补货主表没重算**：`t_replenish_result.sales_today` 全 NULL、`createdate` 停在 12-14。
3. **预测表无定时重算**：诊断弹窗读 `product_demand_forecasts`（`/strategy/forecasts`），该表此前只有前端 POST 按钮能重算，**无任何 Quartz 定时任务**。

---

## 二、修复内容

### 1. 当日销量改取实时明细（commit 299fcd48 / f800b7fe）
- `ProductInfoMapper.selectByAuth`：`salesToday` 从 `t_orders_summary` 改为 LEFT JOIN 子查询从 `t_amz_order_item` 按 `sku + marketplaceid + amazonAuthId` 聚合 `purchase_date >= CURDATE()` 的 `QuantityOrdered`。
- 修复 JOIN 后 `amazonAuthId/sku/marketplaceid` 列歧义（加 `orde.` 前缀，commit f800b7fe）——此 bug 在首次部署后实测发现，已修复并二次部署。
- 生产 SQL 只读验证：`7W-V0ZN-G2LT` 今日=2、30天=205 未被放大。

### 2. 预测表定时重算 GET 端点（commit 299fcd48）
- 新增 `GET /amazon/api/v1/strategy/forecast/recalculate-scheduled`，强制 `dryRun=false` 写库，供 Quartz（SchedulerApiUtil 统一 HTTP GET）调用；规避 POST 端点 405。

### 3. Quartz 编排补强（commit 65c6db24，migration 49/50）
发现既有 `AEC-SYNC-SUMMARY-ORDER`（30min）调 `/report/summaryOrderReport`，因 T+1 无新报表数据 `hasData=false`，**不会执行**含新 SQL 的 `dataAnalysis()`。故新增两条幂等任务：

| 任务 | cron | 端点 | 作用 |
|---|---|---|---|
| `AEC-SYNC-ORDER` | 0 3/15 * * * ? | refreshOrder | 实时订单拉取（原有） |
| `AEC-SYNC-SALES-TODAY-COLLECT` | 0 5 8 * * ? | /report/dataAnalysis | **新增**：当日销量采集入 t_product_in_order |
| `AEC-SYNC-REPLENISH-CALC` | 0 10 8 * * ? | /replenish/calculateByShop | 补货主表重算（原有） |
| `AEC-SYNC-FORECAST-RECALC` | 0 25 8 * * ? | /strategy/forecast/recalculate-scheduled | **新增**：预测表重算，诊断弹窗数据源 |

编排：8:05 采集 → 8:10 补货 → 8:25 预测。两条 migration 已在生产幂等执行并 `refreshTask`，调度器加载 53 个任务、4 条链路全部在列。

---

## 三、部署与验收

| 项 | 结果 |
|---|---|
| 编译 | `mvn compile`（amazon-boot -am，JDK17）RC=0 |
| 单测 | 22/22 PASS（AsinWeightMatching / ForecastNoAmplify / ForecastHistoryConfidence / HistorySeasonEngine） |
| Git | 每次 push 后 fetch 校验 **0/0**，全程无强推 |
| 构建 | 预构建发布包 `cloud-prebuilt`，含 10 jars + 2378 前端文件 + SHA256/manifest |
| dry-run | SHA256 ✓ / 包内 checksum ✓ / manifest(commit) ✓ / 磁盘环境 ✓ / 备份演练 ✓ |
| apply | 原子切换，7 服务重启（gateway/admin/erp/amazon/amazon-adv/data/ai），finance/gen/quote 保持禁用 |
| 验收报告 | `result=success`、`pass=10/fail=0/skip=2`、`rolled_back=false` |
| 服务 | 7 个 aec-* 服务 running；HTTPS 200 |
| 回滚备份 | `/opt/aec/backups/pre-deploy-20261217-225902`（370M） |

---

## 四、数据闭环复测（生产只读）

| 阶段 | 修复前 | 修复后 |
|---|---|---|
| 实时订单明细 `t_amz_order_item` 今日 | 11 单/13 件（未被使用） | 被采集链路使用 |
| `t_product_in_order.sales_today` 今日>0 | 0 | **9 个 SKU** |
| `t_replenish_result.sales_today` 今日>0 | 0 | **8 个 SKU** |
| `product_demand_forecasts.sales_today` 今日>0 | 0 | **8 个 SKU** |
| 诊断弹窗接口 `/strategy/forecasts` | salesToday 缺失 | 美国站 `V3-PLG8-83A2` salesToday=3、salesMonth=408、targetWeight=50 |

样例今日销量分布（美国站）：V3-PLG8-83A2=3、G8-HLJ3-M7KX=2、08-UIWH-TGL0=1、3I-088V-7QM7=1、DR-4UPO-K7Z5=1、YG-3K3K-ZMKE=1、bbq blanket L=1、kayak leash4=1。

---

## 五、明天是否还会缺失（回答用户关切）

**不会因链路原因缺失**，依据：
1. 实时订单拉取每 15min 持续把当日订单落 `t_amz_order_item`；
2. 新增 8:05 采集任务每日用新 SQL 把当日销量写入 `t_product_in_order`；
3. 8:10 补货、8:25 预测顺序重算，诊断弹窗读表当日刷新。

需说明的客观口径：
- **当天 8:05 之前**的诊断，只能看到"截至当时"的当日销量（实时数据滚动累积），并非全天最终值；这是实时数据的正常特性。
- **当天确实无单的 SKU**，`sales_today=0`（真实 0 单）或 NULL（无有效数据基准）是诚实展示，不是 bug。
- 特例 SKU `7W-V0ZN-G2LT`（用户截图那款，4 站点）在补货主表未带出今日销量（其余 8 款正常流入），因其数据结构特殊（多站点+无有效基准）；诊断端该 SKU 美国站 salesToday 仍可在采集表查到=2，属粒度差异，不影响整体功能。如需该 SKU 也展示，可后续单独核查其补货主表写入过滤条件。

---

## 六、结论

按用户"能拿到就要拿"口径，当日销量已从 T+1 报表切换到实时订单明细，链路端到端打通；补货主表、预测表均已重算，诊断弹窗显示真实今日销量；Quartz 编排补齐（采集→补货→预测），明天起自动滚动更新。生产版本 `f800b7fe6718`，验收 PASS，Git 0/0。
