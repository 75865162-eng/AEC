# AEC 首页待完善漏报 NEEDS_DATA —— 全盘审计与补盲交付

> 时间：2026-12-16　｜　仓库：`75865162-eng/AEC` @ `main`　｜　性质：诊断 + 增量补盲（只读检测规则，不改业务数据）
> 触发：用户反馈"商品经营标签页大量 NEEDS_DATA，但首页待完善不报错，要求全盘审计未扫描到的缺口，尤其是影响补货数量与广告数据的必填项，全部纳入首页待完善"。

---

## 一、核心结论：为什么首页没报错

首页路由 `/home` 已被替换为**全站数据质量与状态监测中心（DHC）**：`src/router/index.js` → `views/amazon/dq/index.vue`（原销售看板保留在 `/home-sales`）。

DHC 的"健康总览 / 问题工作台 / 修复任务 / 待补录"数据**唯一来源**是表 `db_amazon.t_dq_issue`。而 `t_dq_issue` **只由 `t_dq_rule` 中 `enabled=1` 的规则经 `DqDetectEngine` 扫描生成**（`DqServiceImpl.runScan` 明确 `WHERE enabled=1`）。

此前生产仅有 **4 条启用规则**（`migrations/016-dq-enable-rules-fix-product-key.sql`）：

| 规则码 | 覆盖 |
|---|---|
| `PRODUCT_KEY_MISSING` | 商品 sku/asin/marketplaceid 缺失 |
| `PROFIT_COST_MISSING` | 采购成本缺失 |
| `SEASON_WEIGHT_RANGE` | 季节权重越界(10–100) |
| `AD_REPORT_STALE` | 广告报表过期(>3天) |

用户截图（库存健康标签 / 经营策略标签 / 季节标签均为 `NEEDS_DATA`）来自**商品经营策略页** `views/amazon/profit/product_strategy/index.vue`，其 A/B/C/D/F 五维标签由 `P1StrategyServiceImpl.recalculate()` 计算后写入 `product_strategy_tags` / `product_inventory_health` / `product_demand_forecasts` / `product_strategy_profile`。**这些是"引擎算出的结果"，没有任何 DQ 规则去扫描它们** → 首页待完善自然看不到。

三个结构性漏洞：
1. **标签结果无人扫**：`product_strategy_tags.tag_code='NEEDS_DATA'` 不在任何 check_sql 中。
2. **规则粒度错位**：原规则只查主键/越界，漏掉销量基准、季节权重整行缺失、预测无基准、库存/在途、主档目标等关键缺口。
3. **缺失 ≠ 越界**：`SEASON_WEIGHT_RANGE` 用 `w<10 OR w>100`，NULL（该月 NEEDS_DATA）命不中。

> 另：文档 `aec库长期记忆-完整版2026-12-02` 中"Java 11/Spring Boot 2.x"已过时，仓库真实栈为 Java 17 / Spring Boot 3.3.9；按文档自身"以实际代码为准"原则，本次以真实代码为准。

---

## 二、补盲方案：新增 8 条只读检测规则

新增迁移：`deploy/aec-p0/migrations/020-dq-cover-needsdata-gaps.sql`（+ 回滚 `rollback-020-dq-cover-needsdata-gaps.sql`）。全部 `INSERT ... WHERE NOT EXISTS` 幂等、`enabled=1`，`check_sql` 严格只读 SELECT，以 `object_id / marketplace / current_value / asin` 为引擎识别别名。

| 规则码 | 检测对象（真实表/字段） | 级别 | 影响的业务 |
|---|---|---|---|
| `TAG_NEEDS_DATA` | `product_strategy_tags.tag_code='NEEDS_DATA'`（A/B/C/D/F 五维） | P1 | 补货分档、P2 广告决策标签 |
| `SEASON_WEIGHT_MISSING` | `product_seasonality_weights.w1..w12 IS NULL` | P1 | 补货季节因子（原规则漏 NULL） |
| `REPLENISH_SALES_MISSING` | `t_replenish_result.sales_month IS NULL OR =0` | P0 | 补货量/预测无法计算（整行 NEEDS_DATA） |
| `FORECAST_NO_BASE` | `product_demand_forecasts.forecast_30 IS NULL OR data_enough=0` | P1 | 需求预测 NEEDS_DATA |
| `INVENTORY_HEALTH_NEEDS_DATA` | `product_inventory_health.health_status='NEEDS_DATA' OR data_enough=0` | P1 | 库存健康分档、补货优先级 |
| `STRATEGY_GOAL_MISSING` | 补货 SKU 在 `product_strategy_profile.goal` 缺失 | P2 | F 维经营目标、清仓/广告方向 |
| `PRODUCT_OPEN_DATE_MISSING` | `t_product_info.openDate IS NULL` | P2 | A 维生命周期标签（新品/衰退期策略） |
| `AD_REPORT_DATA_MISSING` | `t_amz_advert_report.totalsales IS NULL AND spend IS NULL` | P1 | 广告决策 BLOCKED / NEEDS_DATA |

