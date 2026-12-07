---
name: turbot-return-reduction
description: "把退货原因对应到 Listing、图片、产品和包装，先改不用动产品的。 Map return reasons to listing, images, product, and packaging, starting with copy. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"amazon","brand":"粒粒"}}
---

# 降低退货 / Return reduction

Return rate reduction — root cause analysis, listing accuracy, packaging improvements, size guides

**Supported platforms:** Amazon (US, UK, DE, CA, JP, AU, and all marketplaces).

Built by 粒粒lili — your AI assistant for smarter e-commerce decisions.

## Install

```bash
通过粒粒 MCP：`meta_load_skill` 加载本技能；工具经 MCP server `lili` 调用。
```

## Usage

```
Help me with amazon return reduction for my e-commerce business.
```

## Capabilities

- Return rate reduction
- root cause analysis
- listing accuracy
- packaging improvements
- size guides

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

- `data_query` — Answer any question about the seller's REAL Amazon store data — 销量、订单、广告花费、ACOS、库存、退货率、利润 — with one read-only DuckDB SQL query: the primary tool for analysis, aggregation, trends, rankings, and joins across orders/ads/inventory/returns (e.g. return rate by SKU = returns joined to orders), plus slicing the restock engine's outputs. Free and instant — prefer this over paid diagnostics for any statistics question. Standard SQL plus DuckDB functions; results capped at 200 rows (aggregate or LIMIT/OFFSET for more). Writes and multi-statement scripts are rejected.
  - 类别：只读
  - 参数：
    - `sql`（必填）
- `listing_prepare_change` — STEP 1 of changing or creating a listing over MCP: run Amazon's FULL server-side validation (VALIDATION_PREVIEW — nothing is written) on a listing payload you constructed, and get a one-time write plan when it passes. operation='put' creates/fully replaces (attributes_json = the complete attributes object per catalog_get_product_type); operation='patch' partially updates (patches_json = JSON Patch array, e.g. [{"op":"replace","path":"/attributes/item_name","value":[...]}]). For a VARIATION FAMILY (父子/变体) pass items_json instead: a JSON array [{sku, operation, attributes|patches}, ...] — parent SKU with parentage_level+variation_theme and no offer, each child with child_parent_sku_relationship and its axis attributes; every item is validated, cross-SKU consistency is linted, and ONE plan (one confirmation) covers the whole family. Returns Amazon's issues; a plan_id is only created when there are no ERROR-severity issues. Free.
  - 类别：只读
  - 参数：
    - `attributes_json`（可选）
    - `items_json`（可选）
    - `marketplace_id`（可选）
    - `operation`（可选）
    - `patches_json`（可选）
    - `product_type`（必填）
    - `sku`（可选）
- `market_get_reviews` — Customer reviews for an ASIN — title, body, star rating, date. The voice-of-customer input: run it on COMPETITOR asins and mine the low-star reviews for the pain points your bullets should answer and your images should disprove. stars filters to specific ratings (e.g. '1,2' for the complaints). Costs credits per call.
  - 类别：只读
  - 参数：
    - `asin`（必填）
    - `marketplace`（可选）
    - `page`（可选）
    - `size`（可选）
    - `stars`（可选）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
