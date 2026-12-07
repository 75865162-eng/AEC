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

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
