---
name: bid-adjustment-strategy
description: "列出该降和该加的投放，写明当前出价和建议出价。 List targets to lower or raise, with current and suggested bids. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"ads","brand":"粒粒"}}
---

# 出价调整策略 / Bid adjustment strategy

## 这个技能做什么

列出该降和该加的投放，写明当前出价和建议出价。

List targets to lower or raise, with current and suggested bids.

本手册是粒粒lili 离线/Codex 镜像。在线优先 `meta_load_skill`（slug=`bid-adjustment-strategy`）拉服务端最新版；工具一律经 MCP server `lili` 调用。

## 什么时候用

处理「出价调整策略」或用户提到 Bid adjustment strategy / `bid-adjustment-strategy` 相关诉求时加载。也适用于 12 条粒粒工作流里点名本技能的步骤。

## 能力要点

- 核对广告同步新鲜度（`ads_get_data_health` / `ads_get_sync_status`）
- 按近 7 天 vs 近 30 天对比花费、销售额、ACOS、CPC、CVR
- 定位异常活动 / 广告组 / 搜索词 / 投放，写清因果
- 生成出价、预算、否定、结构变更的预览（`ads_prepare_changes`）
- 输出三句话结论 + 按优先级排序的动作清单（含预计省钱/增量）

## 本技能专项要点

- 出价建议同时给出「激进 / 稳健 / 防守」三档，默认采用稳健。
- Placement（Top of Search / Product Pages）单独看，不和关键词出价混改。

## 步骤

按下面顺序执行；每一步结束先汇报再往下（写操作必须停在预览）。

1. 先确认广告同步是新鲜的，再读近 7 天和近 30 天。 建议先调 `ads_get_bid_recommendations`。
2. 只挑变化最大的两三个活动或搜索词，写清原因。
3. 改出价、否定或预算时生成预览，放进审批。 变更类调用 `ads_prepare_changes` / 对应 prepare 工具生成预览。
4. 用三句话结论和按优先级排的动作收尾。

### 流程补充（分类手册）

- 先拉实体与健康状态，确认不是同步延迟造成的假警报。
- 用统一口径：同一时区、同一币种、是否含 SB/SD。
- 只处理变化最大或浪费最大的 Top 3–5，避免一次改太多。
- 否定前检查该词是否在其他活动出单；能出单的不要否。
- 出价调整写明当前出价、建议出价、依据（目标 ACOS / 破局 ACOS）。

## 相关工具

- `ads_get_bid_recommendations` — Amazon's own SUGGESTED BIDS (建议竞价) with ranges for keywords or auto-targeting themes — the number Seller Central shows, LIVE and free. Two modes: pass asins (up to 10, comma list) to get bids for a NEW ad group before anything is created (use when building campaigns with ads_prepare_changes), or pass campaign_id + ad_group_id for an existing one. keywords is a comma list (up to 50) scored at match
- `ads_prepare_changes` — STEP 1 of changing ads yourself: validate a list of changes you authored and get a one-time write plan. changes_json is a JSON array; each item has a 'kind' plus its fields. Creating (Sponsored Products and Sponsored Display; pass family='sd' for SD): create_campaign, create_ad_group, create_product_ad, create_keyword (SP only — SD has no keywords; match_type BROAD/PHRASE/EXACT, default EXACT), cr
- `ads_list_recommendations` — Latest ads optimization recommendations (negatives, bid changes, budget reviews, harvest opportunities) with evidence. Filter by handled status.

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

- `ads_get_bid_recommendations` — Amazon's own SUGGESTED BIDS (建议竞价) with ranges for keywords or auto-targeting themes — the number Seller Central shows, LIVE and free. Two modes: pass asins (up to 10, comma list) to get bids for a NEW ad group before anything is created (use when building campaigns with ads_prepare_changes), or pass campaign_id + ad_group_id for an existing one. keywords is a comma list (up to 50) scored at match_type BROAD/PHRASE/EXACT; set auto_targeting=true to also get the four auto themes (CLOSE_MATCH etc.). Returns suggested/range per expression. Free live Amazon Ads read.
  - 类别：只读
  - 参数：
    - `ad_group_id`（可选）
    - `asins`（可选）
    - `auto_targeting`（可选）
    - `campaign_id`（可选）
    - `keywords`（可选）
    - `match_type`（可选）
    - `store_scope`（必填）：which store this call targets — an id from meta_list_stores. This tool takes an ads_profile id. Omit only when…
    - `strategy`（可选）
- `ads_prepare_changes` — STEP 1 of changing ads yourself: validate a list of changes you authored and get a one-time write plan. changes_json is a JSON array; each item has a 'kind' plus its fields. Creating (Sponsored Products and Sponsored Display; pass family='sd' for SD): create_campaign, create_ad_group, create_product_ad, create_keyword (SP only — SD has no keywords; match_type BROAD/PHRASE/EXACT, default EXACT), create_target (SP takes asin; SD takes expression_json for product/views/audience targeting) — link them in one batch with 'ref' on a parent and 'campaign_ref'/'ad_group_ref' on children, in any order. Sponsored Brands cannot be created here (brand registry plus moderated creative). Changing (SP, and SB/SD for budget and state): set_bid, set_budget, set_placement, set_campaign_state, set_ad_group_state, set_keyword_state; pass family='sb'|'sd' for those campaigns. Negatives: add_negative_keyword (campaign_id, keyword_text, match_type EXACT|PHRASE default EXACT) and add_negative_target (campaign_id, asin). SP: with ad_group_id = ad-group level, without = campaign level. SB (family='sb'): both, ad_group_id required. SD (family='sd'): add_negative_target only, ad_group_id required — SD has no keywords, so no negative keywords. State is ENABLED or PAUSED — archiving is not offered because Amazon cannot undo it. New campaigns are created PAUSED unless you pass state explicitly. Max 50 changes. Nothing is written; you get the parsed plan back to show the seller. Free.
  - 类别：只读
  - 参数：
    - `changes_json`（必填）
    - `store_scope`（必填）：which store this call targets — an id from meta_list_stores. This tool takes an ads_profile id. Omit only when…
- `ads_list_recommendations` — Latest ads optimization recommendations (negatives, bid changes, budget reviews, harvest opportunities) with evidence. Filter by handled status.
  - 类别：只读
  - 参数：
    - `limit`（可选）
    - `status`（可选）
    - `store_scope`（必填）：which store this call targets — an id from meta_list_stores. This tool takes an ads_profile id. Omit only when…

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
