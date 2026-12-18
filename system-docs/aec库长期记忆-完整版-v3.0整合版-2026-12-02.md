# AEC ERP — AI 长期执行规范（v3.5，2026-12-09 修订，脱敏版）
> 说明：本文件为脱敏版，密钥已替换为占位符；含真实凭据的明文版仅保存在本地，不进入远端仓库。


> 本次修订（v3.5）：新增铁律——**每次写完代码都必须 commit + push**（不只部署前）；每轮代码改动完成并本地验证后立即提交、推送到远端，避免会话中断/上下文压缩导致改动滞留本地。竞价建议工具已从"Amazon 官方实时建议价"改为"基于 AEC 已落库真实报表 + 通用广告调节规则推导"（无实时外呼、不造数据、不写回出价；缺数据标 insufficient_data）。v3.4（SQL 语法互斥红线 + treatReport 假成功反模式）、v3.3（ORM 主版本兼容红线 + 数据新鲜度验收铁律）、v3.2（预构建发布包、服务器零编译）保留。

> v3.4 修订：新增红线——通用 Mapper 批量写入 XML 禁用 `REPLACE INTO ... ON DUPLICATE KEY UPDATE` 混用（MySQL 二者互斥，必抛 BadSqlGrammarException）；fa6910d9(12-06) 把 27 个 mapper 的 `INSERT INTO` 误改为 `replace into`，导致广告报表自 12-02 起全部入库失败、汇总/明细表停更，且 `treatReport` catch 吞异常仍标 success 造成"假成功"。根治为改回 `INSERT INTO ... ON DUPLICATE KEY UPDATE`。

**代码提交铁律（v3.5）：每次写完代码都必须 commit + push，不只部署前。** 每轮改动完成并通过本地编译/测试后，立即 `git add` + `git commit` + `git push` 到远端对应分支（main 用代码改动、DOCS 用长期记忆文档），不把改动滞留在本地工作区——会话中断或上下文压缩后，未提交的改动容易丢失或与并行提交冲突。push 遇 non-fast-forward 时先 `git fetch` + `rebase` 再推，保留双方改动。部署前仍须先获取远端最新代码合并到本地再 commit/push（原规则保留并强化）。所有编译（JDK17 mvn clean package + 前端 vite build）都在本地沙箱 / CI 侧完成，产出 `cloud-prebuilt` 发布包；生产服务器**只接收发布包、禁止任何编译**（不跑 mvn/npm/pnpm/vite）。部署走 `scripts/build-release.sh`（本地预构建）→ 传包 → `deploy/aec-p0/deploy-release.sh`（服务器接收）。不走 github 的 ci 自动部署。

## 零、部署链路与服务器环境（2026-12-09 校准，最高可信）

> 唯一部署链路：**预构建发布包，服务器零编译**。服务器只接收发布包并部署，不跑任何编译命令。