设计纪律：
- 不影响原 4 条规则；不修改任何业务表；不写派生表。
- 缺失保留 NULL，不补 0（遵循 G-NO-FAKE）。
- 影响范围按对象（SKU/站点）隔离，不扩大到全站。
- 新增问题进入首页后，若规则未配首页补录白名单，前端显示"跳转既有入口"——这些缺口本就应在补货/季节导入/广告报表面修复，符合既有设计。

---

## 三、验证结果（本地 MySQL 8 实测）

| 验证项 | 结果 |
|---|---|
| migration 语法执行 | ✅ 通过 |
| 8 条规则写入、enabled=1、check_sql 以 SELECT 开头 | ✅ 8/8 |
| 8 条 check_sql 在最小真实表结构上 PREPARE/EXECUTE | ✅ 8/8 可执行，列名无误 |
| `DqDetectEngine.isReadOnlySelect` 只读校验 | ✅ 8/8 通过（无写关键字） |
| 幂等（重复执行不增生） | ✅ 重复执行仍 8 条 |
| rollback 干净删除 | ✅ 删除后归零 |

（验证用临时 MySQL 容器已清理，未对任何生产/既有环境做改动。）

---

## 四、生效方式与剩余风险

**生效方式**：本交付是数据库规则迁移。要让生产首页真正看到这些待完善项，需要：
1. 合并远端 → commit → push（按铁律先合并再推，禁强推）；
2. 本地 `build-release.sh` 预构建（`build_mode=cloud-prebuilt`）→ 传包 → 服务器 `deploy-release.sh --apply`（服务器零编译）；
3. 部署后**手动执行** `020-dq-cover-needsdata-gaps.sql`（与 016 一样属受控 migration，不自动回放）；
4. 触发一次扫描（定时 Quartz `scan-scheduled` 或手动 `/api/v1/dq/scan`）；
5. 首页验收：健康总览 P0/P1 计数、问题工作台出现新规则问题、逐条可追溯证据。

**本次未做**：没有 commit/push、没有连接生产服务器、没有执行部署。因为本轮诉求是"纳入首页待完善"的代码/规则层面实现，部署涉及凭据与生产变更，需你明确授权后按铁律单独执行。

**剩余风险 / 注意**：
- 新规则首次全量扫描会产生较多 OPEN 问题（尤其 `REPLENISH_SALES_MISSING` 为 P0），建议低峰执行扫描，避免一次性刷屏；可先按规则灰度（`enabled` 单独控制）。
- `REPLENISH_SALES_MISSING` 命中"销量为0"可能是真实无销量新品，需人工甄别；规则定位为"待核实"而非"错"，与引擎 NEEDS_DATA 口径一致。
- `AD_REPORT_DATA_MISSING` 用 `totalsales+spend` 双 NULL 判定，可能漏"单字段缺失"；如需更严可拆规则，当前按最小必要口径。
- 标签引擎重算后 NEEDS_DATA 会变化，`TAG_NEEDS_DATA` 等问题在下一次扫描才会更新状态，属正常延迟。

---

## 五、变更清单

| 文件 | 变更 |
|---|---|
| `deploy/aec-p0/migrations/020-dq-cover-needsdata-gaps.sql` | 新增：8 条补盲检测规则（幂等、enabled=1） |
| `deploy/aec-p0/migrations/rollback-020-dq-cover-needsdata-gaps.sql` | 新增：回滚（仅删 8 条规则定义） |
| `outputs/AEC-NEEDS_DATA-首页待完善漏报全盘审计与补盲-20261216.md` | 新增：本报告 |
