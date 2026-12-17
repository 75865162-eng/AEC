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

- 验收账号：登录接口 `POST /admin/api/v1/auth/login`；账号口令按受控凭据管理，不写入文档
- MyBatis-Plus 固定 **3.5.7**（稳定版，勿回退 3.5.9）
- 菜单口径：12 一级 / 39 二级 / 160 三级；超级管理员 `aec.admin-scope=all` 可见全部

## 目录

- `aec/`：全部 Java 后端模块 + Vue 前端 + 初始化 SQL（`aec/init-config/`）
- `deploy/aec-p0/`：单机生产部署（docker-compose、nginx、一键脚本）
- `docs/migration/`：迁移方案、P0-P4 落地报告、验收报告、运行栈澄清
- `scripts/page-acceptance.mjs`：Playwright 逐页验收工具
- `outputs/`：验收结果

## 生产部署（预构建发布包，服务器零编译）

> **唯一链路**：所有编译在本地沙箱 / CI 侧完成，产出 `cloud-prebuilt` 发布包；生产服务器**只接收、不编译**（严禁在服务器跑 `mvn` / `npm` / `pnpm` / `vite`，内存不足会 OOM 并拖垮 10 个生产 JVM）。权威说明见 `scripts/build-release.sh` 与 `deploy/aec-p0/deploy-release.sh` 头部注释。

部署顺序：本地合并远端 → commit/push → 本地预构建 → 传包 → 服务器接收。

环境要求：本地需 **JDK 17**、Maven、Node 22 + pnpm；生产服务器只需 Docker + Compose v2、数据库已初始化（无需 JDK/Maven/Node 参与编译）。

```bash
# 0. clone（仓库地址小写 aec → 大写 AEC，旧地址 /aec.git 已迁移会 502）
git clone https://github.com/75865162-eng/AEC.git
cd AEC && git pull origin main

# 1. 本地预构建发布包（JDK17 mvn clean package + 前端 dist，全部在云电脑/CI 侧）
#    需先在内存充足机器构建前端 dist（≥6G 堆，服务器勿执行）：
cd aec/aec-ui
NODE_OPTIONS="--max-old-space-size=6144" pnpm install --frozen-lockfile
NODE_OPTIONS="--max-old-space-size=6144" pnpm run build
cd ../..
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
bash scripts/build-release.sh            # 产出 artifacts/release-<commit>.tar.gz + .sha256
```

**10 个服务产物**（jar 在 `/opt/aec/current/app-classes` + `app-libs`）：`gateway` `admin` `erp` `amazon` `amazon-adv` `finance` `data` `gen` `quote` `ai`。

**生产实际启用 7 个**（systemd `aec-<svc>.service`）：`gateway` `admin` `erp` `amazon` `amazon-adv` `data` `ai`；`finance`/`gen`/`quote` 由 `deploy/aec-p0/svc-enabled.conf` 的 `DISABLED_SVCS` 长期默认关闭（不生成 unit、不启动）。服务清单与验收基线以此为准（自动验收 11 PASS / 0 FAIL）。

**传包 + 服务器接收**（服务器零编译）：

```bash
# 2. 传发布包到服务器（tar.gz 与 .sha256 一起传）
scp artifacts/release-*.tar.gz artifacts/release-*.tar.gz.sha256 \
  ubuntu@43.143.28.153:/opt/aec/incoming/

# 3. 服务器 dry-run 校验（不切换不重启），再 --apply 接收部署
ssh ubuntu@43.143.28.153 'cd /opt/aec && sudo -n bash deploy/aec-p0/deploy-release.sh /opt/aec/incoming/release-<commit>.tar.gz'
ssh ubuntu@43.143.28.153 'cd /opt/aec && sudo -n bash deploy/aec-p0/deploy-release.sh /opt/aec/incoming/release-<commit>.tar.gz --apply'

# 重启后一键恢复（容器+服务，同样需 sudo）
ssh ubuntu@43.143.28.153 'sudo -n bash /opt/aec/deploy/aec-p0/restore.sh'
```

> CI 入口：GitHub Actions → "Run workflow" → 勾选 `deploy_production`，CI 本地预构建发布包后 scp 到服务器，由 `deploy-release.sh` 接收部署，服务器同样零编译。

## 验收

```bash
cd aec && bash verify-migration.sh all   # 编译 + 单测 + 冒烟
node acceptance/scripts/full-acceptance.mjs   # Playwright 全系统逐页验收（134 路由）
```

运行栈与验收口径见 `docs/DEPLOY-预构建发布包说明.md`；最终验收结论见仓库根 `acceptance/生产部署架构整改与最终发布验收报告-20261205.md`。

## 诚实边界

- 环境无真实 LLM / MCP / 卖家精灵 / 西柚 凭证：领域层接口与真实 HTTP client 已就位，但未用假数据冒充业务结果。
- `aec.admin-scope=all` 让超级管理员看到全部菜单（验收需要）；可用配置回退到原行为。
- 公网访问：临时隧道会轮换域名；固定域名需 Cloudflare Tunnel token，见 `deploy/aec-p0/CF-TUNNEL-SETUP.md`。
