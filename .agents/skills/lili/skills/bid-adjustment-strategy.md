---
name: bid-adjustment-strategy
description: "列出该降和该加的投放，写明当前出价和建议出价。 List targets to lower or raise, with current and suggested bids. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"ads","brand":"粒粒"}}
---

# 出价调整策略 / Bid adjustment strategy

## 这个技能做什么

列出该降和该加的投放，写明当前出价和建议出价。

List targets to lower or raise, with current and suggested bids.

在粒粒 lili + 本店 ERP 场景下，本技能把「全店广告分层取数 → 四项经营标签(A/B/C/F) + 销售利润 + 库存 + 广告表现 → 规则矩阵 → 竞价调整清单 → 批量上传表 / 写闸门更新」串成一条可审计的链路：只对有证据的行调价，每条写明依据、幅度与置信度，写入必须经预览和运营确认。

本手册是粒粒lili 离线/Codex 镜像。在线优先 `meta_load_skill`（slug=`bid-adjustment-strategy`）拉服务端最新版；工具一律经 MCP server `lili` 调用。

## 什么时候用

处理「出价调整策略」「调价」「该降该加的投放」「生成广告调价上传表」或用户提到 Bid adjustment strategy / `bid-adjustment-strategy` 相关诉求时加载。也适用于 12 条粒粒工作流里点名本技能的步骤（如 W02 广告止血、W01 周一经营例会）。

## 能力要点

- 核对广告同步新鲜度（`ads_get_data_health` / `ads_get_sync_status`），先排除同步延迟造成的假警报
- 全店分层取数，不拿样本当全量：`ads_keyword_performance` 摘要 → 按分桶取候选 → 逐批规则评估
- 按近 7 天 vs 近 30 天对比花费、销售额、ACOS、CPC、CVR；统一时区、币种与是否含 SB/SD
- 关联本地产品 ASIN 的四项经营标签（A 生命周期 / B 库存健康 / C 经营策略 / F 经营目标）、单品销售利润与库存补货状态
- 用规则矩阵 + 冲突裁决生成「该降 / 该加 / 维持 / 待人工」清单，写明当前出价、建议出价、依据与置信度
- 输出批量上传表（仅规则命中行）；真实写入走 `ads_update_keywords` prepare→运营确认→confirm，或广告批量中心
- 执行后 7 天复核，定义回滚条件；输出三句话结论 + 按优先级排序的动作清单（含预计省钱/增量）

## 本技能专项要点

- **三档报价**：每条建议同时给出「激进 / 稳健 / 防守」三档出价，**默认采用稳健档**；上传表和写闸门只写默认档的 bid，其余档写在备注供运营切换。
- **Placement 单独看**（Top of Search / Product Pages），不和关键词出价混改；本技能只调关键词/投放出价，改预算、否定、结构变更走相邻技能或对应 prepare 工具。
- **有依据才调**：确定性规则优先；缺利润/库存/标签/报表任一项关键证据时降级为「需人工审核」或 `NEEDS_DATA`，不臆造、不补零。
- **禁提优先级高于一切**：库存红线、清仓/衰退、利润底线一旦命中，禁止任何提价（含三档里的激进档）。
- **不追求一次改很多**：只输出规则命中的行动项，Top 3–5 优先，批量按批拆分并设上限；一次调价的幅度、行数、批次都可回滚。
- **不越权写入**：任何写操作停在预览；不得由模型自行 confirm；失败如实回显。

## Usage Examples

```text
用 bid-adjustment-strategy 看一下 US 店铺近 30 天哪些广告词该降价、哪些该小幅加价，写明当前出价和建议出价。
```

```text
结合四项经营标签、单品利润和库存，给有花费的关键词出一份调价清单和批量上传表，先不要写入。
```

```text
上周调过的那批词到期了，按新数据复核一次，给出维持 / 回调 / 回滚建议。
```

```text
把这份调价表通过 MCP 传到后台更新广告，先生成预览给我确认。
```

## 输入与证据门禁

