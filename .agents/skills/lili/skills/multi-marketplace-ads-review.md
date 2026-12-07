---
name: multi-marketplace-ads-review
description: "用比率而不是金额比较各站点广告，币种分开列。 Compare marketplaces with ratios, and keep currencies in separate columns. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"report","brand":"粒粒"}}
---

# 多站点广告复盘 / Multi-marketplace ads review

## 这个技能做什么

用比率而不是金额比较各站点广告，币种分开列。

Compare marketplaces with ratios, and keep currencies in separate columns.

本手册是粒粒lili 离线/Codex 镜像。在线优先 `meta_load_skill`（slug=`multi-marketplace-ads-review`）拉服务端最新版；工具一律经 MCP server `lili` 调用。

## 什么时候用

处理「多站点广告复盘」或用户提到 Multi-marketplace ads review / `multi-marketplace-ads-review` 相关诉求时加载。也适用于 12 条粒粒工作流里点名本技能的步骤。

## 能力要点

- 统一口径：时间范围、币种、是否剔除异常订单
- 销售 / 流量 / 广告 / 库存 / 费用多模块对照上周或上月
- 三句话结论 + 按优先级的动作清单
- 输出 HTML 报告便于周会宣讲

## 本技能专项要点

- （按本技能摘要与步骤执行，遇缺口再查相邻技能）

## 步骤

按下面顺序执行；每一步结束先汇报再往下（写操作必须停在预览）。

1. 先统一口径：时间范围、币种、是否剔除异常订单。 建议先调 `meta_list_stores`。
2. 先给关键数字，再和上一周期对比。
3. 不同币种不要相加。
4. 收尾写下一周期的三件要事。

### 流程补充（分类手册）

- 先对齐「看哪个店、哪段时间」。
- 每个模块只留 Top 风险与 Top 机会，避免流水账。
- 动作写明负责人角色（广告/库存/定价）与本周盯的指标。

## 相关工具

- `meta_list_stores` — All stores connected to this account, with the store_scope id to pass to other tools: Amazon Ads profiles (for ads_* tools) and the Amazon store connection (for restock_* tools). Each Amazon store's label is its store name — use it when confirming with the seller which store they mean.
- `ads_list_entities` — Live Amazon Ads entities straight from the Ads API — the current bids, budgets, states and settings the daily report sync does not carry. Covers Sponsored Products, Sponsored Display AND Sponsored Brands: entity_type one of sp_campaigns, sp_ad_groups, sp_product_ads, sp_keywords, sp_targets, sp_negative_keywords, sp_campaign_negative_keywords, sp_negative_targets, sp_campaign_negative_targets, sd_
- `ads_get_data_health` — Data health for an ads profile: is the synced report data fresh, complete and trustworthy enough to act on.

## 输出格式

- HTML 报告
- 动作清单（负责人 + 指标）
- 需后台人工确认的开放问题

默认收尾：
1. 三句话结论（发生了什么 / 原因 / 这周先做什么）
2. 按优先级排序的动作清单（预估影响 + 负责人角色）
3. 需要运营去卖家后台确认的开放问题

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `meta_list_stores` — All stores connected to this account, with the store_scope id to pass to other tools: Amazon Ads profiles (for ads_* tools) and the Amazon store connection (for restock_* tools). Each Amazon store's label is its store name — use it when confirming with the seller which store they mean.（无入参）
- `ads_list_entities` — Live Amazon Ads entities straight from the Ads API — the current bids, budgets, states and settings the daily report sync does not carry. Covers Sponsored Products, Sponsored Display AND Sponsored Brands: entity_type one of sp_campaigns, sp_ad_groups, sp_product_ads, sp_keywords, sp_targets, sp_negative_keywords, sp_campaign_negative_keywords, sp_negative_targets, sp_campaign_negative_targets, sd_campaigns, sd_ad_groups, sd_product_ads, sd_targets, sd_negative_targets, sb_campaigns, sb_ad_groups, sb_ads, sb_keywords, sb_negative_keywords. Narrow with campaign_id / ad_group_id and page with cursor (feed back the next_cursor you got) — a real account has thousands of targets, so hunting for one keywordId/targetId in an unfiltered first page will not find it. Historical metrics belong in data_query, not here.
  - 类别：只读
  - 参数：
    - `ad_group_id`（可选）
    - `campaign_id`（可选）
    - `cursor`（可选）
    - `entity_type`（必填）
    - `limit`（可选）
    - `store_scope`（必填）：which store this call targets — an id from meta_list_stores. This tool takes an ads_profile id. Omit only when…
- `ads_get_data_health` — Data health for an ads profile: is the synced report data fresh, complete and trustworthy enough to act on.
  - 类别：只读
  - 参数：
    - `store_scope`（必填）：which store this call targets — an id from meta_list_stores. This tool takes an ads_profile id. Omit only when…

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
