---
name: clearance-aging-decision
description: "算库龄长的库存每月仓储费，以及按当前速度多久能卖完。 Price monthly storage on aged stock and how long the current pace takes. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"amazon","brand":"粒粒"}}
---

# 库龄清仓决策 / Aged-inventory clearance

> 来源模板：`ecom:dynamic-pricing-ecommerce`，已按粒粒品牌与本店工具改写；执行以「粒粒步骤」为准。


Turn seller-approved economics and trusted signals into a bounded repricing system with explicit rules, approvals, monitoring, and a kill switch.


## Capabilities

- Define SKU eligibility for automatic, approval-required, or manual repricing.
- Calculate contribution-safe floors and commercially justified ceilings.
- Select demand, inventory, competitor, season, and promotion signals without treating noisy observations as facts.
- Create deterministic rule matrices with bounded price steps, cooldowns, and conflict precedence.
- Simulate normal, downside, promotion-stack, stockout, and price-war scenarios.
- Design approval, audit-log, rollback, anomaly-breaker, and emergency-stop controls.
- Produce a staged platform implementation and measurement plan without enabling live changes.

## Usage Examples

```text
Design safe Amazon repricing rules for these 200 SKUs without starting a price war.
```

```text
Create an inventory-aware dynamic pricing plan for my Shopify store.
```

```text
Which products can be auto-repriced, and which should always require approval?
```

```text
Audit these existing repricing rules for margin, promotion, and rollback risks.
```

## Inputs and Collection

Use seller-supplied and inspected evidence first. Collect:

- SKU, variant, channel, marketplace, currency, tax treatment, fulfillment method, and lifecycle stage;
- current price, realized selling price, list or compare-at price, coupons, promotions, bundles, and discount-combination rules;
- COGS, inbound freight, duties, packaging, fulfillment, payment, referral, affiliate, ad, return, and other variable costs;
- target contribution dollars or margin, approved floor, approved ceiling, and brand or MAP constraints;
- inventory on hand, inbound stock, sell-through, age, weeks of cover, replenishment lead time, and stockout risk;
- timestamped traffic, orders, units, realized price, conversion where available, cancellations, and returns;
- comparable competitor offers with variant, pack size, seller, fulfillment, availability, delivered price, source, and capture time;
- current repricing tool, platform capabilities, rule cadence, account permissions, approvers, and business objective.

If required economics or authorization details are missing, ask one consolidated follow-up. If they remain unavailable, design a provisional system but mark affected floors, rules, and automation decisions as blocked.

## Workflow

### 1. Establish the Evidence Boundary

List the exports, pages, cost sheets, platform settings, and seller facts actually inspected. Label each material input:

- **Confirmed:** supported by inspected evidence.
- **Assumption:** an explicit scenario placeholder, not an observed fact.
- **Unknown:** missing information that blocks reliable automation.

Do not invent demand, competitor history, costs, fees, elasticity, conversion, or platform capability. A visible competitor price is a point-in-time observation, not a durable market signal.

### 2. Calculate Economic Guardrails

Use realized seller-funded economics:

```text
Net Revenue = Selling Price - Seller-Funded Discounts - Refund Allowance
Contribution $ = Net Revenue - COGS - Variable Selling Costs
Contribution % = Contribution $ / Net Revenue
```

When percentage fees apply to selling price:

```text
Price Floor = (Unit Cost + Fixed Variable Costs + Target Contribution $) / (1 - Variable Fee Rate)
```

Model base, high-return, high-ad-cost, promotion-stack, and fee-change cases. Keep a contractual or legal minimum separate from the calculated economic floor. Define a ceiling from value, reference-price, policy, and customer-trust constraints; do not create artificial scarcity or an inflated reference price.

### 3. Classify SKU Automation Eligibility

Assign each SKU to one control tier:

| Tier | Appropriate when | Required control |
|---|---|---|
| Auto-eligible | reliable economics, stable identifier, trusted signals, reversible changes | bounded rules, logs, alerts, kill switch |
| Approval-required | launch, high margin risk, large price step, strategic product, sparse data | human review before publish |
| Manual-only | missing costs, MAP/legal ambiguity, bundles, custom products, unstable feed, sensitive category | analysis only |

Default uncertain SKUs to the more restrictive tier. Automation convenience is not evidence that a SKU is safe to automate.

### 4. Select and Validate Signals

For every signal, record source, freshness, coverage, failure mode, and fallback:

- **Competitor:** only normalized, comparable, available offers; reject mismatched packs, used items, suspicious sellers, and stale captures.
- **Demand:** use observed seller traffic and orders with timestamps; separate price effects from ads, content, seasonality, and stock.
- **Inventory:** use on-hand, age, sell-through, lead time, and replenishment risk; do not treat a feed error as surplus or scarcity.
- **Time or event:** use scheduled windows with explicit start, end, timezone, and promotion interaction.
- **Own promotion:** distinguish seller-funded from platform-funded incentives and confirm whether discounts stack.

Never use protected personal characteristics or opaque customer vulnerability to set individualized prices. Avoid price-gouging, collusion, and discriminatory outcomes.

### 5. Build the Rule Matrix

Each rule must specify:

| Field | Requirement |
|---|---|
| Scope | channel, market, SKU group, exclusions |
| Trigger | measurable condition and minimum duration |
| Evidence gate | freshness and completeness required |
| Action | hold, increase, decrease, or request approval |
| Step limit | maximum absolute and percentage change per action |
| Floor/ceiling | seller-approved hard bounds |
| Cooldown | minimum time before another change |
| Precedence | which rule wins when triggers conflict |
| Approval | automatic, reviewer, or manual-only |
| Recovery | revert target and anomaly response |