开始前必须确认，并在报告中写明：

- **店铺与站点**：`store_scope`（profileid）、`groupid`、marketplace、币种；多店场景先确认店铺，禁止串店调价。
- **ID 原样**：超过 JS 安全整数的 ID（profileid / groupid / keywordId / adGroupId / campaignId）是字符串，原样复制，不改写、不截断、不转数字。
- **分析窗口**：默认近 30 天（效率判断）+ 近 7 天（近期变化）；报告里写出报表实际覆盖的日期范围（`report_window`）。
- **数据健康**：`ads_get_data_health` / `ads_get_sync_status` 确认最近一次同步时间与失败情况。

证据分级（每个关键输入都要标）：

| 级别 | 含义 | 处理 |
|---|---|---|
| Confirmed | 工具返回的真实已落库数据 | 可用于规则判定 |
| Needs review | 数据存在但样本不足/互相矛盾（如点击 <5、曝光 <30、仅 7 天数据） | 不自动调，标「需人工审核」 |
| Missing / NEEDS_DATA | 该维无记录、接口为空或参数不匹配 | 标记缺失，不猜测、不补零；禁止据此出具提价建议 |

硬性禁止：

- 不把 `ads_list_entities` 的前 200 条样本当全量；不用被截断的数据下全店结论。
- 不把「窗口内无报表行」等同「无曝光」，更不据此批量套用「无曝光提价 10%」。
- 不同币种不相加；不同时间窗口/口径不混算；不把广告销售额等同总销售额。
- 标签按「子 SKU + 站点」存储，本地产品 `sku` 是 ASIN 时用 `asin` 查询；查不到就标缺失，不拿别的站点/别的产品顶替。

## 步骤

按下面顺序执行；每一步结束先汇报再往下（写操作必须停在预览）。

### 1. 定位店铺、站点与本地产品

- `meta_list_stores` → `profileid`（作为 `store_scope`）、`groupid`、店铺名、站点；`ads_get_connection_status` 确认广告授权状态。
- `erp__product_local_list` / `erp__product_local_detail` → 本地产品主档：`sku` 即 ASIN，记录目标产品的 ASIN、SKU、名称。注意该工具参数按 schema 为字符串（如 `"size":"50"`），传数字会 `INVALID_TOOL_ARGUMENTS`。
- 若用户只给了 ASIN/SKU，先定位到产品和所属店铺；跨店同名产品不混用。

### 2. 核对数据新鲜度与口径

- `ads_get_data_health` / `ads_get_sync_status`：报表最近同步时间、失败任务、覆盖日期；同步明显滞后时先说明，避免把延迟当“没曝光/没转化”。
- 统一口径：时区（站点时区 vs UTC）、币种、是否含 SB/SD；本技能默认 SP 关键词（`campaign_type=SP`），SB 关键词走同一写工具但需单独说明。

### 3. 拉广告数据：先全店分层，再取候选

- **必做第一步：全店分桶摘要**。调 `ads_keyword_performance`（`store_scope`，`days=30` 默认，可调 1~180）。返回 `summary`：
  - `keywords_total` / `keywords_by_state`（enabled/paused/archived）
  - `active_chain_total`（关键词、广告组、活动均为 enabled 的 SP 关键词）
  - `reported_in_window`（窗口内有报表） / `has_cost`（有花费） / `zero_click`（有曝光零点击）
  - `no_report_in_window`（窗口内无报表行） / `never_reported_full_history`（全报表历史无记录）
  - `report_window`（报表实际覆盖的日期范围）
  这些数是本次处理范围的唯一依据，不得把实体工具的前 200 条当作全量。
- **按 bucket 分页取候选**（`page_size` ≤200，`page` 翻页，`sort_by` 默认 cost，可加 `asin=<ASIN>`）：
  - `bucket=has_cost`：核心调价池，按 `cost` 降序分页取全量评估；
  - `bucket=zero_click` 配 `min_impressions=30`（强信号用 `min_impressions=100`）：低曝光可试探池；
  - `bucket=no_report`：只用于规模核查与结构评审，**不进入逐词调价表**；
  - 每行附 `acos`、`cvr`、`cost`、`impressions`、`clicks`、`conversions`、`sales` 与当前 `bid`。
