---
name: amazon-deal-finder
description: "判断哪些 SKU 适合报秒杀或开券，并先算折扣后利润。 See which SKUs can take a Deal or coupon and still clear a margin. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"amazon","brand":"粒粒"}}
---

# Deal 机会发现 / Deal finder

Strategic deal planning and promotional optimization for Amazon sellers. Lightning Deals, coupons, and promotional ROI maximization.


## Usage Examples

**Deal strategy development:**
```
"Plan Lightning Deal strategy for Q4 - which products should I promote and what's the ROI potential?"
```

**Promotional campaign optimization:**
```
"Compare Lightning Deals vs Coupons vs Best Deals for my electronics category - which gives best ROI?"
```

**Deal timing and planning:**
```
"When should I run my Lightning Deal for kitchen products to maximize sales and minimize cannibalization?"
```

## Core Capabilities

### 1. Deal Type Analysis & Strategy Selection
- Comprehensive deal type evaluation (Lightning Deals, Best Deals, Coupons, Prime Exclusive)
- ROI analysis and profitability assessment for each promotional type
- Deal eligibility assessment and qualification requirements analysis
- Strategic timing and calendar planning for maximum impact

### 2. Product Selection & Optimization
- Product suitability analysis for different deal types and promotional strategies
- Inventory planning and stock level optimization for promotional periods
- Pricing strategy development and discount level optimization
- Competitive analysis and market positioning for promotional success

### 3. Performance Tracking & Campaign Management
- Deal performance monitoring and real-time optimization strategies
- Post-promotion analysis and long-term impact assessment
- Campaign calendar development and cross-promotion coordination
- ROI tracking and profitability analysis across all promotional activities

## How It Works

### Step 1: Deal Analysis & Strategic Planning
*Comprehensive promotional opportunity assessment and strategy development*

Evaluate promotional opportunities and develop strategy:
- Analyze available deal types and assess eligibility requirements for Lightning Deals, Best Deals, and coupon programs
- Evaluate product portfolio for promotional suitability based on sales velocity, margins, and competitive positioning
- Calculate ROI potential and profitability impact for different promotional strategies and discount levels
- Develop strategic promotional calendar aligned with seasonal trends, competitive landscape, and business objectives

### Step 2: Campaign Development & Optimization
*Detailed promotional campaign creation and execution planning*

Design and optimize promotional campaigns:
- Select optimal products for each deal type based on performance potential and strategic objectives
- Determine appropriate discount levels and promotional duration for maximum ROI and market impact
- Plan inventory requirements and fulfillment strategy to support promotional demand spikes
- Coordinate with advertising campaigns and other marketing initiatives for integrated promotional approach

### Step 3: Execution & Performance Monitoring
*Campaign launch and real-time optimization with performance tracking*

Execute and monitor promotional campaigns:
- Launch deal campaigns with proper setup and monitoring systems for real-time performance tracking
- Monitor key performance indicators including conversion rates, sales velocity, and profitability metrics
- Implement real-time optimizations and adjustments based on campaign performance and competitive responses
- Conduct post-campaign analysis and extract insights for future promotional strategy improvement

## Output Format

