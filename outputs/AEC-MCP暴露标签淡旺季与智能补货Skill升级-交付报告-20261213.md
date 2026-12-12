# AEC MCP 暴露 P1 标签/淡旺季工具 + 智能补货 Skill 升级 交付报告

日期：2026-12-13　｜　生产版本：`947d86fe6195c4c81eafb26aa1e6cc9cde3c1f4c`　｜　部署状态：success，无回滚

## 一、需求与结论

| 需求 | 结论 |
|---|---|
| 标签/旺季能力是否暴露给 MCP、能否读取 | **原先未暴露**：MCP server `lili` 的 17 个 ERP 只读工具里没有标签/季节专用工具，只能靠通用 `data_query` 间接查。 |
| 暴露给 MCP（"NCP"按 MCP server `lili` 理解） | 已新增 5 个 `erp__` 只读工具，生产已可见、可读取真实数据。 |
| 更新智能补库存 Skill，结合标签/淡旺季/广告数据给出 DAIFT | 已确认 DAIFT=DRAFT（只预览不写库的广告调整草稿）；Skill 已升级，生产已生效。 |

## 二、变更清单（commit `947d86fe`）

### 1. MCP 新增 5 个 ERP 只读工具
文件：`aec-ai/.../lili/ErpReadOnlyTransport.java`

| 工具名 | 后端端点 | 用途 |
|---|---|---|
| `erp__strategy_tags` | `/amazon/api/v1/strategy/tags` | A/B/C/D/F 经营标签 + source + locked |
| `erp__strategy_weights` | `/amazon/api/v1/strategy/weights` | 全站季节权重（淡旺季 10-100） |
| `erp__strategy_weight` | `/amazon/api/v1/strategy/weight` | 单 SKU 淡旺季 |
| `erp__strategy_forecasts` | `/amazon/api/v1/strategy/forecasts` | 7/30/60/90 需求预测 + 三级置信度 |
| `erp__strategy_health` | `/amazon/api/v1/strategy/health` | 库存健康五档 |

全部 `readOnlyHint=true / destructiveHint=false`，只读 `Result.data`，不改 ERP 业务逻辑与标签/权重（G-DATA/G-NO-FAKE）。

### 2. 智能补库存 Skill 升级
文件：`.agents/skills/lili/skills/turbot-inventory-restock.md` + `aec-ai/.../lili/skill-bodies.json`（两处同步）

新增「经营上下文增强」段落，要求补货建议前必须拉取标签/淡旺季/预测/库存健康/广告数据作为参考，并写死 5 条不可推翻规则：库存红线优先、生命周期策略区分、淡旺季只作参考不放大、利润底线、广告增量不重复计。产出广告调整 **DRAFT**：经 `ads_prepare_changes` 只生成一次性预览（set_bid/budget/placement/state 等），每条带依据与置信度，三态区分（可执行草稿/需人工审核/禁止操作），带可追溯快照，未经人工授权不写亚马逊（G-AUTH）。

### 3. 单测
`ErpReadOnlyTransportTest` 增加 5 工具名断言（只读契约通用断言自动覆盖新工具）。

## 三、验证证据

| 项 | 结果 |
|---|---|
| 本地单测 | `ErpReadOnlyTransportTest` 3/3；aec-ai 全模块 **214/214** 通过 |
| 构建 | 本地 `build-release.sh 947d86fe` 成功，包 287M，SHA256 OK |
| 部署 | dry-run 预检通过 → `--apply` 成功，`APPLY_EXIT=0`，10/10 服务 active |
| MCP initialize | HTTP 200，`lili-mcp v1.4.0` |
| tools/list | 工具总数 79，`erp__` 工具 17→**22**；5 个新工具全部可见且只读注解正确 |
| 真实数据读取 | `erp__strategy_tags` 返回 3 条真实标签（如 SKU `00-ZPYQ-KJMM`/维度 A/MANUAL/locked）；`erp__strategy_weights` 返回 12 条真实权重——非 Mock |
| 生产 Skill | `app-classes/ai/lili/skill-bodies.json` 含新段落，长度与本地一致（5378） |
| 版本对齐 | html=manifest=`1797076861768-orjmx2jlc` |
| 同步状态 | 本地=远端=生产=`947d86fe`（0/0），无凭据泄露 |

## 四、发布链合规

全程遵守"本地编译→传包→服务器接收、服务器零编译"铁律：本地全量 Maven 编译打包 → scp `incoming/` → 服务器 `deploy-release.sh --apply`。Git commit + push 已在部署前完成。PAT/SSH 密码仅在进程内存使用，用完即弃，未写入任何文件。

## 五、剩余风险 / 说明

1. "NCP"按 MCP server `lili` 理解并实施；若指另一个系统，请说明，我再补暴露。
2. 新工具为只读；广告 DRAFT 仅生成预览，真正写广告仍需运营确认 + 单独授权（符合 G-AUTH，本任务未做任何真实广告写操作）。
3. Skill 的综合判断是"参考输入 + 规则约束"，不自动放大采购/广告，低基数/新品/断货按 NEEDS_DATA 处理。
4. 菜单移动（商品策略中心/季节预测中心→产品一级类目）为上一任务的生产 DB 配置变更，已生效，不受本次发布影响。
