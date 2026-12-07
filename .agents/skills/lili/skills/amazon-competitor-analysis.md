---
name: amazon-competitor-analysis
description: "把竞品和自己的 Listing、价格、评价、广告逐项对比。 Compare a rival and your listing, price, reviews, and ads item by item. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"amazon","brand":"粒粒"}}
---

# 竞品分析 / Competitor analysis

Full-spectrum competitor intelligence to outsmart your competition. Analyze listings, pricing, ads, and positioning gaps.


## Usage Examples

**Basic competitor analysis:**
```
"Compare my dog bed against ASIN B0EXAMPLE1 and B0EXAMPLE2"
```

**Competitive gap analysis:**
```
"Find weaknesses in the top 5 competitors for 'wireless earbuds under $50'"
```

**Market positioning analysis:**
```
"How do competitors position their products in the home security category?"
```

## Core Capabilities

### 1. Listing Quality Comparison
- Title optimization analysis vs competitors
- Bullet point effectiveness scoring
- Image quality and infographic comparison
- A+ Content analysis and gaps

### 2. Pricing & Positioning Strategy
- Price positioning in category context
- Deal frequency and promotional patterns
- Value proposition differentiation
- Market share estimation

### 3. Review Intelligence
- Sentiment comparison across competitors
- Common complaint patterns
- Feature request extraction
- Quality perception analysis

### 4. Advertising Visibility Assessment
- Sponsored placement frequency
- Keyword competition analysis
- Ad copy effectiveness review
- PPC spend estimation

## How It Works

### Step 1: Competitive Data Collection
*Using web search and Amazon data sources*

Search for competitor products and gather:
- Product listings and specifications
- Pricing history and current positions
- Review counts and sentiment patterns
- Advertising visibility signals

### Step 2: Comparative Analysis
*Multi-dimensional competitor comparison*

Analyze key differentiation factors:
- Feature comparison matrix
- Price-value positioning
- Customer satisfaction gaps
- Market share indicators

### Step 3: Strategic Recommendations
*Actionable competitive intelligence*

Generate specific recommendations:
- Pricing optimization opportunities
- Listing improvement priorities
- Product differentiation strategies
- Marketing positioning angles

## Output Format

```
## Competitive Analysis Summary
**Market:** [Category] | **Competitors:** [Number] analyzed

### Key Findings
- [Most important insight]
- [Secondary insight]
- [Market opportunity]

### Competitor Performance Matrix

| Competitor | Price | Rating | Reviews | Key Strength | Main Weakness |
|------------|-------|--------|---------|--------------|---------------|
| Product A  | $X.XX | X.X★   | XXX     | [strength]   | [weakness]    |

### Strategic Recommendations

1. **Pricing Strategy**: [Specific recommendation]
2. **Product Positioning**: [Differentiation opportunity]  
3. **Listing Optimization**: [Improvement areas]
4. **Marketing Focus**: [Competitive advantage angle]

### Next Actions
- [ ] [Immediate action item]
- [ ] [Medium-term strategy]
- [ ] [Long-term positioning]
```

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `market_get_asin` — Full detail for ONE ASIN — price and promotions, rating and review count, first-listed date, variation count, seller and fulfilment, bullet points, Listing quality score, Best Seller / Amazon's Choice badges. Call it once per competitor to build a comparison table (price / rating / reviews / listed date / variations / selling points). Costs credits per call.
  - 类别：只读
  - 参数：
    - `asin`（必填）
    - `marketplace`（可选）
- `market_list_competitors` — The competitor ASINs Amazon and shoppers actually associate with one ASIN. Use to find who you are really up against before writing copy or setting a price, and as the input to market_get_reviews for voice-of-customer. Costs credits per call.
  - 类别：只读
  - 参数：
    - `asin`（必填）
    - `marketplace`（可选）
    - `size`（可选）
- `competitor_find_similar` — Find the products Amazon itself lists as SIMILAR / comparable to your ASINs (up to 20 per call) — the free, first-party starting point for benchmarking competitors — enriched with title, brand, sales rank and main image, plus Amazon's reference prices (CompetitivePrice / WasPrice) for your own ASIN. Free live SP-API read, but Amazon allows roughly one call per 30 seconds per store: batch your ASINs and expect rate_limited with retry_after_seconds if called again too soon; results are cached for 24h. Get your own ASINs from data_query on the listings table. For a competitor's sales, reviews and keywords, follow up with market_list_competitors / market_get_reviews (credits).
  - 类别：只读
  - 参数：
    - `asins`（必填）
    - `enrich`（可选）
    - `marketplace_id`（可选）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