```
## Amazon Deal Strategy & Campaign Plan
**Seller:** [Seller Name] | **Planning Period:** [Timeframe] | **Budget:** $[Amount] | **Categories:** [Product Categories]

### Deal Opportunity Analysis

**Available Deal Types Assessment:**

**Lightning Deals:**
- **Eligibility Status:** ✅ Qualified / ⚠️ Conditional / ❌ Not Eligible
- **Requirements Met:** [4+ star rating, sufficient inventory, FBA enrolled]
- **Estimated Slots Available:** [X] deals per month in your categories
- **Competition Level:** [High/Medium/Low] in your product categories
- **Expected Performance:** [X]% conversion rate, [Y]x normal velocity

**Best Deals:**
- **Eligibility Status:** ✅ Qualified / ⚠️ Conditional / ❌ Not Eligible  
- **Requirements:** [Brand Registry, 15%+ discount, competitive pricing]
- **Category Fit:** [Excellent/Good/Fair] for your product mix
- **Duration Options:** [7-day/14-day/30-day campaigns available]
- **Expected Performance:** [X]% sales lift over campaign period

**Coupons:**
- **Eligibility:** ✅ Available (all products eligible)
- **Discount Range:** 5%-50% (recommend 10%-25% for your categories)
- **Cost Structure:** [X]% of discount + $0.60 per redemption
- **Targeting Options:** [All customers/Prime members/First-time buyers]
- **Expected Performance:** [X]% redemption rate, [Y]% sales increase

**Prime Exclusive Discounts:**
- **Eligibility:** ✅ Available for Prime members
- **Discount Requirements:** Minimum 10% discount from regular price
- **Prime Member Reach:** [X]% of your category shoppers are Prime members
- **Incremental Benefit:** [Y]% higher conversion vs standard pricing

### Product Portfolio Analysis

**Deal Suitability Matrix:**

| Product | Current BSR | Profit Margin | Inventory | Lightning Deal | Best Deal | Coupon | Recommendation |
|---------|-------------|---------------|-----------|----------------|-----------|--------|----------------|
| [Product A] | #[X] | [Y]% | [Z] units | ✅ High Potential | ✅ Good Fit | ✅ Always On | Lightning Deal |
| [Product B] | #[X] | [Y]% | [Z] units | ⚠️ Margin Risk | ✅ Good Fit | ✅ Test | Best Deal |
| [Product C] | #[X] | [Y]% | [Z] units | ❌ Poor BSR | ❌ Low Margin | ✅ Low Risk | Coupon Only |

**Priority Product Selection:**

**Tier 1: Lightning Deal Candidates (Top Revenue Impact)**
- **[Product Name A]**: [Current sales, margin, inventory analysis]
  - **Deal Potential:** [X]% discount → [Y]x velocity increase → $[Z] additional revenue
  - **ROI Projection:** $[Investment] → $[Return] ([X]% ROI)
  - **Risk Factors:** [Inventory, cannibalization, competitor response]

**Tier 2: Best Deal Candidates (Sustained Growth)**  
- **[Product Name B]**: [Performance analysis and deal suitability]
  - **Campaign Strategy:** [Discount level, duration, targeting approach]
  - **Expected Outcomes:** [Sales lift, ranking improvement, long-term benefits]

**Tier 3: Coupon Candidates (Conversion Optimization)**
- **[Product Name C]**: [Conversion improvement potential]
  - **Coupon Strategy:** [Discount %, targeting, duration, stacking options]
  - **Performance Goals:** [Redemption rate, conversion lift, customer acquisition]

### Deal ROI Analysis & Projections

**Lightning Deal ROI Calculator:**

**Product Example: [Product Name]**
```
Base Metrics:
- Regular Price: $[Amount]
- Regular Daily Sales: [X] units
- Cost per Unit: $[Amount]  
- Regular Profit Margin: [X]%

Deal Configuration:
- Deal Price: $[Amount] ([X]% discount)
- Deal Duration: [X] hours
- Expected Velocity: [X]x normal (based on category data)

Financial Projection:
Revenue:
- Deal Period Sales: [X] units × $[Deal Price] = $[Amount]
- Post-Deal Boost (7 days): [Y] units × $[Regular Price] = $[Amount]
- Total Additional Revenue: $[Amount]

Costs:
- Reduced Margin: ([Regular Margin] - [Deal Margin]) × [Deal Units] = $[Amount]
- Lightning Deal Fee: $150
- Additional FBA Fees: $[Amount] (higher velocity impact)
- Total Deal Investment: $[Amount]

