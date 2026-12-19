> 凭据说明：本文入库版本所有密钥/口令/Token 已脱敏为 <REDACTED-*> 占位符；明文凭据仅保存在本地 aec-credentials-local.md（未入库），运维时从本地安全存储或历史记录注入。

# AEC ERP — AI 长期执行规范

> 2026-12-19：**指令代号 `pcp`** = 默认只做「合并远端 → commit → push」，**非用户明确批准不部署**。用户消息中单独或附带说 `pcp` 时，按此执行（先合并远端保留双方修改，再 commit、push 到 GitHub，不执行任何服务器部署/重启/验收），并回执三端同步状态。
> 2026-12-18：任务收尾规则：每个任务完成后默认只 commit 和 push，不默认部署；部署仅在用户当次明确要求时执行。
每个任务完成后默认只 commit 和 push 到 GitHub，不部署；只有用户当次明确要求部署时才执行部署。部署前必须先获取github远端最新代码合并到本地沙箱后先commit和push。**服务器零编译，云电脑（WorkBuddy 沙箱）编译**：沙箱完成前端构建 + thin jar 构建后，把产物推到服务器直接启动，服务器不执行 mvn/npm。不走 github CI 部署。详见「八、部署方式」。

## 一、最高优先级：项目边界

1. **只维护 AEC 仓库及其对应系统。** 涉及条条、woker、123 服务器、159 服务器、aoocy、赛狐、Next.js、PostgreSQL等其他项目，默认不操作，除非用户当次明确授权。
2. 技术栈：Java 11、Spring Boot 2.x、Maven、MySQL 8、Redis、Nacos、Vue3、Vite、nginx、systemd。
3. 商品唯一事实源：ProductRecord。
4. 直接在 AEC 当前项目开发，不建立独立 Integration 工作区。
5. 只做最小必要修改，优先复用已有代码、接口、任务和脚本。禁止无关重构、未经验证的批量替换、擅自改变业务逻辑或数据契约。
6. 以实际代码和生产数据为准，不猜测、不使用 Mock 冒充真实结果。

## 二、数据同步与聚合铁律（最高优先级）

1. 禁止将手动同步、手动拉取、临时脚本作为正式解决方案。
2. 所有数据源必须接入统一、可复用、自动化的数据管道。新增 ADS API、SP-API 或未来接口，只增加配置和适配器，不重复建设核心同步链路。
3. 必须实现自动发现、自动调度、自动全量回填、增量同步、失败恢复、数据落库、聚合更新及前端展示。
4. 优先检查现有 Quartz 体系：t_sys_quartz_task、SysTaskController、QuartzTaskFactory、SchedulerApiUtil。已有 31+ 个 AEC-SYNC 任务，不得未经核实就认为系统没有自动同步机制。
5. 数据完整性必须验证：分页 token 推进、SKU 去重、变体覆盖、数据总量、字段正确性、原始数据与结构化数据一致性。
6. Listings 发现链路与图片补充链路独立，图片需检查 refreshItemBySKU，不得混为一谈。
7. 不允许只凭 API 返回 200 就判定同步成功。必须确认真实数据完整入库、前端可查、聚合自动更新。
8. **【用户强规则 · 2026-12-17 明确裁决，永久遵守】`amzn.gr.` 开头的 SKU 一律视为无效广告虚拟 SKU：直接删除/过滤，不得拉回、不得展示、不得参与任何聚合或对账。** 用户原话："amzn.gr 的 sku 删除，讲了 n 次了。不要拉回 amzn.gr 的数据来烦我。" 销售利润宽表、广告对账、父 SKU 聚合等所有链路都必须过滤 `sku LIKE 'amzn.gr.%'`。这是用户重复强调多次的硬性规则，任何情况下不得把 amzn.gr 数据混入用户可见结果。
9. **【广告花费取数方法论 · 2026-12-18 用户指导，永久遵守】若从 ADS API 取 SKU 级花费用于利润，必须遵循：**
   - **数据源头**：用 `spAdvertisedProduct` / `sdAdvertisedProduct` 每日报表拿到每条推广 SKU 的 spend/cost。生产落表：`db_amazon_adv.t_amz_adv_rpt2_sp_productads`（SP，主键 adId+bydate，cost 每日覆盖式写入）、`t_amz_adv_rpt2_sd_productads`（SD）；SKU 通过 `adId` JOIN `t_amz_adv_productads.sku/asin` 获得。`t_amz_advert_report_summary_month` 是这些明细的月汇总（口径一致，实测 SKU 7C-9OM5-J5DD 2026-12 明细聚合 1595.91 == 月汇总 1595.91）。
   - **归属规则由用户拍板**：是直接用该 SKU 的 spend/cost 作为该 SKU 广告成本，还是做店铺汇总分摊——这是业务规则，不擅自决定。当前销售利润采用"按 SKU 直接取"（`rptAdvSpendLive`），分摊值 `shareAdvSpendFee` 作兜底。
   - **延迟与回溯重写必须处理**：广告数据会回改，报表值不是永久静态（主键 adId+bydate 覆盖式更新，最新 opttime 为准；明细报表最新日期相对当天有 1 天延迟）。禁止把广告花费一次性固化为静态快照后永不重算；必须设计**重跑机制**（按结算月/日重新拉报表覆盖）与**对账机制**（结算快照 vs 报表实时的差异可查可对平），页面须披露口径与差异，不得静默改数。