- 实体补充：`ads_list_entities`（硬上限 200 条、无排序、不代表全量）只用于补 `adGroupId ↔ asin` 映射（`sp_product_ads`）和活动/广告组名称（`sp_campaigns`、`sp_ad_groups`）；`limit` 需传整数。
- 竞价建议：`ads_get_bid_recommendations` 单次最多 200 个 `keyword_ids`（逐词 2 条 SQL），只对筛选后的少量候选使用；无报表行的词返回 `insufficient_data`，不按无曝光处理，其 `suggested_bid` 只作参考不直接采纳。
- 明细核对：`erp__ads_keyword_list`（`groupid`、`profileid`、`fromDate`、`endDate`、`campaignType=SP`，分页 `current`/`size`，`size≤200`）已修好分页，但 10 万级词不要逐页扫；`erp__ads_campaign_summary` 看活动/店铺层级汇总。

#### 数据分层口径与硬性上限

| 分层 | 判定（近 30 天，可投放链路内） | 是否逐词调价 | 单次量级与上限 |
|---|---|---|---|
| 有花费 | `cost > 0`（`bucket=has_cost`） | 是，按规则全量评估 | 全量有花费词出表（US 店铺约 1,500 条），执行按 50 条/批，上传表每批 ≤300~500 行 |
| 有曝光零点击 | `impressions > 0 且 clicks = 0`（`bucket=zero_click`） | 仅做小幅提价试探（≤10%） | 仅取 `min_impressions=30`（优先 ≥100）的候选；每店每次 ≤200~500 条，试 7 天后复核 |
| 窗口无报表（“无曝光”） | `report_days = 0`（`bucket=no_report`） | **否**，不按“无曝光提价 10%”批量调 | 只做结构评审；若要试价，每 ASIN 挑 3~5 个高相关词，全店每周 ≤500 条 |
| 暂停/归档 | 关键词、广告组或活动非 enabled，`paused`/`archived` | 否 | 0；不进入调价表 |

> **无报表行 ≠ 无曝光**：可能是新加词尚未起量，也可能是长期长尾词从未被触发。禁止把 `no_report` 词批量套用“无曝光提价”规则。一次性“全量 10 万行大表”不合理：多数行无依据，且批量执行是逐行串行调用亚马逊 API，耗时与失败风险不可控。

### 4. 关联四项经营标签、销售利润与库存

对每个候选关键词，经 `adGroupId → sp_product_ads → asin` 找到对应产品（一个广告组可能挂多个 ASIN，需列出并按下述规则取最严约束），读取：

1. **四项标签**（`erp__strategy_tags`）：
   - 本地产品传 `asin=<ASIN>`（可加 `marketplaceid` 精确站点），或 `sku=<msku>`；也可按 `dimension` 单查。
   - 返回 A（生命周期：A_NEW/A_GROWTH/A_MATURE/A_DECLINE）、B（库存健康：B_OUT_OF_STOCK/B_LOW/B_HEALTHY/B_OVERSTOCK）、C（经营策略：C_NEW_PROTECT/C_NEW_ACCELERATE/C_NEW_TEST/C_DECLINE_REVIEW/C_CONTROL/C_DEFEND/C_CLEAR/C_BALANCE）、F（经营目标：F_GROWTH/F_PROFIT/F_CLEARANCE/F_HOLD）。
   - `locked=true` 的人工标签优先级最高，不得推翻；某维无记录或 `NEEDS_DATA` → 该维标 `NEEDS_DATA`，不补零、不猜测。
