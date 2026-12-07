---
name: turbot-coupon-strategy
description: "算开券加速清货或拉排名划不划算，折扣设多少还能保本。 See whether a coupon pays for itself and where the break-even discount sits. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"amazon","brand":"粒粒"}}
---

# 优惠券策略 / Coupon strategy

Coupon and promotion planning — coupon types, stacking rules, deal timing, redemption optimization

**Supported platforms:** Amazon (US, UK, DE, CA, JP, AU, and all marketplaces).

Built by 粒粒lili — your AI assistant for smarter e-commerce decisions.

## Install

```bash
通过粒粒 MCP：`meta_load_skill` 加载本技能；工具经 MCP server `lili` 调用。
```

## Usage

```
Help me with amazon coupon strategy for my e-commerce business.
```

## Capabilities

- Coupon and promotion planning
- coupon types
- stacking rules
- deal timing
- redemption optimization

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

- `promotions_search` — List this store's promotions LIVE from Amazon — coupons, lightning/best deals, price discounts, basket-building offers — with status, dates, budget, discount, fee preview and Amazon's own issues (e.g. overlapping promotions). Filter by statuses (RUNNING,UPCOMING,EXPIRED,FAILED,…), promotion_types (COUPON,DEAL,PRICE_DISCOUNT,BASKET_BUILDING), up to 10 asins or skus, ISO-8601 date windows, updated_after. revision LATEST shows pending edits, PUBLISHED (default) shows what buyers see. Page with cursor (feed back next_cursor). Free live SP-API read. Drill into one with promotions_get.
  - 类别：只读
  - 参数：
    - `asins`（可选）
    - `cursor`（可选）
    - `ends_after`（可选）
    - `ends_before`（可选）
    - `include_issues`（可选）
    - `limit`（可选）
    - `marketplace_id`（可选）
    - `promotion_types`（可选）
    - `revision`（可选）
    - `skus`（可选）
    - `starts_after`（可选）
    - `starts_before`（可选）
    - `statuses`（可选）
    - `updated_after`（可选）
- `finance_get_fee_estimate` — 费用试算（实时，Product Fees 直通）: 「这个 ASIN/SKU 按 X 价卖，亚马逊收多少费、到手多少」。传 asin 或 sku 二选一 + price；fulfillment 默认 fba。返回费用总额、明细（referral/FBA 及内嵌子费）与 net_after_fees。注意这是**事前估算**，不含仓储费/广告/退货/采购成本——事后实收查 economics_daily 的 net_proceeds_total。定价与选品决策用。
  - 类别：只读
  - 参数：
    - `asin`（可选）
    - `currency`（可选）
    - `fulfillment`（可选）
    - `price`（可选）
    - `sku`（可选）
- `promotions_get_items` — List the ASINs/SKUs enrolled in one promotion LIVE, with each item's benefit (fixed or discounted price), per-customer uses, budget and item-level issues (why an ASIN was rejected). Pass promotion_id; selection_id and revision_id are looked up automatically unless you pass both (do so when paging with cursor). Only works for promotions that enrol explicit items (selection type ITEMS) — CATALOG-rule promotions have no item list on Amazon's side. Free live SP-API read.
  - 类别：只读
  - 参数：
    - `cursor`（可选）
    - `include_issues`（可选）
    - `limit`（可选）
    - `promotion_id`（必填）
    - `revision_id`（可选）
    - `selection_id`（可选）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
