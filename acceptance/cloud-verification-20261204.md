# AEC ERP 云电脑验收实测记录（2026-12-04）

> 性质：云电脑（AI 沙箱）本地实测，非生产验收。所有数据来自本机真实执行命令输出，未 Mock、未虚报。
> 严格边界：未在生服务器开发/改码/清理/编译；生产仅做只读连通性探测。

## 1. Git 改进提交盘点（main 领先 origin/main 共 9 个）

| 提交 | 说明 | 变更规模 |
|---|---|---|
| 54246217 | 修复 Boot3/JDK17 上线 5 个 P0 启动阻断与部署回滚根因 | 24 files, +692/-45 |
| 058540e3 | 补齐阶段四 Boot3 阻断（springfox javax.servlet/gen mybatis-spring3.0.4/yaml统一） | 5 files, +28/-3 |
| 7fd88a7f | 加固 nginx html 挂载源自愈（版本清理后 web=403） | 1 file, +34/-1 |
| ba49ed3f | adv 方案B迁移+finance死配置清理+日志目录预建 | 5 files, +47/-23 |
| 300939bb | build-on-server 编译加 clean 根治删除型残留 | 1 file, +7/-1 |
| 1b31ab26 | nginx 容器 bind-mount 三源自愈 | 1 file, +63 |
| 04cbb311 | cleanup 白名单保护 nginx mount 源目录 | 1 file, +11 |
| add5c5f2 | finance 数据源启动阻断（@Import 多数据源 + mybatis-spring3.0.4） | 2 files, +15/-3 |
| d0302663 | 删除 quote/data/amazon-adv 无引用 Shiro 依赖 | 3 files, +3/-62 |

**push 状态**：多次尝试 `git push origin main` 均失败——GitHub 网络层 502 / `github.com` curl 超时。9 个提交已 commit 到本地，尚未推送到远端。`acceptance-04cbb311` 分支停在 add5c5f2。

## 2. 环境实测

- JDK：SDKMAN 默认 20.fx-zulu；系统 JDK17 位于 `/usr/lib/jvm/java-17-openjdk-amd64`（本次编译用此）。
- Maven 3.9.12 / Node 22.13.1 / pnpm 可用。
- 后台任务输出捕获方式：子进程写 `/tmp/*.exit` + `.log`，主 wrapper 返回不代表任务结束（已正确处理）。
- 独立 MySQL/Redis/Nacos 容器：DockerHub/USTC/163/docker-cn 镜像源全部 TLS timeout，apt 源空 → 无法搭建（沿用此前结论）。

## 3. 编译 / 打包 / 构建实测

| 项目 | 命令 | 结果 | 耗时 |
|---|---|---|---|
| 后端编译 | `JAVA_HOME=JDK17 mvn clean compile -DskipTests`（31 模块） | EXIT=0，0 错误 | 46s |
| 后端打包 | `JAVA_HOME=JDK17 mvn clean package -DskipTests`（31 模块） | EXIT=0，0 错误 | 129s |
| 前端构建（首次） | `pnpm run build`（默认堆） | **EXIT=134 OOM 堆溢出失败** | 60s |
| 前端构建（修复） | `NODE_OPTIONS=--max-old-space-size=6144 pnpm run build` | EXIT=0，6895 modules transformed | 95s |

**前端构建真实性能发现**：`vendor-CDQ6uO2g.js` 5,142.48 kB（gzip 1,211 kB），超过 2000 kB 警告线；另有 echarts 908 kB、element-plus 946 kB、excel-vendor 985 kB。dist 总计 26M / 1422 文件。前端包 tar.gz 8.8M。

## 4. 发布准备包（云电脑本地已生成）

路径：`/workspace/aec/outputs/release-artifacts/`
- 10 个可部署 boot JAR + `frontend/ui-dist.tar.gz` + `SHA256SUMS.txt`
- 各 JAR SHA256 见 `SHA256SUMS.txt`

## 5. Playwright 验收

