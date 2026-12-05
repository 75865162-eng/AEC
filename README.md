# Aec ERP — Java + MySQL 生产系统

> 本仓库是**唯一维护版本**：以 Aec/WMS 为标准，把原条条 ERP（Next.js/PostgreSQL）的能力完整迁移到 Java + MySQL 栈。
> 原 Next.js/PostgreSQL 老栈**不在本仓库**，且已不再维护。

## 技术栈

| 层 | 技术 |
|---|---|
| 前端 | `aec/aec-ui`（Vue 3.5 + Vite 7 + Element Plus 2.11，Node 22 + pnpm） |
| 网关 / 后端 | **10 个服务**：`gateway`/`admin`/`erp`/`amazon`/`amazon-adv`/`finance`/`data`/`gen`/`quote`/`ai`（**JDK 17 + Spring Boot 3.3.9 + Spring Cloud 2023.0.5**） |
| 认证 | Spring Security 6 + CAS（源码中 `ShiroConfig.java` 类名保留但内容已是 Security 6） |
| 基础设施 | MySQL 8 / Redis / Nacos（Docker Compose，容器名 `wm-p0-*`） |
| 数据 | MySQL 9 库 / 787 表：`db_admin`/`db_erp`/`db_amazon`/`db_amazon_adv`/`db_finance`/`db_quartz`/`db_quote`/`db_ai` 等 |

- 验收账号：`account=1` / `password=1`（`POST /admin/api/v1/auth/login`，实测 200 返回真实用户与 session）
- MyBatis-Plus 固定 **3.5.7**（稳定版，勿回退 3.5.9）
- 菜单口径：12 一级 / 39 二级 / 160 三级；超级管理员 `aec.admin-scope=all` 可见全部

## 目录

- `aec/`：全部 Java 后端模块 + Vue 前端 + 初始化 SQL（`aec/init-config/`）
- `deploy/aec-p0/`：单机生产部署（docker-compose、nginx、一键脚本）
- `docs/migration/`：迁移方案、P0-P4 落地报告、验收报告、运行栈澄清
- `scripts/page-acceptance.mjs`：Playwright 逐页验收工具
- `outputs/`：验收结果

## 从零部署（新机器）

> **生产统一走「方式A：服务器本地编译」**。前端 dist 由 CI/云电脑构建后传入，**严禁在服务器跑 `vite build`**（实测服务器内存不足会被 OOM killer 杀死，exit 137）。完整权威说明见 `docs/DEPLOY-方式A-团队部署说明.md`。

环境要求：**JDK 17**、Maven、Docker + Compose v2、数据库已初始化。

```bash
# 0. clone（注意仓库地址是小写 aec → 大写 AEC，旧地址 /aec.git 已迁移会 502）
git clone https://github.com/75865162-eng/AEC.git
cd AEC && git pull origin main

# 1. 装 2 个私有 jar 到本地 Maven 仓库（一次性、幂等；不在中央仓库）
#    ocean.client.java.biz.jar / aop-sdk-message-0.9.0.jar 随源码在
#    aec/aec-erp/erp-boot/src/main/resources/lib/，已纳入 git。
bash scripts/init-private-jars.sh /usr/lib/jvm/java-17-openjdk-amd64

# 2. 后端编译（JDK 17，31 模块；build-on-server.sh 会自动 clean + 装私有 jar）
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
cd aec && mvn -B clean package -DskipTests -Djava.version=17 && cd ..
#    产出 10 个服务 jar（见下方服务清单）

# 3. 前端构建（在内存充足的机器做，需 ≥6G 堆；服务器勿执行）
cd aec/aec-ui
NODE_OPTIONS="--max-old-space-size=6144" pnpm install --frozen-lockfile
NODE_OPTIONS="--max-old-space-size=6144" pnpm run build
#    产物 aec-ui/dist 打成 tar.gz 供部署脚本使用
cd ../..

# 4. 部署（二选一）
#   A) CI：GitHub Actions → "Run workflow" → 勾选 deploy_production（团队统一入口）
#   B) 服务器手动：见下方「服务器手动部署」
```

**10 个服务**（systemd `aec-<svc>.service`，jar 在 `/opt/aec/current/jars/`）：
`gateway` `admin` `erp` `amazon` `amazon-adv` `finance` `data` `gen` `quote` `ai`

**服务器手动部署**（CI 不可用时，前端 dist 需先放到 `/opt/aec/.ui-dist.tar.gz`）：

> ⚠️ **必须用 sudo 提权运行部署脚本**：`/opt/aec` 属主是 `aec`（安全整改后），`ubuntu` 无法在其中创建单实例锁 `.build.lock`，直接用 ubuntu 跑会误报「另一个部署正在运行」而失败。CI 已内置此提权，手动执行照抄下方命令即可。`HOME=/home/ubuntu` 用于复用已缓存的 Maven 依赖。

```bash
cd /home/ubuntu/aec-src
sudo -n git config --global --add safe.directory /home/ubuntu/aec-src 2>/dev/null || true
sudo -n env HOME=/home/ubuntu JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  SOURCE_DIR=/home/ubuntu/aec-src ROOT_DIR=/opt/aec \
  UI_DIST_TAR=/opt/aec/.ui-dist.tar.gz \
  bash scripts/build-on-server.sh          # 全量；第二参数可传 ai / ai,erp / ui 做增量

# 重启后一键恢复（容器+服务，同样需 sudo）
sudo -n bash deploy/aec-p0/restore.sh
```

> **内存提醒**：服务器仅 7.5Gi 内存且跑 10 个 JVM，全量编译 10 个 jar 耗时较长（实测 >20 分钟）。优先用增量档位（如只改公共库才用 `full`），避免长时间满载。CI 部署超时设 1800s。

## 验收

```bash
cd aec && bash verify-migration.sh all   # 编译 + 单测 + 冒烟
node acceptance/scripts/full-acceptance.mjs   # Playwright 全系统逐页验收（134 路由）
```

运行栈与验收口径见 `docs/DEPLOY-方式A-团队部署说明.md`；最终验收结论见仓库根 `acceptance/最终验收与优化汇总报告.md`。

## 诚实边界

- 环境无真实 LLM / MCP / 卖家精灵 / 西柚 凭证：领域层接口与真实 HTTP client 已就位，但未用假数据冒充业务结果。
- `aec.admin-scope=all` 让超级管理员看到全部菜单（验收需要）；可用配置回退到原行为。
- 公网访问：临时隧道会轮换域名；固定域名需 Cloudflare Tunnel token，见 `deploy/aec-p0/CF-TUNNEL-SETUP.md`。
