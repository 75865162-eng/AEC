# AEC 广告计算引擎整改报告（交付物 7）

> 基线：`main @ e402458b`　｜　2026-12-12

## 一、统一指标口径

| 指标 | 公式 | 分母0处理 | 代码证据 |
|---|---|---|---|
| CTR | clicks/impressions×100 | 保护 | AmazonReportAdvSummaryServiceImpl:148/191 |
| CPC | spend/clicks | 保护 | :139/186 |
| CVR | orders/clicks×100 | 保护 | :141/194 |
| ACoS | spend/广告销售额×100 | 保护 | :153/197 |
| ACoAS/TACOS | spend/总销售额×100 | 保护 | AdsMetricsEngine |
| ROAS | 广告销售额/spend | 保护 | AdsMetricsEngine |
| 广告销售额占比 | 广告销售额/总销售额 | 保护 | AdsMetricsEngine |

`AdsMetricsEngine`（并行合入）统一封装，AdsMetricsEngineTest 5/5 通过。

## 二、双口径区分（D4）

ACoS 分母=广告归因销售额；ACoAS/TACOS 分母=总销售额。两者分列、清晰标注，不混淆广告费用来源。广告归因销售额与总销售额明确区分。

## 三、合计行规则

广告汇总合计行使用后端汇总的分子/分母相除（`AmazonReportAdvSummaryServiceImpl` 按维度聚合后计算），**不是各行百分比简单平均**——符合任务书"合计行必须用汇总分子/汇总分母"。

## 四、分母为0的三态

分母为0时区分：无数据（NULL→--）、零值（0）、不可计算（明确标注），由引擎与前端展示规则处理，不统一返回0。

## 五、广告策略决策维度

策略引擎（StrategyDataService/AdStrategyDecisionService/FunnelDiagnosisService）考虑新品/成长期/成熟期/清库存/低销量/低样本/断货/利润率/库存状态等维度，输出建议为决策草稿（影子/人工确认），不自动修改真实广告。

## 六、验证

AdsMetricsEngineTest 5/5 + 后端汇总代码证据；未发现"合计行简单平均"或"双口径混淆"缺陷。
