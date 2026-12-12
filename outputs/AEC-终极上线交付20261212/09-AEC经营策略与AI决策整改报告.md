# AEC 经营策略与 AI 决策整改报告（交付物 9）

> 基线：`main @ e402458b`　｜　2026-12-12

## 一、五级优先级冲突处理

`PriorityConflictResolver`（P4EngineTest 覆盖）：
- P0门禁：数据异常/过期/无权限/人工锁定 → BLOCKED（最高）；
- P1：库存保护优先（断货来不及覆盖扩量倾向）；
- P2：遵守经营目标（清库存/冗余去化守利润底线）；
- P3：控制成本（利润风险/广告浪费）；
- P4：扩大销售（库存健康/增长期/旺季）。

清库存、断货风险、生命周期、广告效率、季节因素按冻结优先级处理，冲突可解释、可追溯。

## 二、数据不足三态

| 状态 | 场景 | 行为 |
|---|---|---|
| BLOCKED | 数据异常/过期/无权限/人工锁定 | 阻断，不生成动作 |
| NEEDS_REVIEW | 断货场景需人工确认补货可行性 | 标记待审 |
| EXECUTABLE_DRAFT | 数据齐备可生成草稿 | 仅草稿 |

## 三、影子模式（D7）

`PriorityConflictResolver` 恒 `setShadow(true)`，`ShadowRecalcEngine`（并行合入，4/4 单测）保证影子任务仅 dryRun。系统不自动修改真实广告/采购/库存/价格——所有动作需人工确认。

## 四、AI 可解释性

`AgentDecisionRecord` / `AgentDecisionEvidence` / `DecisionContext` 记录：
- 使用了哪些数据（evidence）；
- 使用了什么公式（formulaVersion/calcVersion）；
- 为什么建议（priorityReason/reason）；
- 风险与缺失数据（BLOCKED/NEEDS_REVIEW 原因）；
- 预计影响（场景对比结果）。

## 五、验证

P4EngineTest + ShadowRecalcEngineTest 4/4 通过；五级优先级、影子恒真、数据不足三态均有代码与测试证据。未发现自动执行真实经营动作的通道。
