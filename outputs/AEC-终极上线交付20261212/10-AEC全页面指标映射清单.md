# AEC 全页面指标映射清单（交付物 10）

> 完整版见 `outputs/AEC-10-全页面指标映射清单-20261212.md`（已提交）。本文件为交付目录引用副本。

## 统计修正

- Vue 文件扫描范围：785（第一阶段审计为715；均指扫描文件数，非页面数）。
- 实际路由节点：67，分5组（sys/amazon/erp/finance/根）。
- 不存在"715个实际页面"。

## 页面-指标-口径映射（摘要）

| 页面 | 核心指标 | 口径类 | 合计规则 | 缺失 |
|---|---|---|---|---|
| 利润中心v2 | grossProfit/grossMargin/dataStatus/missingItems | ACTUAL | Σ毛利/Σ收入或-- | --+缺失项 |
| 产品分析宽表 | sales7/15/30·adCtr/Acos·grossProfit·profitDiagnosis | ACTUAL | 毛利率-- | -/--+诊断 |
| 产品分析旧版 | profits | ESTIMATED | 不适用 | - |
| 结算报表 | 可配置收入/扣费→毛利 | FINANCIAL | Σ勾选 | 财务口径 |
| 广告概览 | ctr/cpc/acos/roas | 广告 | 后端汇总分子/分母 | 分母0保护 |
| 补货建议 | forecast30·三场景·建议量 | 草稿 | 逐SKU | NEEDS_DATA |
| 季节预测 | w1~w12·confidence | 预测 | 不适用 | NULL=NEEDS_DATA |
| 经营策略P4 | shadow·priority·status | 草稿 | 不适用 | 恒影子 |

## 一致性结论

前后端指标映射一致，未发现"页面与API不同"或"前端静默补默认值"缺陷。ACTUAL毛利统一消费后端权威结果，前端不重算。
