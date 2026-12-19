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

1. 先确认广告同步新鲜，再用 `ads_keyword_performance` 拉全店分桶摘要（可投放链路/有报表/有花费/有曝光零点击/无报表各多少），不要用 `ads_list_entities` 的 200 条样本当全量。
2. 按 bucket 分页取候选：有花费词全量进规则评估；有曝光零点击仅取低曝光可试探池；无报表词只做结构评审不逐词提价。
3. 只挑规则命中的行动项（通常 Top 3–5 或单批 ≤500 行），写清当前出价、建议出价与依据。
4. 改出价、否定或预算时先生成预览（`ads_prepare_changes` / `ads_update_keywords` prepare），运营确认后再 confirm。

## 本店执行增强：四项标签 + 销售利润 + 库存 + 广告 → 竞价调整 → 后台更新

> 面向 AEC ERP 的 lili MCP：只在只读数据充分时给出针对性竞价调整；缺数据如实标 `NEEDS_DATA`/`NEEDS_REVIEW`，不臆造。写操作必须经 prepare→运营确认→confirm。

### 1. 先定位店铺与本地产品

- `meta_list_stores` → 取 `profileid` 作为 `store_scope`，`groupid` 原样复制整串（超过 JS 安全整数的 ID 是字符串，不要改写/截断/转数字）。
- `erp__product_local_list` / `erp__product_local_detail` → 本地产品主档，`sku` 即 ASIN；记录目标产品的 ASIN、SKU、名称。

### 2. 拉四项经营标签（A 生命周期 / B 库存健康 / C 经营策略 / F 经营目标）

- 调 `erp__strategy_tags`，本地产品传 `asin=<本地产品SKU/ASIN>`，可加 `marketplaceid` 精确到站点；返回每维的 `dimension`、`tagCode`、`source`、`locked`。
- 若按子SKU(msku)查询则传 `sku=<msku>`；标签按「子SKU + 站点」存储。`locked=true` 的人工标签优先级最高，不得推翻。
- 某维无记录或 `NEEDS_DATA` → 该维标记 `NEEDS_DATA`，不补零、不猜测。

### 3. 拉销售利润

- 店铺级：`finance_get_balances`（服务端已注入店铺 groupid）或 `erp__settlement_profit`（传 `groupid`/`marketplaceid`/`fromDate`/`endDate`）。
- 单品级：`erp__profit_fact_list`（必填 `groupid`、`begin`、`end`；`dim=asin` 或 `sku`，`search=<ASIN/SKU>`）返回销售额、费用、利润等；用于判断该产品的利润底线与广告可承受空间。
- 区间缺失/结果为空 → 标注数据缺失，不编造利润率。

### 4. 拉库存

- `restock_query_plan`（`query=<ASIN>`）→ 得到 msku/sku/asin、FBA 可售/在途、`cover_days`、`suggest_qty`、`stockout_status`。
- 需要更细库存：`erp__product_inventory`（`groupid`、`marketplaceid`、`sku=<msku>`）或 `erp__strategy_health`（`sku=<msku>`，可加 `marketplaceid`）。
- 注意：本地产品 SKU 是 ASIN，而库存/健康表按子SKU(msku) 存储，需先用 `restock_query_plan` 取 msku。

### 5. 拉广告数据（先分层，再取候选；禁止拿 200 条样本当全量）

- 同步健康：`ads_get_connection_status` / `meta_list_stores` → `store_scope`（profileid）；`ads_get_data_health` 看最近报表同步时间/失败数，先排除同步延迟造成的假警报。
- **全店分桶（必做第一步）**：调 `ads_keyword_performance`（`store_scope`，`days=30` 默认，可调 1~180）。返回 `summary`：
  - `keywords_total` / `keywords_by_state`（enabled/paused/archived）
  - `active_chain_total`（关键词、广告组、活动均为 enabled 的 SP 关键词）
  - `reported_in_window`（窗口内有报表） / `has_cost`（有花费） / `zero_click`（有曝光零点击）
  - `no_report_in_window`（窗口内无报表行） / `never_reported_full_history`（全报表历史无记录）
  - `report_window`（报表实际覆盖的日期范围）
  这些数是本次处理范围的唯一依据，不得把实体工具的前 200 条当作全量。