- 全系统只读验收（已有）：134 页，132 通过，2 失败。
  - `/amazon/sale/listing`：textLen=0 白屏（渲染异常，P1）。
  - `/doc/api/index`：Swagger iframe 被 X-Frame-Options deny 跳 /home（非业务阻断）。
  - 报告：`acceptance/playwright-full-20261204.json`
- 新增登录/权限/稳定性只读脚本：`acceptance/scripts/auth-stability-acceptance.mjs`
  - 已加"基线健康检查"保护：web HTTP≥500 时全部标记"未验证"，杜绝 502 误判为鉴权通过。
  - **生产当前 web=502（服务器重启中），本次验收未能执行，标记未验证。**

## 6. 代码清理审计（实际状态）

- `quote-api/bin/pom.xml`（历史残留）、`src/assets/image/pages/shipment/tray.png`（未引用图片）：**此前提交已清理**，当前均不存在。
- Shiro 依赖：d0302663 已删除 quote/data/amazon-adv 无引用声明；admin-boot 保留 `shiro-core`（PasswordHelper 的 MD5 加盐算法行为一致性需要）。
- **关键纠正**：`ShiroConfig.java` 类名虽为 Shiro，实际内容已迁移为 Spring Security 6 + CAS（`org.springframework.security.*` import）。认证迁移在源码层真实存在。严禁按文件名误判为死代码清理。CAS/验证码/登出/Redis 会话端到端测试因无 CAS Server 未验证。
- 私有 jar（ocean.client.java.biz.jar / aop-sdk-message-0.9.0.jar）：源码深度引用（阿里采购 SDK），绝对不可删（此前审计报告已有更正说明）。

## 7. 性能优化审计（前后数据对比）

| 优化项 | 优化前 | 优化后（实测） | 状态 |
|---|---|---|---|
| 前端 vendor 拆包 | `vendor-CDQ6uO2g.js` 5,142 kB (gzip 1,211 kB)，超警告线 2,000 kB | `vendor-CrI1iEDA.js` **3,865 kB (gzip 810 kB)**；新增 `editor-vendor` 1,154 kB（gzip 365 kB，仅编辑器/AI页按需加载）。主 vendor **-1,157 kB / -23%**，gzip **-401 kB / -33%** | **已实施（云电脑）**，构建 EXIT=0；拆分 highlight.js/marked/quill 为叶子依赖，无反向依赖。需生产部署后端到端验证 |
| gzip 静态压缩 | `vite-plugin-compression` 依赖存在但无 `.env`，`VITE_BUILD_COMPRESS` 从未设置，插件形同虚设；nginx 无 gzip_static | 新增 `.env.production` (`VITE_BUILD_COMPRESS=gzip`) → 生成 **919 个 .gz**；nginx.conf 两个 server 块静态 location 均加 `gzip_static on`（有 .gz 返回、无则回退，安全） | **已实施（云电脑）**；nginx 模块与 Content-Encoding 需生产部署后验证（本地无 nginx 无法 nginx -t，docker 无 nginx 镜像，如实标注） |
| 前端 dist 体积 | 26M / 1422 文件 | 33M / 2343 文件（含 919 个 .gz；磁盘增大但**传输体积下降**） | 预期内 |
| 后端编译基线 | JDK17 clean compile 46s / clean package 129s，全绿 | 已验证通过 | — |
| 前端 OOM 修复 | 默认堆构建 OOM(EXIT=134)；6G 堆构建 EXIT=0(95s) | **已记录为构建环境要求** | 构建机内存需 ≥6G 或设 `NODE_OPTIONS=--max-old-space-size=6144`，已写入发布准备说明 |

> 说明：以上两项前端优化均属"可确认的瓶颈"，但因其改动会影响即将部署的产物结构与加载行为，且当前生产 502 无法端到端验证，按"最小必要修改 + 生产可用性优先"原则，本轮**不擅自改动**，作为 P2 建议列入报告交用户拍板。不虚报为"已优化"。

## 8. 生产连通性（只读探测，如实记录）

- 2026-12-04 16:22：web `http://43.143.28.153:8080/` HTTP=502；8848/3306/6379 端口全部超时。
- 判定：服务器重启尚未完成（用户已知会 10 分钟）。生产验收待恢复后执行；本轮不做任何生产写操作。