2. **销售利润**：
   - 单品级：`erp__profit_fact_list`（必填 `groupid`、`begin`、`end`；`dim=asin` 或 `sku`，`search=<ASIN/SKU>`，可加 `marketplaceid`），取售价、Amazon 佣金、广告费、仓储费、采购成本、销量等，推算单品利润/利润率。
   - 店铺级：`finance_get_balances`（服务端已注入店铺 groupid）或 `erp__settlement_profit`（`groupid`、`marketplaceid`、`fromDate`、`endDate`）。
   - 经营主档（`product_strategy_profile`）有 `minProfit`/目标利润率时以其为底线；区间缺失或结果为空 → 标缺失，不编造利润率，不出具提价建议。
3. **库存**：
   - `restock_query_plan`（`query=<ASIN>`）→ msku/sku/asin、FBA 可售/在途、`cover_days`、`suggest_qty`、`stockout_status`。
   - 更细：`erp__product_inventory`（`groupid`、`marketplaceid`、`sku=<msku>`）或 `erp__strategy_health`（`sku=<msku>`，可加 `marketplaceid`）。
   - 注意：本地产品 SKU 是 ASIN，而库存/健康表按子 SKU(msku) 存储，先用 `restock_query_plan` 取 msku。

### 5. 指标口径与规则矩阵

#### 指标口径

- `ACOS = cost / sales`（sales 为广告归因销售额，sales=0 且有花费视为 ACOS 无穷/无转化）
- `CVR = conversions / clicks`；`CPC = cost / clicks`
- **破局 ACOS** = 单品毛利 / 售价（毛利 = 售价 - 成本 - 佣金 - 履约/仓储等变动费用，参考 `acos-spike-triage` 定义）
- **目标 ACOS**：优先用经营主档/店铺目标；缺失时取 `破局 ACOS × 75%`（新品期可放宽到 100%，但不得高于破局 ACOS）
- **可承受 CPC**（提价上限参考）= `客单价 × CVR × 目标 ACOS`；CVR 缺失用广告组均值，仍缺则不提价

#### 规则矩阵（优先级从高到低，命中多条时按裁决规则合并）

| 优先级 | 规则 | 触发条件（近 30 天、可投放链路内） | 动作（稳健档默认） | 幅度上限 | 置信度 |
|---|---|---|---|---|---|
| P0 | 库存红线 | B=`B_OUT_OF_STOCK`/`B_LOW`，或 `stockout_status` 断货/紧急，或 `cover_days` 低于补货周期 | **禁止提价**；有花费无转化降 20% 或标待暂停 | 只降不升 | 高 |
| P1 | 清仓/衰退只降不升 | C=`C_CLEAR`/`C_DECLINE_REVIEW`/`C_CONTROL`，或 F=`F_CLEARANCE`，或 A=`A_DECLINE` | **只降不升**；命中效率规则时取更严降幅 | 只降不升 | 高 |
| P2 | 利润底线 | 单品利润 < 0，或利润率低于经营主档 `minProfit`/目标利润率，或 F=`F_PROFIT` 未达标 | **只降不升**；ACOS 高于目标时降 15% | 只降不升 | 高 |
| P3 | 新品保护 | A=`A_NEW`（或 C 为 `C_NEW_*`） | 控预算测词，不追 ROAS；小幅调整 | 单次 ≤10%；无 30 天数据不调 | 中 |
| P4 | 效率：高 ACOS 或只花不出单 | ACOS > 目标×1.5，或 有花费无转化且点击 ≥5 | 降 20% | 20%（激进 25% / 防守 15%） | 高 |
| P4 | 效率：ACOS 偏高 | 目标×1.2 < ACOS ≤ 目标×1.5 | 降 15% | 15% | 中高 |
| P4 | 效率：多点击低转化 | 点击 ≥20 且 CVR <2% | 降 15% | 15% | 中 |
| P4 | 健康可提价 | 有转化、ACOS ≤ 目标×0.8、B 健康/冗余、利润达标、非 P0~P2 | 维持或小幅提价（稳健 5%，激进 10%） | ≤10%，且不超过可承受 CPC | 中高 |
| P4 | 健康维持 | 有转化、目标×0.8 < ACOS ≤ 目标×1.2 | 维持（不调） | — | 高 |
| P5 | 低曝光试探 | `bucket=zero_click` 且 30 天曝光 ≥30（强信号 ≥100）、A 新品/成长期、B 健康/冗余、非清仓/衰退、利润允许 | 小幅提价试点（稳健 5%） | ≤10%，不超过可承受 CPC | 低（7 天后复核） |
| P6 | 不动 | 暂停/归档/不可投放链路；`no_report` 窗口无报表词；点击 <2 的有花费词；样本不足 | 不调（结构评审/观察） | — | — |

