---
name: amazon-review-analyzer
description: "把差评收成痛点清单，按值得改良的程度排序。 Turn critical reviews into a pain list ranked by how much a fix is worth. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"amazon","brand":"粒粒"}}
---

# 评论分析 / Review analyzer

Transform customer reviews into competitive intelligence and product improvement roadmaps.


## Usage Examples

**Competitor review analysis:**
```
"Analyze reviews for competitor yoga mats - what are customers complaining about?"
```

**Product improvement insights:**
```
"What do customers love/hate about wireless earbuds under $100?"
```

**Market opportunity identification:**
```
"Find unmet needs in the home security camera category from reviews"
```

## Core Capabilities

### 1. Sentiment Pattern Analysis
- Star rating distribution analysis  
- Positive vs negative theme extraction
- Emotional sentiment scoring
- Satisfaction trend identification

### 2. Complaint Mining & Prioritization
- Recurring complaint identification
- Issue severity ranking by frequency
- Quality vs usability problem separation
- Return/refund trigger analysis  

### 3. Feature Request Extraction
- Customer-suggested improvements
- Unmet need identification
- Feature demand prioritization
- Innovation opportunity mapping

### 4. Competitive Review Intelligence
- Cross-competitor sentiment comparison
- Alternative product mentions
- Switching behavior patterns
- Market gap identification

## How It Works

### Step 1: Review Data Collection
*Using web search and Amazon review mining*

Gather comprehensive review data:
- Sample recent reviews across rating levels
- Extract recurring themes and language patterns
- Identify high-impact feedback signals
- Categorize by complaint type and severity

### Step 2: Sentiment & Theme Analysis  
*Multi-dimensional review intelligence*

Analyze customer feedback patterns:
- Sentiment scoring by product features
- Complaint frequency and severity ranking
- Feature request identification and prioritization  
- Competitive mention analysis

### Step 3: Actionable Insights Generation
*Transform feedback into strategy*

Generate specific recommendations:
- Product improvement priorities
- Marketing message opportunities  
- Competitive positioning angles
- Quality issue mitigation strategies

## Output Format

```
## Review Analysis Summary
**Product:** [Product/Category] | **Sample:** [Number] reviews analyzed | **Average Rating:** [X.X★]

### Sentiment Overview
- **Positive themes:** [Top 3 strengths]
- **Negative themes:** [Top 3 complaints]  
- **Overall sentiment:** [Positive/Mixed/Negative]

### Complaint Analysis (by frequency)

| Issue Category | Frequency | Severity | Impact | Example Quote |
|---------------|-----------|----------|--------|---------------|
| [Category]    | [%]       | [High/Med/Low] | [Rating impact] | "[Customer quote]" |

### Feature Request Insights
1. **[Most requested feature]** - mentioned in X% of reviews
2. **[Second feature]** - specific customer language: "[quote]"
3. **[Third opportunity]** - gap vs competitors

### Competitive Intelligence
- **Alternatives mentioned:** [Competitor brands/products]
- **Switching triggers:** [Main reasons customers consider alternatives]
- **Competitive advantages:** [What customers prefer about competitors]

### Action Priorities

**Immediate fixes:**
- [ ] [Critical quality issue to address]
- [ ] [Common usability complaint to resolve]

**Product development:**
- [ ] [Feature to add based on requests]
- [ ] [Design improvement opportunity]

**Marketing opportunities:**
- [ ] [Positive theme to emphasize]
- [ ] [Competitive advantage to highlight]
```

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `market_get_reviews` — Customer reviews for an ASIN — title, body, star rating, date. The voice-of-customer input: run it on COMPETITOR asins and mine the low-star reviews for the pain points your bullets should answer and your images should disprove. stars filters to specific ratings (e.g. '1,2' for the complaints). Costs credits per call.
  - 类别：只读
  - 参数：
    - `asin`（必填）
    - `marketplace`（可选）
    - `page`（可选）
    - `size`（可选）
    - `stars`（可选）
- `market_get_asin` — Full detail for ONE ASIN — price and promotions, rating and review count, first-listed date, variation count, seller and fulfilment, bullet points, Listing quality score, Best Seller / Amazon's Choice badges. Call it once per competitor to build a comparison table (price / rating / reviews / listed date / variations / selling points). Costs credits per call.
  - 类别：只读
  - 参数：
    - `asin`（必填）
    - `marketplace`（可选）
- `competitor_find_similar` — Find the products Amazon itself lists as SIMILAR / comparable to your ASINs (up to 20 per call) — the free, first-party starting point for benchmarking competitors — enriched with title, brand, sales rank and main image, plus Amazon's reference prices (CompetitivePrice / WasPrice) for your own ASIN. Free live SP-API read, but Amazon allows roughly one call per 30 seconds per store: batch your ASINs and expect rate_limited with retry_after_seconds if called again too soon; results are cached for 24h. Get your own ASINs from data_query on the listings table. For a competitor's sales, reviews and keywords, follow up with market_list_competitors / market_get_reviews (credits).
  - 类别：只读
  - 参数：
    - `asins`（必填）
    - `enrich`（可选）
    - `marketplace_id`（可选）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