1. **编译在本地沙箱 / CI 完成**：JDK17 `mvn clean package`（`-Djava.version=17`）+ 前端 `vite build`（内存充足机器，≥6G 堆）。服务器**不需要** JDK/Maven/Node 参与编译。
2. **发布包**：`scripts/build-release.sh` 产出 `cloud-prebuilt` 发布包（`artifacts/release-<commit>.tar.gz` + `.sha256`），内含 app-classes/app-libs 瘦 jar 与前端 dist。
3. **服务器部署根**：`/opt/aec`（发布版本见 `/opt/aec/current`），服务为 systemd `aec-*.service`（10 个）。
4. **传包 + 接收部署**：scp 发布包到服务器 `/opt/aec/incoming/`，服务器执行 `cd /opt/aec && sudo -n bash deploy/aec-p0/deploy-release.sh <tar.gz>`（先 dry-run 校验，再 `--apply` 接收）。服务器**零编译**，脚本内部校验 SHA256 / manifest 后走 `server-deploy.sh` 原子切换 + 验收 + 回滚。
5. **服务器严禁编译**：禁止在服务器跑 `mvn` / `npm` / `pnpm` / `vite`（内存不足会 OOM 并拖垮生产 JVM）；`build-on-server.sh`（方式A/服务器本地编译）已废弃删除，禁止复用。`deploy-release.sh` 校验 `build_mode` 必须为 `cloud-prebuilt`，否则拒收。
6. **服务端验收接口约定**：登录 `POST /admin/api/v1/auth/login`，取 `data.session`；业务接口用请求头 `jsessionid: <session>`（非 Bearer Token）。网关 `127.0.0.1:8099`。验收须核对响应体字段真实值，不能只看 HTTP 200。
7. **远端仓库地址**：规范地址为大写 `AEC.git`（旧小写 `aec.git` 可用但会重定向）。
8. **数据新鲜度验收铁律**：定时任务"返回 code=200"不等于数据入库。广告等同步任务验收必须查库最新时间（请求表 `MAX(requesttime)`、汇总表 `MAX(bydate)`）确实推进，且核对请求 status 从 PENDING→完成。接口 200 + stderr 无异常 + 库时间推进，三者齐备才算成功。服务 stderr 路径：systemd unit 的 `StandardError=append:<版本目录>/<服务>.err.log`，排障必看。

## 一、最高优先级：项目边界

1. **只维护 AEC 仓库及其对应系统。** 涉及条条、woker、123 服务器、159 服务器、aoocy、赛狐、Next.js、PostgreSQL等其他项目，默认不操作，除非用户当次明确授权。
2. 技术栈：Java 17（Spring Boot 3.3.9 + Spring Cloud 2023.0.5）、Maven、MySQL 8、Redis、Nacos、Vue3、Vite、nginx、systemd。编译均在沙箱 / CI 完成（见第零章），服务器零编译。
3. 商品唯一事实源：ProductRecord。
4. 直接在 AEC 当前项目开发，不建立独立 Integration 工作区。
5. 只做最小必要修改，优先复用已有代码、接口、任务和脚本。禁止无关重构、未经验证的批量替换、擅自改变业务逻辑或数据契约。
6. 以实际代码和生产数据为准，不猜测、不使用 Mock 冒充真实结果。

## 二、数据同步与聚合铁律（最高优先级）

1. 禁止将手动同步、手动拉取、临时脚本作为正式解决方案。
2. 所有数据源必须接入统一、可复用、自动化的数据管道。新增 ADS API、SP-API 或未来接口，原则上只增加配置和适配器，不重复建设核心同步链路。
3. 必须实现自动发现、自动调度、自动全量回填、增量同步、失败恢复、数据落库、聚合更新及前端展示。
4. 优先检查现有 Quartz 体系：t_sys_quartz_task、SysTaskController、QuartzTaskFactory、SchedulerApiUtil。已有 31+ 个 AEC-SYNC 任务，不得未经核实就认为系统没有自动同步机制。
5. 数据完整性必须验证：分页 token 推进、SKU 去重、变体覆盖、数据总量、字段正确性、原始数据与结构化数据一致性。
6. Listings 发现链路与图片补充链路独立，图片需检查 refreshItemBySKU，不得混为一谈。
7. 不允许只凭 API 返回 200 就判定同步成功。必须确认真实数据完整入库、前端可查、聚合自动更新。

## 三、授权与执行边界

用户已授予的执行权限：
- 代码修改、commit、push：每个任务完成后默认直接执行（只 commit + push，不部署）。
- 部署：仅在用户当次明确要求时执行；部署走预构建发布包链路（见第零章）：本地沙箱 / CI 编译 → 传包 → 服务器 `deploy-release.sh` 接收，服务器零编译。
- 真实环境操作（非部署）：直接执行。
- 生产数据库写操作、清缓存、补同步、写数据、执行 SQL：在授权范围内直接执行。
- 产品方向、业务规则和架构取舍：由用户最终决定，不擅自拍板。