补充门槛：
- 点击 <5 时不单独判定 CVR 优劣；曝光 <30 不做效率结论；上架/调价 7 天内的新词默认观察，不自动调。
- 降幅不低于合理出价下限（保持 bid > 0，保留 2 位小数）；提价不得突破可承受 CPC。

#### 三档与裁决规则

| 档位 | 适用场景 | 提价 | 降价 | 说明 |
|---|---|---|---|---|
| 稳健（默认） | 常规周度调整 | 5%（或规则给定） | 按规则矩阵 | 默认采用；上传表/写闸门写这一档 |
| 激进 | 高置信强信号、大促备货充足、新品冲量 | 最多 10%，且 ≤可承受 CPC | 按规则上限（最高 25%） | 需运营显式选择；不得突破 P0~P2 禁提 |
| 防守 | 库存红线、清仓/衰退、利润未达标、数据不稳 | 0（不升） | 按规则上限或更严 | 只降不升 |

裁决：
1. 优先级高者胜；P0/P1/P2 的“禁提”覆盖任何提价规则；多条降价同时命中时取最严（最大）降幅，但封顶 25%。
2. 同一 `keyword_id` 只输出一条；同一广告组挂多个 ASIN 时取最严标签与库存约束。
3. 命中规则但缺关键证据（利润/库存/标签缺失）→ 降级为「需人工审核」，仍不自动提价。

### 6. 输出结构化报告与批量上传表

先给**分桶摘要**（总量与各层数量）+ **三句话结论** + **规则命中行动表** + **上传表**。只输出命中规则的行，不导出全量关键词；单份上传表建议 ≤500 行，超出按规则优先级拆批。

批量中心标准列头（仅写命中行，备注列写依据）：

`对象类型 | ProfileID | Marketplace | CampaignID | Campaign名称 | AdGroupID | AdGroup名称 | KeywordID | 关键词 | 匹配类型 | 操作 | 目标状态 | 目标竞价 | 目标预算 | 目标默认竞价 | 备注`

- `对象类型=KEYWORD`，`操作=UPDATE`，`目标竞价`填默认（稳健）档建议出价，`目标状态`留空表示不变。
- 每行 `备注` 必须包含：规则编号/名称 + 四项标签 + 库存/利润结论 + 关键广告数据（花费/点击/转化/ACOS）+ 三档中其他档位建议。

### 7. 预览、确认与写回

1. （可选）`ads_prepare_changes` 用 `changes_json` 做只读校验预览（单次≤50）。
2. 调 `ads_update_keywords`，`phase=prepare`，传 `store_scope`、`campaign_type=SP/SB`、`changes_json`（JSON 数组，如 `[{"keyword_id":"123","bid":"0.45"}]`，**单次≤50 条**）。服务端校验关键词属于该店铺并返回每条 `before_bid → after_bid` 预览与 `plan_id`/`confirm_phrase`，此时**不写入**。超过 50 条拆多批 prepare→confirm。
3. 只有运营明确确认预览后，才调 `ads_update_keywords`，`phase=confirm`，原样回传 `plan_id` 与 `confirm_phrase` 才真正写入亚马逊并回写本地库；**不得由模型自行 confirm**。
4. 批量中心上传执行同样是**逐行串行调用**亚马逊接口，单任务行数大时耗时长、易触发限流；按批执行并在两批之间复核失败原因。
5. 失败如实回显原因（如 `write_failed` / `keyword_not_found_in_profile` / 后端错误信息）；不伪造成功，不静默重试。