- **按 bucket 分页取候选**（`page_size` ≤200，`page` 翻页，`sort_by` 默认 cost）：
  - `bucket=has_cost`：核心调价池，按 `cost` 降序取全量/分页；
  - `bucket=zero_click` 配 `min_impressions=30`（强信号用 `min_impressions=100`）：低曝光可试探池；
  - `bucket=no_report`：只用于规模核查与结构评审，**不进入逐词调价表**；
  - 可加 `asin=<ASIN>` 只看该产品所在广告组的关键词。
- 实体补充：`ads_list_entities` 硬上限 200 条、无排序、不代表全量，只用于补 `adGroupId ↔ asin` 映射（`sp_product_ads`）和活动/广告组名称（`sp_campaigns`、`sp_ad_groups`）。
- 竞价建议：`ads_get_bid_recommendations` 单次最多 200 个 `keyword_ids`（逐词 2 条 SQL），只对筛选后的少量候选使用；无报表行的词返回 `insufficient_data`，不按无曝光处理。
- 核对明细：`erp__ads_keyword_list`（`groupid`、`profileid`、`fromDate`、`endDate`、`campaignType=SP`，分页 `current`/`size`，size≤200）已修好分页，但 10 万级词不要逐页扫；`erp__ads_campaign_summary` 看活动/店铺层级汇总。
- 先排除同步延迟造成的假警报，再用同一日期区间/币种对比。

#### 数据分层口径与硬性上限

| 分层 | 判定（近 30 天，可投放链路内） | 是否逐词调价 | 单次量级与上限 |
|---|---|---|---|
| 有花费 | `cost > 0`（`bucket=has_cost`） | 是，按规则全量评估 | 全量有花费词出表（US 店铺约 1,500 条），执行按 50 条/批，上传表每批 ≤300~500 行 |
| 有曝光零点击 | `impressions > 0 且 clicks = 0`（`bucket=zero_click`） | 仅做小幅提价试探（≤10%） | 仅取 `min_impressions=30`（优先 ≥100）的候选；每店每次 ≤200~500 条，试 7 天后复核 |
| 窗口无报表（“无曝光”） | `report_days = 0`（`bucket=no_report`） | **否**，不按“无曝光提价 10%”批量调 | 只做结构评审；若要试价，每 ASIN 挑 3~5 个高相关词，全店每周 ≤500 条 |
| 暂停/归档 | 关键词、广告组或活动非 enabled，`paused`/`archived` | 否 | 0；不进入调价表 |

> **无报表行 ≠ 无曝光**：可能是新加词尚未起量，也可能是长期长尾词从未被触发。禁止把 `no_report` 词批量套用“无曝光提价”规则。一次性“全量 10 万行大表”不合理：多数行无依据，且批量执行是逐行串行调用亚马逊 API，耗时与失败风险不可控。

### 6. 结合四项标签与利润/库存做针对性竞价规则

