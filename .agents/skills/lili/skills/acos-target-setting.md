---
name: acos-target-setting
description: "用成本、售价和目标利润倒推新品期与稳定期能接受的 ACOS。 Back into an acceptable ACOS from cost, price, and target margin. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"ads","brand":"粒粒"}}
---

# ACOS 目标设定 / ACOS target setting

## 这个技能做什么

用成本、售价和目标利润倒推新品期与稳定期能接受的 ACOS。

Back into an acceptable ACOS from cost, price, and target margin.

本手册是粒粒lili 离线/Codex 镜像。在线优先 `meta_load_skill`（slug=`acos-target-setting`）拉服务端最新版；工具一律经 MCP server `lili` 调用。

## 什么时候用

处理「ACOS 目标设定」或用户提到 ACOS target setting / `acos-target-setting` 相关诉求时加载。也适用于 12 条粒粒工作流里点名本技能的步骤。

## 能力要点

- 核对广告同步新鲜度（`ads_get_data_health` / `ads_get_sync_status`）
- 按近 7 天 vs 近 30 天对比花费、销售额、ACOS、CPC、CVR
- 定位异常活动 / 广告组 / 搜索词 / 投放，写清因果
- 生成出价、预算、否定、结构变更的预览（`ads_prepare_changes`）
- 输出三句话结论 + 按优先级排序的动作清单（含预计省钱/增量）

## 本技能专项要点

- 对比窗口固定为近 7 天 vs 近 30 天（或自定义），拆花费涨 vs 销售掉。
- 破局 ACOS = 毛利 / 售价；目标 ACOS 通常取破局的 70–80%（新品期可放宽）。

## 步骤

按下面顺序执行；每一步结束先汇报再往下（写操作必须停在预览）。

1. 先确认广告同步是新鲜的，再读近 7 天和近 30 天。 建议先调 `finance_get_fee_estimate`。
2. 只挑变化最大的两三个活动或搜索词，写清原因。
3. 改出价、否定或预算时生成预览，放进审批。
4. 用三句话结论和按优先级排的动作收尾。

### 流程补充（分类手册）

- 先拉实体与健康状态，确认不是同步延迟造成的假警报。
- 用统一口径：同一时区、同一币种、是否含 SB/SD。
- 只处理变化最大或浪费最大的 Top 3–5，避免一次改太多。
- 否定前检查该词是否在其他活动出单；能出单的不要否。
- 出价调整写明当前出价、建议出价、依据（目标 ACOS / 破局 ACOS）。

## 相关工具

- `finance_get_fee_estimate` — 费用试算（实时，Product Fees 直通）: 「这个 ASIN/SKU 按 X 价卖，亚马逊收多少费、到手多少」。传 asin 或 sku 二选一 + price；fulfillment 默认 fba。返回费用总额、明细（referral/FBA 及内嵌子费）与 net_after_fees。注意这是**事前估算**，不含仓储费/广告/退货/采购成本——事后实收查 economics_daily 的 net_proceeds_total。定价与选品决策用。
- `ads_get_settings` — Effective ads optimizer settings for a profile: ACOS thresholds, click/cost gates for each rule type.
- `ads_update_settings` — Change ads optimizer settings for a profile, e.g. the target ACOS or rule thresholds. Pass only the keys to change, as a JSON object string.

## 输出格式

- 诊断表：活动 × 花费/销售/ACOS 变化与原因标签
- 动作清单：否定词 / 降出价 / 加出价 / 预算 / 暂停（各带预览 ID）
- HTML 小结：三句结论 + 本周复盘指标

默认收尾：
1. 三句话结论（发生了什么 / 原因 / 这周先做什么）
2. 按优先级排序的动作清单（预估影响 + 负责人角色）
3. 需要运营去卖家后台确认的开放问题

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `finance_get_fee_estimate` — 费用试算（实时，Product Fees 直通）: 「这个 ASIN/SKU 按 X 价卖，亚马逊收多少费、到手多少」。传 asin 或 sku 二选一 + price；fulfillment 默认 fba。返回费用总额、明细（referral/FBA 及内嵌子费）与 net_after_fees。注意这是**事前估算**，不含仓储费/广告/退货/采购成本——事后实收查 economics_daily 的 net_proceeds_total。定价与选品决策用。
  - 类别：只读
  - 参数：
    - `asin`（可选）
    - `currency`（可选）
    - `fulfillment`（可选）
    - `price`（可选）
    - `sku`（可选）
- `ads_get_settings` — Effective ads optimizer settings for a profile: ACOS thresholds, click/cost gates for each rule type.
  - 类别：只读
  - 参数：
    - `store_scope`（必填）：which store this call targets — an id from meta_list_stores. This tool takes an ads_profile id. Omit only when…
- `ads_update_settings` — Change ads optimizer settings for a profile, e.g. the target ACOS or rule thresholds. Pass only the keys to change, as a JSON object string.
  - 类别：会写入/预览
  - 参数：
    - `patch_json`（必填）
    - `store_scope`（必填）：which store this call targets — an id from meta_list_stores. This tool takes an ads_profile id. Omit only when…

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