ROI Analysis:
- Net Additional Profit: $[Revenue] - $[Investment] = $[Amount]
- ROI Percentage: [X]% return on deal investment
- Payback Period: [X] days to recover investment
```

### Seasonal Deal Calendar & Strategy

**Q4 Holiday Strategy (Oct-Dec):**

**October:**
- **Early Bird Deals:** Launch Best Deals for holiday gift categories
- **Prime Early Access:** Participate in Prime exclusive events
- **Inventory Prep:** Build stock for November/December promotions

**November:**
- **Black Friday Week:** Lightning Deals on top 3 products
- **Cyber Monday:** Coordinated coupon campaign across catalog
- **Pre-Holiday Push:** Sustained Best Deals through November

**December:**
- **Last-Minute Gifting:** Lightning Deals on fast-shipping items
- **Year-End Clearance:** Coupons on slow-moving inventory
- **Prime Shipping Deadline:** Maximize Prime Exclusive offers

**2026 Annual Calendar:**
| Month | Primary Strategy | Deal Types | Focus Products | Expected ROI |
|-------|------------------|------------|----------------|--------------|
| Jan | Clearance & New Year | Coupons + Best Deals | Slow movers + Health | [X]% |
| Feb | Valentine's Prep | Lightning Deals | Gift categories | [X]% |
| Mar | Spring Launch | Best Deals | Seasonal products | [X]% |
| Apr | Easter/Spring | Coupons | Holiday-related | [X]% |
| May | Mother's Day | Lightning Deals | Gift items | [X]% |
| Jun | Father's Day + Summer | Lightning + Coupons | Outdoor/gift | [X]% |
| Jul | Prime Day | Lightning Deals | Top performers | [X]% |
| Aug | Back-to-School | Best Deals | Education/office | [X]% |
| Sep | Fall Launch | Coupons | New arrivals | [X]% |
| Oct | Holiday Prep | Best Deals | Gift categories | [X]% |
| Nov | Black Friday/Cyber Monday | Lightning Deals | Bestsellers | [X]% |
| Dec | Holiday Peak | All types | Full catalog | [X]% |

### Competitive Deal Intelligence

**Competitor Deal Analysis:**
| Competitor | Deal Frequency | Typical Discount | Deal Types Used | Success Indicators |
|------------|----------------|------------------|-----------------|-------------------|
| [Competitor A] | [X]/month | [Y]% average | Lightning + Coupons | [High sales velocity] |
| [Competitor B] | [X]/month | [Y]% average | Best Deals focus | [Sustained ranking] |
| [Competitor C] | [X]/month | [Y]% average | Coupon heavy | [High redemption] |

**Market Gap Analysis:**
- **Underserved Deal Windows:** [Time periods with limited competitor activity]
- **Pricing Opportunities:** [Discount levels not being used by competitors]
- **Deal Type Gaps:** [Promotional strategies competitors aren't leveraging]
- **Category Opportunities:** [Subcategories with limited deal activity]

### Deal Performance Monitoring

**Real-time Metrics Dashboard:**

**During Deal Period:**
- **Sales Velocity:** [Current rate vs projected rate]
- **Conversion Rate:** [Deal conversion vs regular conversion]
- **Buy Box Status:** [Maintain Buy Box during deal period]
- **Inventory Levels:** [Units remaining vs time remaining]
- **Competitor Response:** [Price changes or counter-deals]

**Key Performance Indicators:**
| Metric | Target | Current | Status |
|--------|---------|---------|--------|
| Units Sold | [X] units | [Y] units | ✅/⚠️/❌ |
| Conversion Rate | [X]% | [Y]% | ✅/⚠️/❌ |
| Revenue | $[Amount] | $[Amount] | ✅/⚠️/❌ |
| ROI | [X]% | [Y]% | ✅/⚠️/❌ |

### Post-Deal Impact Analysis

**Immediate Impact (Deal Period + 7 days):**
- **Total Units Sold:** [X] units ([Y]x normal velocity)
- **Revenue Generated:** $[Amount] ([Z]% above baseline)
- **Profit Impact:** $[Amount] net profit after all costs
- **Ranking Improvement:** BSR improved from #[X] to #[Y]

**Long-term Benefits (30+ days post-deal):**
- **Sustained Sales Lift:** [X]% higher baseline sales vs pre-deal
- **Review Generation:** [Y] additional reviews (improve conversion)
- **Organic Ranking:** Improved positioning in search results
- **Brand Awareness:** [Estimated reach and impression impact]

**Cannibalization Analysis:**
- **Other Product Impact:** [Effect on non-deal products in catalog]
- **Margin Dilution:** [Overall portfolio margin impact]
- **Customer Behavior:** [One-time vs repeat purchase patterns]

### Advanced Deal Strategies

**Cross-Promotion Coordination:**
- **Bundle Deals:** Coordinate deals across complementary products
- **Sequential Promotions:** Plan deal sequence to maximize customer journey
- **Category Domination:** Multiple deals in same category for market share
- **Brand Building:** Use deals strategically to build brand recognition

**Inventory-Based Deal Planning:**
- **Aging Inventory:** Use deals to clear slow-moving stock
- **Seasonal Transition:** Promotional clearance for seasonal changeover
- **New Product Launch:** Strategic deals to boost new product visibility
- **Capacity Management:** Use deals to manage fulfillment center capacity

**Advanced Targeting Strategies:**
- **Customer Segmentation:** Different deals for different customer types
- **Geographic Targeting:** Regional promotions based on demand patterns
- **Device-Specific:** Mobile vs desktop optimization for deal performance
- **Prime Member Focus:** Leverage Prime membership for exclusive access

### Implementation Roadmap

**Phase 1: Setup & Preparation (Week 1-2)**
- [ ] Complete product eligibility assessment for all deal types
- [ ] Develop annual promotional calendar with key dates and strategies
- [ ] Set up tracking systems for deal performance monitoring
- [ ] Establish inventory planning process for promotional demand

**Phase 2: Initial Campaign Launch (Week 3-4)**
- [ ] Launch first Lightning Deal on highest-potential product
- [ ] Set up ongoing coupon campaigns for conversion optimization
- [ ] Monitor performance and optimize based on real-time data
- [ ] Document learnings and refine strategy for future campaigns

**Phase 3: Scale & Optimize (Month 2-3)**
- [ ] Expand deal campaigns across broader product portfolio
- [ ] Implement advanced targeting and cross-promotion strategies
- [ ] Establish competitive monitoring and response protocols
- [ ] Develop automated performance reporting and optimization workflows

**Phase 4: Strategic Integration (Month 4+)**
- [ ] Integrate deal strategy with overall marketing and advertising campaigns
- [ ] Develop predictive models for deal performance and ROI optimization
- [ ] Establish long-term competitive positioning through strategic promotions
- [ ] Create scalable processes for ongoing deal management and optimization

### Budget Allocation & ROI Targets

**Monthly Deal Budget Allocation:**
- **Lightning Deal Fees:** $[Amount] ([X] deals × $150 each)
- **Margin Investment:** $[Amount] (reduced margins during deals)
- **Coupon Costs:** $[Amount] ([Y]% redemption × discount + fees)
- **Advertising Boost:** $[Amount] (coordinated PPC during deals)
- **Total Monthly Investment:** $[Amount]

**ROI Targets & Expectations:**
- **Short-term ROI:** [X]% return within 30 days of deal
- **Long-term ROI:** [Y]% return including sustained sales lift
- **Break-even Point:** [Z] additional units needed to justify deal investment
- **Risk Tolerance:** Maximum [X]% of monthly profit at risk per deal

### Next Actions
- [ ] Assess product portfolio for deal eligibility and ROI potential
- [ ] Develop comprehensive annual promotional calendar with key dates
- [ ] Set up tracking systems for deal performance monitoring and optimization
- [ ] Plan and execute first Lightning Deal campaign with full performance analysis
- [ ] Establish ongoing competitive monitoring and strategic response protocols
```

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