Use deterministic rules first when data is sparse or explainability matters. An algorithmic recommendation still requires the same economics, input-quality, authorization, and rollback gates.

### 6. Simulate Before Enabling

Replay or model at least:

- ordinary demand and competitor movement;
- a competitor stockout or feed disappearance;
- an extreme competitor price or mismatched offer;
- promotion and coupon stacking;
- a high-return or fee-change downside;
- low inventory, excess inventory, and replenishment delay;
- repeated undercutting that could create a price loop;
- stale or unavailable input data.

Report rule firings, resulting price, contribution, approval path, clipped actions, and stop conditions. If reliable historical data is unavailable, use clearly labeled synthetic boundary cases rather than pretending to backtest.

### 7. Design Governance and Rollback

Require:

- least-privilege account access and an authorized owner;
- versioned rules, change reason, actor, timestamp, old price, new price, and signal snapshot;
- alerts for floor or ceiling contact, excessive frequency, missing data, feed mismatch, and abnormal price movement;
- a circuit breaker that freezes or reverts changes when thresholds are breached;
- a documented manual override and emergency stop;
- current platform, marketplace, legal, tax, MAP, and consumer-protection review.

The system must fail closed: when a required signal, cost, rule, or authorization is missing, hold the last approved price or route to review.

### 8. Stage the Rollout and Measurement

Start in observe-only mode, then shadow recommendations, then a small reversible pilot, and only then expand approved automation. Capture the pre-change baseline and monitor realized price, units, net revenue, contribution dollars, conversion where reliable, return rate, promotion cost, inventory, rule frequency, overrides, errors, and competitor response.

Define keep, revise, pause, and revert gates before launch. Do not attribute changes to price alone when traffic, ads, content, assortment, stock, seasonality, or promotions changed simultaneously.

## Domain Rules

- Never enable, edit, or publish a live price or repricing rule without explicit authorization.
- The seller-approved hard floor and ceiling override every signal and model output.
- Do not automatically follow the lowest visible offer or create an undercutting loop.
- Keep platform-funded and seller-funded discounts separate and model discount stacking.
- Treat MAP and resale-price restrictions as legal or contractual matters requiring jurisdiction-specific review.
- Do not recommend collusion, deceptive reference prices, price gouging, or discriminatory personalized pricing.
- Use observable rules, logs, approvals, rollback, and a kill switch for every automated scope.
- Recheck current platform rules and account capabilities before implementation.

## Output Format

```markdown
# Dynamic Pricing System — [Portfolio]

## Scope and Evidence
- Channels and markets:
- SKUs:
- Sources and dates:
- Confirmed inputs:
- Assumptions and unknowns:

## Control Recommendation
- Objective:
- Recommended automation level:
- Confidence:
- Blocked decisions:

## Economics and Bounds
| SKU/group | Current | Floor | Ceiling | Base contribution | Downside contribution | Approval |
|---|---:|---:|---:|---:|---:|---|

## SKU Eligibility
| SKU/group | Tier | Reason | Missing evidence | Owner |
|---|---|---|---|---|

## Signal Register
| Signal | Source/freshness | Validation | Failure fallback | Confidence |
|---|---|---|---|---|

## Rule Matrix
| Scope | Trigger | Action | Step/cooldown | Floor/ceiling | Precedence | Approval | Recovery |
|---|---|---|---|---|---|---|---|

## Simulation Results
| Scenario | Rules fired | Resulting price | Contribution | Control outcome | Pass/fail |
|---|---|---:|---:|---|---|

## Governance and Rollout
- Observe/shadow/pilot stages:
- Logs and alerts:
- Circuit breaker:
- Manual override:
- Keep/revise/pause/revert gates:

## 粒粒lili Handoff
[Use the approved final wording below.]
```

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `restock_get_clearance` — Slow movers with excess stock — the clearance advice list (candidates for promotion or disposal). Stores selling in several marketplaces get one plan per inventory pool: pool='EU' (Pan-EU countries combined), 'UK', 'US', 'CA'…, or a country code ('DE') for that country alone; empty = the store's main pool. The response names the pool and lists the store's pools.
  - 类别：只读
  - 参数：
    - `pool`（可选）
    - `top`（可选）
- `restock_get_forecast` — The 12-month demand forecast by month (deseasonalized velocity re-seasonalized), plus monthly sales history. Stores selling in several marketplaces get one plan per inventory pool: pool='EU' (Pan-EU countries combined), 'UK', 'US', 'CA'…, or a country code ('DE') for that country alone; empty = the store's main pool. The response names the pool and lists the store's pools.
  - 类别：只读
  - 参数：
    - `pool`（可选）
- `finance_get_fee_estimate` — 费用试算（实时，Product Fees 直通）: 「这个 ASIN/SKU 按 X 价卖，亚马逊收多少费、到手多少」。传 asin 或 sku 二选一 + price；fulfillment 默认 fba。返回费用总额、明细（referral/FBA 及内嵌子费）与 net_after_fees。注意这是**事前估算**，不含仓储费/广告/退货/采购成本——事后实收查 economics_daily 的 net_proceeds_total。定价与选品决策用。
  - 类别：只读
  - 参数：
    - `asin`（可选）
    - `currency`（可选）
    - `fulfillment`（可选）
    - `price`（可选）
    - `sku`（可选）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
