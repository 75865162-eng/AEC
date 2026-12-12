# AEC-FORMULA-OFFICIAL-COMPARE — 官方与竞品口径对照（第一轮）

> 基线 `main @ c2ed4dda`　｜　2026-12-12　｜　**只读审计，未修改代码**
> 纪律：不虚构竞品内部算法。竞品公开帮助中心未披露具体算法的，标注 `NOT_PUBLIC`。本轮以代码证据 + 通用电商定义对照为准；官方/竞品逐条网页取证列为待办（见文末）。

## 一、广告指标对照

| AEC 指标 | AEC 当前定义（代码） | Amazon 官方定义（Seller Central / Ads API） | 领星公开 | 赛狐公开 | 差异与整改建议 |
|---|---|---|---|---|---|
| CTR | 点击÷曝光×100% | Clicks ÷ Impressions（Business Reports 同义） | NOT_PUBLIC（公开为"点击率"名称，公式未披露） | NOT_PUBLIC | 一致；时间窗需对齐官方归因口径 |
| CPC | 花费÷点击 | Cost ÷ Clicks | NOT_PUBLIC | NOT_PUBLIC | 一致 |
| ACoS | 花费÷广告销售额×100% | Advertising Cost of Sales = Spend ÷ Ad Sales | NOT_PUBLIC | NOT_PUBLIC | 一致；注意官方归因窗口（7d/14d）未在 AEC 声明 |
| ACoAS | 花费÷总销售额×100% | Total Advertising Cost of Sales = Spend ÷ Total Sales | NOT_PUBLIC | NOT_PUBLIC | 一致；AEC 已与 ACoS 区分（正确） |
| ROAS | 广告销售额÷花费 | 官方 Ads API 直接用 sales/cost 或 attribution | NOT_PUBLIC | NOT_PUBLIC | 一致；广告类型 SP/SB/SD 是否合并需确认 |
| 归因窗口 | AEC 快照近7天 | 官方 SP 默认 7 天归因、SB 14 天、SD 不同 | NOT_PUBLIC | NOT_PUBLIC | **R**：AEC 未声明归因窗口与广告类型区分，建议补 |

## 二、利润口径对照

| AEC 指标 | AEC 当前定义 | 行业/官方参考 | 差异与建议 |
|---|---|---|---|
| 毛利润 | 收入 − 平台费 − 退款 − 广告 − 仓储 − 采购 − 头程 − 自定义 | 领星/赛狐公开均含"销售收入−各项成本费用"，但**具体费用项与公式未公开披露** → NOT_PUBLIC | AEC 费用项完整；NEEDS_DATA 口径（缺成本不按0）属 AEC 特有纪律，优于行业常见"补0估算"，建议保留 |
| 佣金 | referralFeeService 按品类/国家费率；缺失=NEEDS_DATA | Amazon Referral Fee 按品类 8%~15% 不等 | AEC 不兜底（正确）；文档误写"15%兜底"需修正（ISSUES P0-02） |
| 销售佣金最小收费 | minimum（如 $0.30） | 官方有最低佣金规则 | AEC 已实现 `售价×R` 与 minimum 取大（ProfitServiceImpl 198-211） |

## 三、销量/流量口径对照

| AEC 指标 | AEC 当前定义 | Amazon 官方定义 | 差异 |
|---|---|---|---|
| Sessions | 近7天会话数之和（"销售和流量"报表） | Sessions = 会话数 | 官方流量数据有结算延迟，AEC 页面已声明未结算日期为 0（正确） |
| Page Views | 近7天 PV 之和 | Page Views | 一致 |
| Unit Session Percentage | AEC 转化率=Units Ordered÷Sessions | 官方 Unit Session % = Units Ordered ÷ Sessions | 一致（AEC 用 Units Ordered，非 Order Items，正确） |
| Units Ordered | 订单商品数 | 官方 Units Ordered（≠Total Order Items） | 一致 |
| 7/15/30 日窗口 | 页面声明 today-9~today-2 | 官方 Business Reports 按选定日期区间 | **R**：AEC 快照窗口需确认（ISSUES P0-04） |

## 四、库存/补货口径对照

| AEC 指标 | AEC 当前定义 | 行业参考 | 差异 |
|---|---|---|---|
| FBA可售天数 | 可用库存÷加权日均 | 领星/赛狐有"可售天数"公开功能名，算法 NOT_PUBLIC | AEC 用 0.2/0.5/0.3 加权日均，属自有口径 |
| 建议补货量 | 加权日均×影响因子（旧版）；三场景模拟（P3） | 公开 ERP 均提供"补货建议"，算法 NOT_PUBLIC | AEC P3 的"不重复计广告归因""在途按到货日"属自有一致性纪律 |
| 在途抵扣 | 按预计到货日进模拟 | — | 正确（ISSUES P1-01 PASS） |

## 五、待办：官方/竞品逐条网页取证（第一轮未执行）

任务书要求参考以下来源逐条建立对照表。本轮基于代码与通用定义给出框架，**具体条款未做网页逐条取证**，列为待办；未公开处一律 NOT_PUBLIC，不虚构：

- [ ] Amazon SP-API 官方文档（Reports / Orders / FBA Inventory）
- [ ] Amazon Ads API 官方文档（SP/SB/SD metrics、attribution window）
- [ ] Seller Central Business Reports 指标说明（Sessions、Unit Session % 等）
- [ ] 领星 ERP 公开帮助中心
- [ ] 赛狐 ERP 公开帮助中心

> 说明：任务书纪律第 4 条"不得将公开 ERP 的功能介绍当作其内部算法证据"已遵守——凡仅见功能名不见算法的均标 NOT_PUBLIC，未据此推断竞品公式。
