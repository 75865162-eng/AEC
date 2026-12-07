# 粒粒（lili）工作流与 Skill — 完整移植包

## 来源与状态

- **来源**：123-ay / AEC 仓库 `aec/aec-ai/src/main/resources/lili/`（`workflows-zh.json`、`skills.json`、`skill-bodies.json`、`tools.json`、`tool-docs.json`），由 `Catalog.java` 从 `src/lib/lili/catalog.ts` 移植而来。
- **移植内容**：13 条工作流（`workflows/`）+ 39 个被引用 skill（`skills/`），每个 skill 含完整提示词正文 + 该 skill 的 MCP 工具调用定义（参数 schema 来自 `tools.json`）。
- **去重处理**：各 skill body 底部重复的通用段落（护栏 / 与工作流的关系 / 广告公共参考 / Steps (EN) / 默认收尾等）未逐条复制，统一收敛到本 README 的"全局规则"。
- **缺失项**：`amazon-price-tracker` 被 W06 引用但源 catalog 无定义，已生成标注文件，未虚构提示词。

## 全局规则（所有工作流 / skill 共用，仅此一份）

- 审批统一在对话中完成，无需返回浏览器。仅在用户或当前 Skill 明确要求时发起调用前费用授权；否则直接执行已请求的研究；任何情况下都不因费用未知或未确认暂停，不重复索要批准。已保存的付费研究授权直接沿用。
- 选方向、最终结论或超出原授权范围的新增事项，在对话里确认。
- **只使用实际接入的授权执行器**；未接入步骤明确说明并保留分析或草稿，不跳转网页，不虚报执行。
- 工具一律经 MCP server `lili` 调用；在线优先 `meta_load_skill`（slug）拉服务端最新版。
- 查询可直接看结果；改 Listing、广告或货件先生成预览（`ads_prepare_changes` 等），放进审批，确认后再 apply。
- 多店场景先确认店铺/站点，禁止串店改价或改广告。付费市场数据调用前告知预计次数与费用风险。
- 数据真实性：无历史显示 `-`，同比无去年数据不造假；金额口径与币种/时区写清楚。

## 当前环境执行状态

⚠️ 本工作区当前**未接入** `lili` MCP server（无 `mcp_servers.lili` 配置、无 `ads_*` 工具、无凭证、无本地服务）。因此本移植包可用于按 skill 逐步执行与审计，但**真实广告数据的拉取需先接入粒粒 MCP**。未接入前，所有执行产出均以"分析框架草稿"呈现，不填造数字。

## 工作流清单

| # | 工作流 | 文件 | 引用 skill 数 |
|---|--------|------|--------------|
| 01 | 周一经营例会 | [workflows/W01-周一经营例会.md](workflows/W01-周一经营例会.md) | 4 |
| 02 | 广告止血 | [workflows/W02-广告止血.md](workflows/W02-广告止血.md) | 4 |
| 03 | 销量下滑全链路诊断 | [workflows/W03-销量下滑全链路诊断.md](workflows/W03-销量下滑全链路诊断.md) | 4 |
| 04 | 新品从上架到开广告 | [workflows/W04-新品从上架到开广告.md](workflows/W04-新品从上架到开广告.md) | 4 |
| 05 | 从选品到开品文档 | [workflows/W05-从选品到开品文档.md](workflows/W05-从选品到开品文档.md) | 5 |
| 06 | 竞品全拆解 | [workflows/W06-竞品全拆解.md](workflows/W06-竞品全拆解.md) | 4 |
| 07 | 补货到发货一条龙 | [workflows/W07-补货到发货一条龙.md](workflows/W07-补货到发货一条龙.md) | 3 |
| 08 | 利润体检 | [workflows/W08-利润体检.md](workflows/W08-利润体检.md) | 4 |
| 09 | 大促备战 | [workflows/W09-大促备战.md](workflows/W09-大促备战.md) | 4 |
| 10 | 老品清退 | [workflows/W10-老品清退.md](workflows/W10-老品清退.md) | 3 |
| 11 | 退货攻坚 | [workflows/W11-退货攻坚.md](workflows/W11-退货攻坚.md) | 3 |
| 12 | 月度经营报告 | [workflows/W12-月度经营报告.md](workflows/W12-月度经营报告.md) | 4 |
| 13 | 店铺销售周报 | [workflows/W13-店铺销售周报.md](workflows/W13-店铺销售周报.md) | 0 |

## 当前未接入执行器时如何使用

1. 打开目标工作流文件，按步骤顺序执行。
2. 每步打开引用的 skill 文件，按其中的步骤与工具调用提示词执行。
3. 若对话中实际可用 `lili` MCP 工具，按 skill 文末的本 skill 的 MCP 工具调用小节发起调用；否则标注该步为草稿。
4. 写操作一律先预览、对话确认后再执行。
