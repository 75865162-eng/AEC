---
name: low-conversion-diagnosis
description: "找出点击多但不出单的词，分清是流量不对还是详情页的问题。 Find high-click, no-order terms and separate bad traffic from the detail page. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"amazon","brand":"粒粒"}}
---

# 低转化诊断 / Low conversion diagnosis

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

找出点击多但不出单的词，分清是流量不对还是详情页的问题。

在线时优先用 MCP `meta_load_skill`（slug=`low-conversion-diagnosis`）拉取最新版；下列步骤是本店执行顺序。

## 步骤

1. 先确认广告同步是新鲜的，再读近 7 天和近 30 天。
2. 只挑变化最大的两三个活动或搜索词，写清原因。
3. 改出价、否定或预算时生成预览，放进审批。
4. 用三句话结论和按优先级排的动作收尾。

## 粒粒 MCP 工具

经 MCP server `lili` 调用。写操作（改出价/预算/否定/上架/货件）必须先 `*_prepare_*` 生成预览，进审批后再执行。

- `ads_list_entities` — Live Amazon Ads entities straight from the Ads API — the current bids, budgets, states and settings the daily report sync does not carry. Covers Sponsored Products, Sponsored Display AND Sponsored Brands: entity_type one of sp_campaigns, sp_ad_groups, sp_product_ads, sp_keywords, sp_targets, sp_negative_keywords, sp_campaign_negative_keywords, sp_negative_targets, sp_campaign_negative_targets, sd_
- `listing_get_live` — Read one listing LIVE from Amazon (not the daily snapshot): current summaries, attributes, Amazon's own issues list (the authoritative answer to why a listing is suppressed), offers and fulfillment availability. included_data is a comma list from: summaries, attributes, issues, offers, fulfillmentAvailability, relationships.
- `market_get_reviews` — Customer reviews for an ASIN — title, body, star rating, date. The voice-of-customer input: run it on COMPETITOR asins and mine the low-star reviews for the pain points your bullets should answer and your images should disprove. stars filters to specific ratings (e.g. '1,2' for the complaints). Costs credits per call.

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `ads_list_entities` — Live Amazon Ads entities straight from the Ads API — the current bids, budgets, states and settings the daily report sync does not carry. Covers Sponsored Products, Sponsored Display AND Sponsored Brands: entity_type one of sp_campaigns, sp_ad_groups, sp_product_ads, sp_keywords, sp_targets, sp_negative_keywords, sp_campaign_negative_keywords, sp_negative_targets, sp_campaign_negative_targets, sd_campaigns, sd_ad_groups, sd_product_ads, sd_targets, sd_negative_targets, sb_campaigns, sb_ad_groups, sb_ads, sb_keywords, sb_negative_keywords. Narrow with campaign_id / ad_group_id and page with cursor (feed back the next_cursor you got) — a real account has thousands of targets, so hunting for one keywordId/targetId in an unfiltered first page will not find it. Historical metrics belong in data_query, not here.
  - 类别：只读
  - 参数：
    - `ad_group_id`（可选）
    - `campaign_id`（可选）
    - `cursor`（可选）
    - `entity_type`（必填）
    - `limit`（可选）
    - `store_scope`（必填）：which store this call targets — an id from meta_list_stores. This tool takes an ads_profile id. Omit only when…
- `listing_get_live` — Read one listing LIVE from Amazon (not the daily snapshot): current summaries, attributes, Amazon's own issues list (the authoritative answer to why a listing is suppressed), offers and fulfillment availability. included_data is a comma list from: summaries, attributes, issues, offers, fulfillmentAvailability, relationships.
  - 类别：只读
  - 参数：
    - `included_data`（可选）
    - `marketplace_id`（可选）
    - `sku`（必填）
- `market_get_reviews` — Customer reviews for an ASIN — title, body, star rating, date. The voice-of-customer input: run it on COMPETITOR asins and mine the low-star reviews for the pain points your bullets should answer and your images should disprove. stars filters to specific ratings (e.g. '1,2' for the complaints). Costs credits per call.
  - 类别：只读
  - 参数：
    - `asin`（必填）
    - `marketplace`（可选）
    - `page`（可选）
    - `size`（可选）
    - `stars`（可选）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
