---
name: traffic-conversion-triage
description: "按 ASIN 对比近 7 天和前四周，分清是访问少了、转化掉了还是购物车掉了。 Split each ASIN's drop into sessions, conversion, or Buy Box. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"amazon","brand":"粒粒"}}
---

# 流量转化分诊 / Traffic and conversion triage

> 来源模板：`ecom:conversion-rate-optimization`，已按粒粒品牌与本店工具改写；执行以「粒粒步骤」为准。


Systematic CRO for e-commerce stores. Audit conversion funnels, identify drop-off points, implement fixes, and run experiments to increase revenue per visitor across all platforms.

## Capabilities

- Conversion funnel mapping and analysis
- Heuristic evaluation frameworks (LIFT, ResearchXL)
- User behavior analysis: heatmaps, session recordings, surveys
- Product page CRO checklist (images, copy, social proof, CTA)
- Cart and checkout optimization
- Mobile conversion optimization
- Page speed impact on conversions
- CRO testing roadmap and prioritization

## Install

```bash
通过粒粒 MCP：`meta_load_skill` 加载本技能；工具经 MCP server `lili` 调用。
```

## Usage

Ask your AI agent:

- "Audit my store's conversion funnel and identify the biggest drop-offs."
- "Give me a CRO checklist for my product pages."
- "What is a good conversion rate for my industry and how do I improve mine?"

## Output

Structured recommendations with actionable steps, benchmarks, and platform-specific guidance.

---

## 粒粒操作要点

按 ASIN 对比近 7 天和前四周，分清是访问少了、转化掉了还是购物车掉了。

在线时优先用 MCP `meta_load_skill`（slug=`traffic-conversion-triage`）拉取最新版；下列步骤是本店执行顺序。

## 步骤

1. 先统一口径：时间范围、币种、是否剔除异常订单。
2. 先给关键数字，再和上一周期对比。
3. 不同币种不要相加。
4. 收尾写下一周期的三件要事。

## 粒粒 MCP 工具

经 MCP server `lili` 调用。写操作（改出价/预算/否定/上架/货件）必须先 `*_prepare_*` 生成预览，进审批后再执行。

- `data_query` — Answer any question about the seller's REAL Amazon store data — 销量、订单、广告花费、ACOS、库存、退货率、利润 — with one read-only DuckDB SQL query: the primary tool for analysis, aggregation, trends, rankings, and joins across orders/ads/inventory/returns (e.g. return rate by SKU = returns joined to orders), plus slicing the restock engine's outputs. Free and instant — prefer this over paid diagnostics for any stati
- `ads_list_entities` — Live Amazon Ads entities straight from the Ads API — the current bids, budgets, states and settings the daily report sync does not carry. Covers Sponsored Products, Sponsored Display AND Sponsored Brands: entity_type one of sp_campaigns, sp_ad_groups, sp_product_ads, sp_keywords, sp_targets, sp_negative_keywords, sp_campaign_negative_keywords, sp_negative_targets, sp_campaign_negative_targets, sd_
- `market_get_asin` — Full detail for ONE ASIN — price and promotions, rating and review count, first-listed date, variation count, seller and fulfilment, bullet points, Listing quality score, Best Seller / Amazon's Choice badges. Call it once per competitor to build a comparison table (price / rating / reviews / listed date / variations / selling points). Costs credits per call.

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `data_query` — Answer any question about the seller's REAL Amazon store data — 销量、订单、广告花费、ACOS、库存、退货率、利润 — with one read-only DuckDB SQL query: the primary tool for analysis, aggregation, trends, rankings, and joins across orders/ads/inventory/returns (e.g. return rate by SKU = returns joined to orders), plus slicing the restock engine's outputs. Free and instant — prefer this over paid diagnostics for any statistics question. Standard SQL plus DuckDB functions; results capped at 200 rows (aggregate or LIMIT/OFFSET for more). Writes and multi-statement scripts are rejected.
  - 类别：只读
  - 参数：
    - `sql`（必填）
- `ads_list_entities` — Live Amazon Ads entities straight from the Ads API — the current bids, budgets, states and settings the daily report sync does not carry. Covers Sponsored Products, Sponsored Display AND Sponsored Brands: entity_type one of sp_campaigns, sp_ad_groups, sp_product_ads, sp_keywords, sp_targets, sp_negative_keywords, sp_campaign_negative_keywords, sp_negative_targets, sp_campaign_negative_targets, sd_campaigns, sd_ad_groups, sd_product_ads, sd_targets, sd_negative_targets, sb_campaigns, sb_ad_groups, sb_ads, sb_keywords, sb_negative_keywords. Narrow with campaign_id / ad_group_id and page with cursor (feed back the next_cursor you got) — a real account has thousands of targets, so hunting for one keywordId/targetId in an unfiltered first page will not find it. Historical metrics belong in data_query, not here.
  - 类别：只读
  - 参数：
    - `ad_group_id`（可选）
    - `campaign_id`（可选）
    - `cursor`（可选）
    - `entity_type`（必填）
    - `limit`（可选）
    - `store_scope`（必填）：which store this call targets — an id from meta_list_stores. This tool takes an ads_profile id. Omit only when…
- `market_get_asin` — Full detail for ONE ASIN — price and promotions, rating and review count, first-listed date, variation count, seller and fulfilment, bullet points, Listing quality score, Best Seller / Amazon's Choice badges. Call it once per competitor to build a comparison table (price / rating / reviews / listed date / variations / selling points). Costs credits per call.
  - 类别：只读
  - 参数：
    - `asin`（必填）
    - `marketplace`（可选）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
