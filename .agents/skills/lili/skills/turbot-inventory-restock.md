---
name: turbot-inventory-restock
description: "列出两周内可能断货的 SKU、建议数量和最晚下单日期。 List SKUs that may stock out in two weeks, with quantity and a last order date. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"amazon","brand":"粒粒"}}
---

# 库存补货 / Inventory restock

FBA inventory planning — restock timing, safety stock, IPI score optimization, stranded inventory recovery

**Supported platforms:** Amazon (US, UK, DE, CA, JP, AU, and all marketplaces).

Built by 粒粒lili — your AI assistant for smarter e-commerce decisions.

## Install

```bash
通过粒粒 MCP：`meta_load_skill` 加载本技能；工具经 MCP server `lili` 调用。
```

## Usage

```
Help me with amazon inventory management for my e-commerce business.
```

## Capabilities

- FBA inventory planning
- restock timing
- safety stock
- IPI score optimization
- stranded inventory recovery

## How This Skill Works

**Step 1:** Collect information from the user's message — product, platform, current situation, and goals.

**Step 2:** Ask one follow-up with all remaining questions using multiple-choice format. Allow shorthand answers (e.g., "1b 2c 3a").

**Step 3:** Research and analyze using the frameworks and methodology below.

**Step 4:** Deliver structured, actionable output with specific recommendations, not vague advice.

## Output Format

- Start with a summary of findings
- Include specific data points and benchmarks where available
- Provide prioritized action items
- Mark estimates with ⚠️ when based on incomplete data
- End with concrete next steps

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `restock_get_stockout_alerts` — SKUs at risk of stocking out soon — the stockout alert list from the restock engine. Stores selling in several marketplaces get one plan per inventory pool: pool='EU' (Pan-EU countries combined), 'UK', 'US', 'CA'…, or a country code ('DE') for that country alone; empty = the store's main pool. The response names the pool and lists the store's pools.
  - 类别：只读
  - 参数：
    - `pool`（可选）
    - `top`（可选）
- `restock_get_plan` — The FBA restock plan: per-SKU quantities to reorder now (velocity, seasonality and lead time applied), with plan KPIs. Stores selling in several marketplaces get one plan per inventory pool: pool='EU' (Pan-EU countries combined), 'UK', 'US', 'CA'…, or a country code ('DE') for that country alone; empty = the store's main pool. The response names the pool and lists the store's pools.
  - 类别：只读
  - 参数：
    - `pool`（可选）
    - `top`（可选）
- `restock_get_forecast` — The 12-month demand forecast by month (deseasonalized velocity re-seasonalized), plus monthly sales history. Stores selling in several marketplaces get one plan per inventory pool: pool='EU' (Pan-EU countries combined), 'UK', 'US', 'CA'…, or a country code ('DE') for that country alone; empty = the store's main pool. The response names the pool and lists the store's pools.
  - 类别：只读
  - 参数：
    - `pool`（可选）

## 经营上下文增强：标签 + 淡旺季 + 广告 → 广告调整 DRAFT

补货判断不能只看库存数字。本 skill 在做补货建议时，**必须**先用下面的 ERP 只读工具拉取每个 SKU 的经营上下文，作为补货量与广告节奏的参考输入；数据缺失一律按 NEEDS_DATA 处理，禁止补零或猜测。

- `erp__strategy_tags` — 经营标签（A生命周期/B库存健康/C经营策略/D季节/E经营目标/F，含来源与 locked）。用 sku 精查。人工锁定(locked=true)的标签优先级最高，系统不得覆盖。
- `erp__strategy_weights` / `erp__strategy_weight` — 淡旺季季节权重（10-100）。判断当前是否处于备货窗口/旺季爬坡，权重变更只作参考，绝不自动放大采购量或广告预算。
- `erp__strategy_forecasts` — 需求预测（7/30/60/90 多窗口 + 三级置信度）。低置信度/NEEDS_DATA 的新品或断货品不做放大。
- `erp__strategy_health` — 库存健康五档（马上断货/不足/合适/冗余/严重积压）。断货风险优先于一切扩量。
- 广告数据：`erp__ads_campaign_summary` / `erp__ads_keyword_list` / `erp__ads_product_report`（曝光/CTR/CVR/ACOS/花费/订单）。用 profileid + 日期区间查询。

### 工具与口径更新（2026-12-19，增量在原有 skill 上补充）