红线：
1. 任务完成默认只 commit + push（先合并远端并保留双方修改再推送），不默认部署；仅用户当次明确要求部署时才执行部署，且部署前必须先获取远端最新代码合并并保留双方修改，再推送、部署。
2. 涉及部署时，不能把本地测试通过等同于生产验收通过，部署后必须前端可查可复现。
3. **框架主版本升级（如 Boot2→Boot3、javax→jakarta）必须同步核对所有 ORM/通用 Mapper 依赖的主版本兼容性。** Boot3 只认 jakarta.persistence；tk.mybatis 4.0.2 / mapper-spring-boot-starter 2.0.3 只读 javax.persistence，升级后实体 @Table/@Column 读不到，会按类名/属性名推导错表名列名（如 amz_adv_request、treatstatus），selectByExample 静默失败、数据停更。广告链路 2026-12-03 停更即此因，根治为升级 mapper 到 5.0.2（内部改 jakarta、基于 Boot3.3）并改用 tk 原生 `@MapperScan`（`tk.mybatis.spring.annotation.MapperScan`）。**禁止用兼容视图/手写 XML 逐个绕行**——治标且会遗漏。验证 ORM 问题必须看服务 stderr（systemd `StandardError` 指向的版本目录 `*.err.log`），不能只看接口 200。
4. **通用 Mapper 批量写入 XML 严禁 `REPLACE INTO ... ON DUPLICATE KEY UPDATE` 混用。** MySQL 中 `REPLACE INTO`（先删后插）与 `ON DUPLICATE KEY UPDATE`（冲突更新）互斥，拼在一起必抛 `BadSqlGrammarException`（报 `near 'ON DUPLICATE KEY UPDATE ...'`）。唯一正确写法是 `INSERT INTO ... VALUES (...) ON DUPLICATE KEY UPDATE ...`。fa6910d9(2026-12-06) 曾把 27 个 mapper 的 `INSERT INTO` 批量误改为 `replace into`，导致广告报表（sp/sd/hsa 各维度 rpt2 表）自 12-02 起全部入库失败，`t_amz_advert_report_summary` 日/周/月汇总停更。**批量替换 SQL 关键字后必须逐块校验语法互斥性**，并检查 `*.err.log` 有无 `BadSqlGrammarException`。另：`treatReport` 里 catch 后仅 `printStackTrace()` 仍返回 success 是"假成功"反模式——下载状态标记 success 不等于数据入库，验收必须回到第零章第 8 条"查库时间推进"。
5. **广告报表数据链路分层与验证入口**：请求表 `t_amz_adv_report_request`（status PENDING→COMPLETED、treat_status）→ READ 下载解析写入维度原始表 `t_amz_adv_rpt2_*`（sp/sd/hsa）→ `refreshSDByDay`/`refreshSPByDay` 聚合到 `t_amz_advert_report_summary`（日明细/汇总）→ `refreshSummary` 生成 `_week`/`_month`。验收须逐层查 `MAX(bydate)`：`t_amz_advert_report`（无写入调用点，历史恒 0 行，是废弃表，不要用它做验收）；前端产品明细实际读 `t_amz_advert_report_summary` 与 `findProductSaleOrder`（查 rpt2 原始表）。补数：修好入库后对 `fileSize>22` 且 COMPLETED 的历史请求逐条 `readReportById?id=<reportId>` 重下（location 为 1 小时签名 URL，过期需重新 `requestReport` 生成新鲜报告），再 `refreshSummaryAll` 聚合。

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
2. 每次重要规则或技术事实发生变化，更新本规范并推送 GitHub DOCS 分支（脱敏版；明文版仅留本地）。
3. 重要任务结束后检查：源码是否持久化、缓存是否处理、运行时是否有持久化方案、部署链路是否覆盖、生产是否验收。
4. 服务器凭据只能通过安全配置管理使用，不得写入源码、CI、普通日志或公开文档。
5. 如需用户决策，清楚列出选项、优缺点和风险，交由用户决定。