### 8. 执行后复核与回滚（7 天）

- 记录台账：日期、批次、`plan_id`、keyword_id、before_bid/after_bid、命中规则、复核日期。
- 复核指标（对比调价前 14/30 天基线）：曝光、点击、CPC、CVR、ACOS、花费、订单、销售额、库存/标签变化。
- 回滚条件（任一触发即回调到 before_bid，重新走 prepare→confirm）：库存转 `B_OUT_OF_STOCK` 或断货；ACOS 较基线恶化 >20% 且无转化改善；曝光/点击骤降 >50%；标签变为清仓/衰退；非新品连续 7 天零曝光。
- 首次调整后建议观察 7 天再动第二次，避免同日反复变价。

### 流程补充（分类手册）

- 先拉实体与健康状态，确认不是同步延迟造成的假警报。
- 用统一口径：同一时区、同一币种、是否含 SB/SD。
- 只处理变化最大或浪费最大的 Top 3–5，避免一次改太多。
- 否定前检查该词是否在其他活动出单；能出单的不要否。
- 出价调整写明当前出价、建议出价、依据（目标 ACOS / 破局 ACOS / 四项标签 / 库存 / 利润）。

## 输出格式

```markdown
# 广告竞价调整报告 — [店铺 / 站点]

## 1. 范围与证据
- 店铺 / profileid / groupid / Marketplace / 币种：
- 分析窗口：近 N 天（报表实际覆盖 [起] ~ [止]）
- 数据健康：最近同步 [时间]，失败任务 [数量]
- 本地产品 / ASIN / msku：
- 证据状态：Confirmed [...]｜Needs review [...]｜NEEDS_DATA [...]

## 2. 三句话结论
1. 发生了什么：
2. 为什么：
3. 这周先做什么：

## 3. 全店分桶摘要
| 分桶 | 数量 | 本次处理 |
|---|---:|---|
| 可投放链路关键词 | | 评估范围 |
| 有花费 (has_cost) | | 全量规则评估 |
| 有曝光零点击 (zero_click) | | 仅 min_impressions≥30 试探池 |
| 窗口无报表 (no_report) | | 不逐词调价，仅结构评审 |
| 暂停/归档 | | 不动 |

## 4. 规则命中调价清单
| # | 规则/优先级 | KeywordID | 关键词 | 匹配 | AdGroupID | CampaignID | ASIN | 四项标签 A/B/C/F | 库存 | 利润 | 花费 | 曝光 | 点击 | 转化 | ACOS | CVR | 当前出价 | 建议出价 | 动作 | 置信度 | 依据 |
|---|---|---|---|---|---|---|---|---|---|---|---:|---:|---:|---:|---|---:|---:|---:|---|---|---|

## 5. 批量上传表格（仅命中行，单批 ≤500）
| 对象类型 | ProfileID | Marketplace | CampaignID | Campaign名称 | AdGroupID | AdGroup名称 | KeywordID | 关键词 | 匹配类型 | 操作 | 目标状态 | 目标竞价 | 目标预算 | 目标默认竞价 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|

## 6. 审批与执行
- prepare 计划：[plan_id / confirm_phrase / 批次数]
- confirm 状态：待运营确认（模型不得自行 confirm）
- 失败处理与重试策略：

## 7. 复核计划（7 天）
- 复核指标与基线：
- 回滚阈值：

## 8. 开放问题（需运营在卖家后台确认）
-

默认收尾：
1. 三句话结论（发生了什么 / 原因 / 这周先做什么）
2. 按优先级排序的动作清单（预估影响 + 负责人角色）
3. 需要运营去卖家后台确认的开放问题
```

## 执行检查清单（Checklist）

**执行前**
- [ ] 已确认店铺/profileid/groupid/站点/币种，ID 原样未改写
- [ ] `ads_get_data_health` 已核对，窗口与 `report_window` 已写明
- [ ] `ads_keyword_performance` summary 已取，未用 200 条样本代替全量
- [ ] 候选词已映射到 ASIN，并读取四项标签、利润、库存、msku