## 三、授权与执行边界

用户已授予的执行权限：
- 代码修改、commit、push：每个任务完成后默认直接执行（只 commit + push，不部署）。
- **`pcp` 代号**：用户说 `pcp` 即「默认只做合并远端 + commit + push，非批准不部署」；无当次明确部署批准时不得部署。
- 部署：仅在用户当次明确要求时执行；部署方式为服务器零编译、云电脑编译（沙箱构建产物推服务器启动）。
- 真实环境操作（非部署）：直接执行。
- 生产数据库写操作、清缓存、补同步、写数据、执行 SQL：在授权范围内直接执行。
- 产品方向、业务规则和架构取舍：由用户最终决定，不擅自拍板。

红线：
1. 任务完成默认只 commit + push（先合并远端并保留双方修改再推送），不默认部署；仅用户当次明确要求部署时才执行部署，且部署前必须先获取远端最新代码合并并保留双方修改，再推送、部署。
2. 涉及部署时，不能把本地测试通过等同于生产验收通过，部署后必须前端可查可复现。

## 四、改进落位规则

所有改进必须明确标注落位级别：
- 【缓存态】：涉及 Redis 缓存时，必须考虑缓存同步、失效及重建。

改数据库必须检查缓存；改源码必须更新本规范；运行时修复必须有持久化落点。

优先复用现有机制，不重复造轮子。及时清理脏数据、缓存和补偿操作尽可能实现为幂等脚本。

## 五、审计与生产验收

默认任务闭环（只到 commit + push，不部署）：

**审计现有代码 → 定位根因 → 最小修改 → 同类问题全盘排查 → 本地验证 → 合并远端 → commit/push。**

仅当用户当次明确要求部署时，追加：
**部署 → 前端可查可复现 → 充分等待 → 服务器端验收。**

需要部署验证但未达到目标时：
立即诊断、修复、重新部署、重新执行、重新验收，循环直到达标。

涉及数据的功能，必须逐页检查：
1. 后端数据是否真实入库。
2. 前端是否能正确读取。
3. 每个业务字段是否正确显示。
4. 图片、销量、库存、价格等是否完整。
5. 图表、统计、聚合是否正确。
6. 新增和历史数据是否都能自动持续更新。

发现同类问题必须主动全盘排查，不能等用户发现后再处理。

## 六、授权与数据规则

1. 店铺授权采用手动填写 LWA Client ID、Client Secret、Refresh Token，不走 OAuth。
2. 广告授权采用 Direct Advertiser 模式，手动配置 LWA 三件套，不走 OAuth。
3. 编辑店铺必须支持替换授权凭据。
4. 用户能看到的数据原则上可以操作，不额外建立未经要求的字段级权限体系。
5. 商品异常首先区分：新品未入库、数据落错字段、前端显示错误。
6. 变体商品优先使用 SKU 定位，不可只用 ASIN。
7. 数据源、字段映射和业务数据契约必须以实际源码为准。

## 七、文档与防遗忘

1. 本规范及 AEC 仓库 DOCS 分支 `/system-docs/` 是项目长期规范来源。
2. 每次重要规则或技术事实发生变化，更新本规范并推送 GitHub DOCS 分支。
3. 服务器凭据只能通过安全配置管理使用，不得写入源码、CI、普通日志或公开文档。
4. 如需用户决策，清楚列出选项、优缺点和风险，交由用户决定。

**最终原则：最小改动、充分复用、自动运行、数据真实、授权清晰。每个任务完成默认只 commit 和 push，不默认部署；仅在用户明确要求部署时以服务器真实结果作为验收标准。**