**最终原则：最小改动、充分复用、自动运行、数据真实、授权清晰。每个任务完成默认只 commit 和 push，不默认部署；仅在用户明确要求部署时以服务器真实结果作为验收标准。**

## 八、全站显示默认规则（2026-12-13 新增，以后所有任务必须先遵守）

> 任何新增/修改页面，只要出现「站点」或「SKU」列，一律按本节实现，不得各自拼接或新增私有口径。可执行细则见 main 分支 `outputs/AEC-全站默认规则-站点显示与SKU图片列.md`。

1. **站点显示统一「国家-店铺名」**：格式 `US-AECOB`、`CA-AECOB`（大写，国家码-店铺名），禁止裸 `marketplaceid` / `Amazon.com` / `AECOB-US`。唯一实现：前端公共函数 `formatSiteLabel(row)`（`aec-ui/src/utils/index.js`，已挂全局）。国家段取 `marketplacename/market/marketname` → `getCountryCode(marketplaceid)` → `Amazon.com/.ca/.com.mx` 映射；店铺段取 `groupname/shopName/gname`，缺失按默认店铺 `AECOB`（**不臆造**）；解析不出回退 marketplaceid。
2. **SKU 列左侧默认带产品图片**：凡有 SKU 列，SKU 文字左侧默认展示缩略图，无图显示统一占位图 `empty/noimage40.png`，加载失败降级占位。唯一实现：全局组件 `<SkuImageCell :row="row" />`（`aec-ui/src/components/SkuImageCell/index.vue`，main.js 已全局注册）；图片字段走 `formatSkuImage(row)`，不补造 URL。需要真实图片时用全局 `enrichRowsWithImages(rows)` → 只读端点 `GET /amazon/api/v1/strategy/product-images`（商品主档 JOIN t_picture + FileUpload.getPictureImage），只写展示字段、不落库、失败不影响主数据。
3. **例外（保持原业务语义，不改）**：报表中业务维度的「店铺」「国家」两列、「收货站点」「付款站点」、FBA 费率按国家维度、按 marketplaceid 分组只有国家码无店铺维度的场景——不是统一站点标识，保留原展示，避免改变业务口径（G-DATA / G-NO-FAKE）。
4. **菜单归属**：经营决策驾驶舱(1012222)、AI 决策任务中心(1012220) 归一级「销售」(121)；商品策略中心(1012218)、季节预测中心(1012219) 归一级「产品」(16)。菜单运行时从 `db_admin.t_sys_menu` 读取，改归属后必须清 Redis 路由缓存 `system::<userId>` 并复核生产 DB。
5. **收尾自检**：本任务页面出现「站点」列是否用 `formatSiteLabel`？出现「SKU」列是否用 `SkuImageCell`？图片是否真实主档而非臆造？缺失数据是否留空/占位而非补零？改菜单是否清缓存并复核？

###卖家精灵 https://www.sellersprite.com/v3/knowledge/feature/mcp-installation-tutorial
密钥:<REDACTED_SELLERSPRITE_KEY>
快速集成 URL
https://mcp.sellersprite.com/v2/mcp?secret-key=<REDACTED_SELLERSPRITE_KEY>

###西柚洞察 https://platform.xydc.com/mcp
token:<REDACTED_XYDC_TOKEN>
https://mcp.xydc.com/mcp?mcp_token=<REDACTED_XYDC_TOKEN>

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
  "OPENAI_API_KEY": "<REDACTED_OPENAI_API_KEY>"
}



### GitHub
- 账号：`75865162-eng`
- PAT：<REDACTED_GITHUB_PAT>

###服务器信息
计算机IP：43.143.28.153
默认用户名：ubuntu

登录密码：<REDACTED_SERVER_PASSWORD>