**生成表前**
- [ ] 仅输出规则命中行；no_report/暂停/归档未进入逐词调价
- [ ] 每条有规则编号、四项标签、库存、利润、广告数据依据与置信度
- [ ] 幅度、方向符合三档与冲突裁决（P0~P2 禁提已生效）
- [ ] 提价不超过可承受 CPC；降价保留 2 位小数且 >0
- [ ] 单批 ≤500 行；写工具单次 ≤50 条

**写入前（闸门）**
- [ ] `ads_update_keywords` 仅执行到 prepare，返回 before→after 预览
- [ ] 向运营展示 preview、变更条数、批次和 plan_id
- [ ] 收到运营明确确认后才 confirm，原样回传 plan_id + confirm_phrase
- [ ] 未由模型自行 confirm；批量中心任务未未经确认执行

**写入后 / 复核**
- [ ] 记录台账（批次、plan_id、before/after、规则）
- [ ] 7 天后对照基线复核曝光/点击/CPC/CVR/ACOS/订单/库存
- [ ] 回滚条件与责任人已写明

## 相关工具

- `ads_get_bid_recommendations` — Amazon's own SUGGESTED BIDS (建议竞价) with ranges for keywords or auto-targeting themes — the number Seller Central shows, LIVE and free. Two modes: pass asins (up to 10, comma list) to get bids for a NEW ad group before anything is created (use when building campaigns with ads_prepare_changes), or pass campaign_id + ad_group_id for an existing one. keywords is a comma list (up to 50) scored at match
- `ads_prepare_changes` — STEP 1 of changing ads yourself: validate a list of changes you authored and get a one-time write plan. changes_json is a JSON array; each item has a 'kind' plus its fields. Creating (Sponsored Products and Sponsored Display; pass family='sd' for SD): create_campaign, create_ad_group, create_product_ad, create_keyword (SP only — SD has no keywords; match_type BROAD/PHRASE/EXACT, default EXACT), cr
- `ads_list_recommendations` — Latest ads optimization recommendations (negatives, bid changes, budget reviews, harvest opportunities) with evidence. Filter by handled status.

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
- `ads_get_connection_status` / `ads_get_data_health` / `ads_get_sync_status` — 授权状态、同步新鲜度与报表覆盖，先核对再下结论。
- `ads_keyword_performance` — 近 N 天 SP 关键词报表聚合与分桶筛选（全量可投放链路，分页 ≤200）：必做第一步，返回 summary + 按 bucket(has_cost/zero_click/no_report/all) 的候选行；支持 `min_impressions`、`asin`、`sort_by`、`page`、`page_size`。
- `ads_list_entities` — 广告实体（caps at 200 rows, no ORDER BY, not full dataset）：仅补实体/ASIN 映射，不当全量。
- `ads_get_bid_recommendations` — 基于真实报表的竞价建议（单次≤200 个 keyword_ids，缺报表标 insufficient_data）。
- `ads_prepare_changes` / `ads_update_keywords` — 只读校验预览与关键词竞价更新（写工具单次≤50 条，必须 prepare→confirm）。
- `erp__product_local_list` / `erp__product_local_detail` — 本地产品（sku 即 ASIN；字符串参数按 schema 传）。
- `erp__strategy_tags` — 四项经营标签（A/B/C/F）；本地产品传 `asin`，子SKU 传 `sku`，可选 `marketplaceid`。
- `erp__profit_fact_list` — 销售利润列表（按 asin/sku/msku/shop 聚合，需 groupid+begin+end）。
- `finance_get_balances` / `erp__settlement_profit` — 店铺级资金与结算利润。
- `restock_query_plan` — 按 ASIN 查库存/补货（返回 msku、FBA 可售/在途、cover_days、库存状态）。
- `erp__product_inventory` / `erp__strategy_health` — 按 msku 查库存与库存健康档。
- `erp__ads_keyword_list` / `erp__ads_campaign_summary` — 关键词明细（分页 current/size）与活动汇总，用于核对。