1. **库存红线优先**：B=`B_OUT_OF_STOCK`/`B_LOW` 或库存健康=马上断货/不足 → 禁止提价/扩量；只允许降低低效词出价或暂停高花费无转化词。
2. **清仓/衰退只降不升**：C=`C_CLEAR`/`C_DECLINE_REVIEW`/`C_CONTROL` 或 F=`F_CLEARANCE` 或 A=`A_DECLINE` → 仅降价或维持，不提价。
3. **新品保护**：A=`A_NEW` → 控预算测词，不追 ROAS；小幅调整且单次幅度≤10%；数据不足不调。
4. **利润底线**：单品利润为负或低于经营主档 `minProfit`/目标利润率 → 只降不升；缺利润数据不出具提价建议。
5. **效率规则**：ACOS 明显高于目标/盈亏平衡或有花费无归因转化 → 降价 15%~20%；点击多但 CVR 低 → 降价 10%~15%；有转化且 ACOS 健康且库存合适/冗余 → 维持或小幅提价（≤10%）。
6. **低曝光试探（谨慎）**：只对 `bucket=zero_click` 且 30 天曝光 ≥30（强信号 ≥100）、A=新品/成长期、B=健康/冗余、非清仓/衰退、利润允许的词做 ≤10% 提价试点，标注低置信度，7 天后复核曝光变化；`no_report` 词不在此列。
7. 每条调整必须写明当前出价、建议出价、依据（四项标签 + 库存档 + 利润 + 曝光/点击/花费/ACOS/CVR 数据）与置信度；三态区分 `可执行草稿`/`需人工审核`/`禁止操作`。只输出规则命中的行动项，避免一次改太多。

### 7. 输出结构化竞价调整并传到后台更新广告

先输出给运营确认的清单：**分桶摘要**（总量与各层数量）+ **规则命中行动表**（每条含 keyword_id、keyword_text、ad_group_id、campaign_id、sku/asin、current_bid、suggested_bid、action、四项标签、理由、置信度）。表格模板列：对象类型 / ProfileID / Marketplace / CampaignID / Campaign名称 / AdGroupID / AdGroup名称 / KeywordID / 关键词 / 匹配类型 / 操作 / 目标状态 / 目标竞价 / 备注（依据）。**只输出命中规则的行，不导出全量关键词**；单份上传表建议 ≤500 行，超出按规则优先级拆批。

确认后：

1. （可选）`ads_prepare_changes` 用 `changes_json` 做只读校验预览。
2. 调 `ads_update_keywords`，`phase=prepare`，传 `store_scope`、`campaign_type=SP/SB`、`changes_json`（JSON 数组，如 `[{"keyword_id":"123","bid":"0.45"}]`，**单次≤50条**）。服务端会校验关键词属于该店铺并返回每条 `before_bid → after_bid` 预览与 `plan_id`/`confirm_phrase`，此时**不写入**。超过 50 条拆成多批 prepare→confirm。
3. 只有运营明确确认预览后，才调 `ads_update_keywords`，`phase=confirm`，原样回传 `plan_id` 与 `confirm_phrase` 才真正写入亚马逊并回写本地库；不得由模型自行 confirm。
4. 批量中心上传表执行同样是**逐行串行调用**亚马逊接口，单任务行数大时耗时长、易触发限流；按批执行并在两批之间复核失败原因。
5. 失败如实回显原因；不伪造成功。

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

## 本店数据/写工具补充（经 `lili` MCP server）

- `meta_list_stores` — 店铺 + store_scope(profileid) + groupid（原样字符串）。
- `erp__product_local_list` / `erp__product_local_detail` — 本地产品（sku 即 ASIN）。
- `erp__strategy_tags` — 四项经营标签（A/B/C/F）；本地产品传 `asin`，子SKU 传 `sku`，可选 `marketplaceid`。
- `erp__profit_fact_list` — 销售利润列表（按 asin/sku/msku/shop 聚合，需 groupid+begin+end）。
- `restock_query_plan` — 按 ASIN 查库存/补货（返回 msku、FBA 可售/在途、cover_days、库存状态）。
- `ads_list_entities` — 广告实体（caps at 200 rows, no ORDER BY, not full dataset）：仅补实体/ASIN 映射，不当全量。
- `ads_keyword_performance` — 近 N 天 SP 关键词报表聚合与分桶筛选（全量可投放链路，分页 ≤200）：必做第一步，返回 summary + 按 bucket(has_cost/zero_click/no_report/all) 的候选行。
- `ads_get_bid_recommendations` — 基于真实报表的竞价建议（单次≤200 个 keyword_ids，缺报表标 insufficient_data）。
- `ads_prepare_changes` / `ads_update_keywords` — 只读校验预览与关键词竞价更新（写工具单次≤50 条，必须 prepare→confirm）。