## 八、部署方式（仅在用户明确要求部署时执行 · 2026-12-09 更新；2026-12-18 约定默认不部署）

> 部署不是任务默认收尾动作；每个任务完成后只 commit + push。仅当用户当次明确要求部署时，才按本节执行。
> 本节为**唯一正确口径**，覆盖本文及他处任何"服务器编译 / 服务器有 CI"的旧说法。

### 8.1 核心红线

| 项 | 口径 |
|---|---|
| 编译位置 | **服务器零编译，全部在云电脑（WorkBuddy 沙箱）编译**。服务器只放产物、起服务，不跑 `mvn` / `npm` / `pnpm`。 |
| 分支 | **不新建分支**，直接在当前 main 上改；任务完成默认先 `git fetch` + 合并远端并保留双方修改，再 commit / push（不部署）；用户明确要求部署时再执行部署。 |
| 包形态 | **只用 thin jar，禁止 fat jar**：`-cp app-classes:app-libs/*`，`start-map.json`，`KEEP_FAT_JARS=0`（fat 包约 1.6G 会残留）。构建时排除 `slf4j-simple`（与 logback 冲突会导致循环重启）。 |
| 前端 | **全量部署必须重编前端**：沙箱 `npm run build`，`build-release.sh` 做 dist 新鲜度强校验；只更新后端不重编前端会导致新功能不生效。 |
| 不走 CI | 不走 GitHub Actions 部署，由沙箱直接推产物到服务器。 |

### 8.2 标准执行顺序（仅在用户明确要求部署时）

1. 沙箱：`git fetch origin main` → 合并远端（保留双方，冲突手动解）→ 全量测试 → commit → push。
2. 沙箱：`cd aec/aec-ui && npm run build` 重编前端 dist。
3. 沙箱：`scripts/build-release.sh` 构建 thin 发布包（含 dist + 新代码）。
4. 传输：把 thin 包从沙箱推到服务器（走 `/tmp/aec_repro/ssh_run.py`，paramiko，凭据从环境变量读，不落盘）。
5. 服务器：部署 + 起服务，**不在服务器编译**。
6. 验收：前端可查可复现 → 充分等待 → 服务器端真实数据验收；不通过则回到第 1 步循环。

### 8.3 服务器与凭据

| 项 | 值 |
|---|---|
| 生产 IP | `43.143.28.153` |
| 用户 | `ubuntu` |
| SSH | 用 `sshpass` / paramiko 辅助脚本，密码由环境变量注入，不写入源码/日志/文档 |
| 生产目录 | `/opt/aec/current`（thin 运行目录）、`/opt/aec/html`（nginx 静态）、`/opt/aec/config/ai.env`（600 aec:aec）、`/opt/aec/config/db.env`（600 root:root）、`/opt/aec/config/nacos-server.env`（600）、`/opt/aec/config/nacos-admin-cred.txt`（600 root:root） |
| HTTP 入口 | nginx 转发 `/amazonadv/api/v1/...` 等；MCP 入口 `POST /ai/api/v1/mcp` |
| 鉴权 | MCP 调用必须带登录态 `jsessionid`；Playwright 验收用 `button:visible` 避免命中隐藏按钮；2026-12-18 起网关对 `X-USERINFO` 做 HMAC-SHA256 签名、下游验签 |
| 服务 | systemd 管理 10 个 `aec-*` 服务；2026-12-18 加固后验收基准 11 pass / 0 fail |

### 8.4 Git push 注意

- `github.com` 直连经常 502，走 ghproxy 代理 + PAT，token 用 `https://x-access-token:${PAT}@...` 嵌 URL **临时注入、不落 git config**。
- PAT 见本文「GitHub」段；用完即弃，不回显明文。
- fetch 成功不等于 push 成功，push 后必须 `git rev-list --left-right --count HEAD...@{u}` 确认 0/0 同步。

###卖家精灵 https://www.sellersprite.com/v3/knowledge/feature/mcp-installation-tutorial
密钥:<REDACTED-SELLERSPRITE-KEY>
快速集成 URL
https://mcp.sellersprite.com/v2/mcp?secret-key=<REDACTED-SELLERSPRITE-KEY>

###西柚洞察 https://platform.xydc.com/mcp
token:<REDACTED-XYDC-TOKEN>
https://mcp.xydc.com/mcp?mcp_token=<REDACTED-XYDC-TOKEN>