- **站点过滤已生效，必须显式传**：`restock_get_plan` / `restock_query_plan` / `restock_get_forecast` / `restock_get_stockout_alerts` / `restock_get_clearance` / `restock_get_hygiene` 的 `pool` 参数已生效，传 `pool='US'`（或 CA/MX/BR/UK/DE/EU、marketplaceid）即只取该站点，单站点返回上限 500 行；不传时可能混入多站点，禁止把跨站点结果当作单站点结论。
- **策略工具支持站点**：`erp__strategy_health`、`erp__strategy_forecasts`、`erp__strategy_tags` 均支持 `marketplaceid`（US=ATVPDKIKX0DER、CA=A2EUQ1WTGCTBG2、MX=A1AM78C64UM0Y8、BR=A2Q3Y263D00KWC）。查询时传 `marketplaceid`，避免跨 4 站点混合截断。
- **排序口径**：`strategy_health` 按风险优先（马上断货→不足→合适→冗余→NEEDS_DATA 最后）；`strategy_forecasts` 按 HIGH→MEDIUM→LOW→NEEDS_DATA；`strategy_tags` 具体标签优先、NEEDS_DATA 最后。
- **销量为 0 就写 0**：销量字段真实值为 0（无销量）时直接显示/记录 0，不写成 NEEDS_DATA；只有字段为 null/缺失时才标 NEEDS_DATA。销量 0 的 SKU 健康档位/覆盖天/建议量按报表口径显示「销量0」「—」，不要补零猜测。
- **补货公式摘要（P0 引擎）**：加权日均 = 30日销×0.2/30 + 15日销×0.3/15 + 7日销×0.5/7；淡旺季权重比 R = 到货月权重 ÷ 当前月权重（夹逼 1~10，<1 按 1、>10 按 10）；**影响因子 season_intensity（0~1）仅对放大打折**：R>1 时 生效倍数 = clamp(R × 影响因子, 1, 10)，R≤1 时生效倍数 = 1（例：当前月权重10、到货月权重50 → R=5，影响因子0.8 → 生效倍数4；近30天销量150 → 预估月销量=150×4=600，不打折时为750）；历史系数 histCoef = 去年同窗口（3 个月、权重 0.20）；目标库存 = ceil(加权日均 × 生效倍数 × histCoef × (补货周期 33 天 + 目标覆盖 30 + 安全 10))；建议量 = max(0, 目标库存 − 库存位置)。命中 C_CLEAR / F_CLEARANCE 标签强制建议量 = 0；7/15/30 日销量合计为 0 不出建议量（保留空值）。
- **淡旺季说明**：`season_enabled=1` 且影响因子>0 时按上式计算；US 当前 12 月到货月 1 月，权重表 w1≤w12 全部成立（按 R<1 按 1 计；R=1 时影响因子不参与，不缩小补货量），故生效倍数=1 表示“规则生效但不放大”，不得解释为“未启用”；影响因子当前配置 0.80，只在 R>1 放大时按 8 折生效。

### 经营规则（写死，不可自行推翻）

1. **库存红线优先**：库存健康=马上断货/不足，或标签 B=断货风险时，禁止任何广告扩量；只降低效广告、保留高利润广告，绝不盲目全停。
2. **生命周期策略区分**：成熟期可稳量提效；新品期控预算测词、不追 ROAS；清库存(冗余/严重积压)只做去化，不扩量。
3. **淡旺季只作参考**：旺季权重仅用于解释"为什么建议提前备货/放缓广告"，不直接按比例放大出价或预算；低基数、新品、断货数据不放大权重。
4. **利润底线**：广告调整不得突破最低利润率；缺成本数据(NEEDS_DATA)时不出具提价/扩量建议。
5. **广告不重复计**：广告增量销量只算一次，补货预测不得叠加广告报表销量与总销量两份。

### 产出广告调整 DRAFT（只预览，不写库）

当上面的上下文支持调整广告时，用 `ads_prepare_changes` **生成草稿计划**（set_bid / set_budget / set_placement / set_keyword_state 等），把每条改动连同依据标签、季节权重、ACOS、库存档位一起列给运营确认：

- 每条 DRAFT 必须带：SKU/ASIN、当前值 → 建议值、变更理由（引用具体标签/权重/ACOS/库存档）、数据置信度。
- 三态区分：`可执行草稿`（依据充分、数据完整）/ `需人工审核`（数据部分缺失或冲突）/ `禁止操作`（断货/低利润/NEEDS_DATA）。
- **绝不**直接调用写端点：`ads_prepare_changes` 只返回一次性预览计划，必须运营明确确认后才走后续执行；未经人工授权不写亚马逊。
- 每条决策带可追溯快照（数据来源 + 规则版本 + 计算时间），可复盘。

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