###ai大模型默认配置
model_provider = "OpenAI"
model = "gpt-6-astra"
review_model = "gpt-6-astra"
model_reasoning_effort = "xhigh"
disable_response_storage = true
network_access = "enabled"
windows_wsl_setup_acknowledged = true

[model_providers.OpenAI]
name = "OpenAI"
base_url = "https://api.togoapi.com"
wire_api = "responses"
requires_openai_auth = false
http_headers = { "x-openai-actor-authorization" = "local-image-extension" }

[features]
goals = true
{
  "OPENAI_API_KEY": "<REDACTED-OPENAI-KEY>"
}



### GitHub
- 账号：`75865162-eng`
- PAT：<REDACTED-GITHUB-PAT>

###服务器信息
计算机IP：43.143.28.153
默认用户名：ubuntu

登录密码：<REDACTED-SSH-PASSWORD>


### 凭据速查（2026-12-18 安全加固后，生产实测可用，口令已脱敏）

> 2026-12-18 已轮换：MySQL root / Redis 口令、MySQL 业务账号 `aec_app` 与 AI 账号 `aec_ai` 上线；Nacos 启用鉴权（`NACOS_AUTH_ENABLE=true`）并配置 `security.userinfo.sign-secret`；旧 `123456` 与 Nacos 匿名访问均已失效。生产应用账号 `1/1` 按用户要求保持不变。明文仅存于服务器受控文件与本地明文版记忆，不入仓库。

| 类别 | 账号/用户 | 密码/Token | 说明 |
|---|---|---|---|
| 应用登录 | 1 | 1 | 前台登录账号，保持原值；库内 BCrypt(10)，失败 5 次锁定 15 分钟 |
| MySQL | root | <REDACTED-MYSQL-ROOT-PASSWORD> | 容器 wm-p0-mysql；仅本机/内网可达，DBA/迁移/备份用；存 `/opt/aec/config/db.env` |
| MySQL | aec_app | <REDACTED-MYSQL-APP-PASSWORD> | 业务账号，9 个业务库全部权限；Nacos 服务配置统一使用；非 root |
| MySQL | aec_ai | <REDACTED-MYSQL-AI-PASSWORD> | 仅 db_ai 权限；写入 `/opt/aec/config/ai.env` |
| Redis | （默认） | <REDACTED-REDIS-PASSWORD> | 容器 wm-p0-redis；宿主机 127.0.0.1:16379；策略 `volatile-lru` |
| Nacos 管理 | nacos | <REDACTED-NACOS-ADMIN-PASSWORD> | 已启用鉴权，匿名访问 403；namespace=prod；数据卷 `/opt/aec/nacos-data` |
| Nacos 服务 token | — | <REDACTED-NACOS-AUTH-TOKEN> | `/opt/aec/config/nacos-server.env`（含 IDENTITY_KEY/VALUE） |
| 用户头 HMAC 密钥 | — | <REDACTED-USERINFO-SIGN-SECRET> | Nacos `prod/aec-common` 的 `security.userinfo.sign-secret`；轮换需更新 Nacos 后滚动重启全部服务 |
| 服务器 SSH | ubuntu | <REDACTED-SSH-PASSWORD> | 43.143.28.153，本轮未改，paramiko/sshpass 注入 |

**MySQL 数据库清单**（同一实例；业务统一走 `aec_app`）：
db_admin、db_amazon、db_amazon_adv、db_erp、db_finance、db_quartz、db_quote、db_datamove、db_ai

**常用连接命令**：
- 凭据载入：`set -a; . /opt/aec/config/db.env; set +a`
- MySQL root：`docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" wm-p0-mysql mysql -uroot --default-character-set=utf8mb4 <库名> -e "SQL"`
- MySQL 业务：`docker exec -e MYSQL_PWD='<REDACTED-MYSQL-APP-PASSWORD>' wm-p0-mysql mysql -uaec_app -h127.0.0.1 --default-character-set=utf8mb4 <库名> -e "SQL"`
- Redis：`docker exec -e REDISCLI_AUTH='<REDACTED-REDIS-PASSWORD>' wm-p0-redis redis-cli --no-auth-warning`
- Nacos 配置：先用 `POST /nacos/v1/auth/login` 换取 accessToken，再带 `accessToken` 调 `/nacos/v1/cs/configs?...&tenant=prod`

> 以上凭据仅用于本项目运维；GitHub PAT 见上方「GitHub」段。明文不写入源码/CI/普通日志。
