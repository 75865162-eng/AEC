# 生产部署说明：方式A（服务器本地编译）

> 本文是团队统一部署规范。**生产默认走方式A**，从 2026-12-02 起 CI 已切换。
> 目标仓库：`AEC`（https://github.com/75865162-eng/AEC.git），分支 `main`。
> ⚠️ 仓库地址已由旧 `aec.git` 迁移为大写 `AEC.git`，旧地址会返回 502，务必用新地址。
> 任何人同步该仓库最新代码后，均可按本文用同一套逻辑部署，无需各自维护脚本。
> 技术基线：**JDK 17 + Spring Boot 3.3.9 + Spring Cloud 2023.0.5**，10 个服务，部署根 `/opt/aec`（属主 `aec`），SSH 登录用户 `ubuntu`（有免密 sudo），systemd 服务用户 `aec`。部署脚本以 `ubuntu` 登录、**sudo 提权运行**（因 `/opt/aec` 属主是 aec）。

## 一、为什么改成方式A

老方式是「CI 全量编译 10 个 jar + 前端 → 打 1.5GB bundle → rsync 到服务器」。它有两个反复出现的硬伤：

| 老方式问题 | 根因 | 方式A 怎么解决 |
| --- | --- | --- |
| rsync 经常卡死 / job 超时 | 海外 runner 向国内服务器传 1.5GB fat jar，链路慢且中断后整包重传 | 只传前端 dist（9-26M）；jar 在服务器本地编译，不走国际链路 |
| 服务器 `vite build` OOM | 服务器仅 7.5Gi 内存且跑 10 个 JVM，build 时被 OOM killer 杀死（exit 137），还会拖垮生产服务 | 前端 dist 由 CI 在内存充足的 runner 上编译后传入，**严禁在服务器跑 vite build** |

方式A的分工：

- **CI（runner）**：编译前端 `dist`，打成 `aec-ui-dist.tar.gz`，SSH 推到服务器。
- **服务器**：`git` 增量更新源码 → 本地 `mvn` 编译 10 个 jar（阿里云镜像 + `.m2` 缓存）→ 解压前端 dist → 组装 bundle → 调 `server-deploy.sh` 做原子切换 + 验收/回滚。

编译结果仍是对同一份 `main` commit，代码版本由 CI 显式传入 `github.sha`，保证前后端一致。

## 二、其他人怎么部署（两种方式）

### 前置条件（只需配置一次）

1. 有 `AEC` 仓库的读写权限，本地已同步 `main` 最新：
   ```bash
   git clone https://github.com/75865162-eng/AEC.git
   cd AEC && git pull origin main
   ```
2. 仓库 `production` 环境已配置以下 Secrets（团队共用，已在 GitHub 上配好；如缺失联系管理员）：
   - `PRODUCTION_SERVER_HOST`：生产服务器 IP（当前 `43.143.28.153`）
   - `PRODUCTION_SSH_PRIVATE_KEY`：`ubuntu` 用户 SSH 私钥
   - `PRODUCTION_SERVER_DIR`：部署根目录，缺省 `/opt/aec`
   - `PRODUCTION_SOURCE_DIR`：服务器源码目录，缺省 `/home/ubuntu/aec-src`
3. 服务器上已具备：**JDK 17**（`/usr/lib/jvm/java-17-openjdk-amd64`）、Maven、私有 jar 已 `install` 到本地仓库（`bash scripts/init-private-jars.sh`）、`server-deploy.sh` 及 nginx/证书链路完好。这些是一次性环境准备，不在每次部署范围。
4. **服务器源码目录的 `origin` 必须指向 `AEC`**（脚本第一步 `git fetch origin main` 后 checkout 到 CI 传入的 commit，origin 指错仓库会 checkout 失败）。首次准备：
   ```bash
   # 在服务器上（路径与 PRODUCTION_SOURCE_DIR 一致）
   git clone https://github.com/75865162-eng/AEC.git /home/ubuntu/aec-src
   cd /home/ubuntu/aec-src && git remote -v   # 确认 origin = AEC
   ```
   已有源码目录若指向旧仓库（`aec`/`tt`），用 `git remote set-url origin https://github.com/75865162-eng/AEC.git` 修正。

> 关键前提：CI 传给脚本的是触发本次 workflow 的 `github.sha`。手动触发部署时，请确保该 commit 已在 `origin/main` 上（即 main 无更新提交抢先），否则浅克隆 `fetch --depth 1` 拉不到该 SHA 会导致 checkout 失败；遇此情况重跑一次 workflow 即可对齐到最新 main。

### 方式一：GitHub Actions（推荐，团队统一入口）

1. 打开仓库 `AEC` → **Actions** → 左侧 **Build Aec Java+MySQL Stack**。
2. 点 **Run workflow**，分支选 `main`，**勾选 `deploy_production`**；按需填 `services`（见下方增量档位表），确认运行。
3. CI 只跑 `build-frontend` → `deploy-production`：
   - 云端编译前端 dist 并推送（约 26M，不传 1.5GB bundle）；
   - SSH 触发服务器 `scripts/build-on-server.sh`，本地编译 10 个 jar + 原子部署；
   - 拉取 `logs/report-last.json` 写入 Job Summary。
4. 在 Job Summary 看部署报告；到生产页面做前端可查验证（见第四节）。

> 注意：只有 `workflow_dispatch` 且勾选 `deploy_production` 才会真正部署；普通 `push`/`PR` 只跑前端构建做校验、不部署。
>
> 已移除 `build-backend` / `package-release` / `change-plan` 三个 job：方式A用不上它们产出的 1.5G jar/bundle，但每次 push 都会在 GitHub artifact 上中转 1.5G×3，国内慢链路阻塞导致构建 1-2 小时。后端编译校验改由服务器本地 `mvn package` 承担，编译失败即中止、不切换生产版本。若确需离线 bundle，可在本地/CI 单独跑打包脚本，不再随每次 push 生成。

#### 增量部署档位（`services` 参数）

只改 1-2 个服务时不必全量重编译 10 个 jar。`services` 填值决定档位，服务端脚本与 `server-deploy.sh` 按同一契约执行：

| `services` 填值 | 档位 | 行为 | 适用场景 |
|---|---|---|---|
| 留空 / `full` | 全量 | 重编译 10 个 jar，全部重启 | 品牌/公共库/首次部署，或不确定影响面 |
| `ai` | 增量(svc) | 只重编译重启 ai（`-am` 带上游依赖），其余 9 个 jar 复用当前版本 | 只改 AI/MCP |
| `ai,erp` | 增量(svc) | 只重编译重启这两个，其余复用 | 改多个服务，逗号分隔 |
| `ui` | 只前端 | 跳过后端编译与重启，仅切换前端 dist | 只改前端页面/样式 |

- 可选服务名：`gateway` `admin` `erp` `amazon` `amazon-adv` `finance` `data` `gen` `quote` `ai`（须与 systemd `aec-<svc>` 一致）；填错会直接失败退出。
- 增量档要求服务器上已有当前版本目录（`/opt/aec/current`），会复用其中未被改动的 jar；若复用文件缺失则报错并提示改用全量。
- 部署报告 `release.json` 会记录 `change_tier` / `services`，可在 Job Summary 核对本次实际范围。

### 方式二：服务器上手动触发（CI 不可用时）

在服务器执行（源码目录按实际调整）：

> ⚠️ **必须 sudo 提权**：`/opt/aec` 属主是 `aec`（安全整改后从 ubuntu 改来），`ubuntu` 无法在其中创建单实例锁 `/opt/aec/.build.lock`。旧文档用 ubuntu 直接跑脚本会因 `mkdir` 失败被误判为「另一个部署正在运行」（2026-12-04 部署事故根因）。CI 方式一已内置提权，无需手动处理；方式二手动执行照抄下方。

```bash
cd /home/ubuntu/aec-src
git fetch origin main && git reset --hard origin/main
# 前端 dist 需由 CI/外部编译后放到 /opt/aec/.ui-dist.tar.gz
sudo -n git config --global --add safe.directory /home/ubuntu/aec-src 2>/dev/null || true
# HOME=/home/ubuntu 复用已缓存 Maven 依赖；sudo 提权才能在 /opt/aec 建锁
sudo -n env HOME=/home/ubuntu JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  SOURCE_DIR=/home/ubuntu/aec-src ROOT_DIR=/opt/aec \
  UI_DIST_TAR=/opt/aec/.ui-dist.tar.gz \
  bash scripts/build-on-server.sh          # 不传 commit 则用当前 HEAD
# 或指定版本：bash scripts/build-on-server.sh <commit>
# 增量：第二参数传服务名（留空/full=全量，ui=只前端）
sudo -n env HOME=/home/ubuntu bash scripts/build-on-server.sh '' ai       # 只重编译重启 ai
sudo -n env HOME=/home/ubuntu bash scripts/build-on-server.sh '' ai,erp   # 只重编译重启 ai + erp
sudo -n env HOME=/home/ubuntu bash scripts/build-on-server.sh '' ui       # 只切前端，不碰后端
```

脚本内部有单实例锁（`/opt/aec/.build.lock`），并发触发会直接失败退出，不会互相踩踏。若上次部署异常中断残留锁（空目录、无进程持有），用 `sudo -n rmdir /opt/aec/.build.lock` 清理后重试。

> **内存约束**：服务器仅 7.5Gi 内存 + 10 个 JVM，全量编译 10 个 jar 实测 >20 分钟，长时间满载曾导致服务器无响应。非首次部署优先用增量档位（仅改公共库/首次部署才用 `full`）。CI 部署超时 1800s；手动执行请确保有足够观察窗口。

## 三、部署链路与关键文件

| 文件 | 作用 |
| --- | --- |
| `.github/workflows/build.yml` | CI 总入口；`deploy-production` job 为方式A部署入口 |
| `scripts/build-on-server.sh` | 服务器本地编译 + 组装 + 部署主脚本（本次改造核心） |
| `scripts/jar-scope.sh`、`scripts/change-tier.mjs` | 变更档位与编译范围识别（CI 构建阶段用） |
| `deploy/aec-p0/server-deploy.sh` | 版本目录 `releases/<sha>` + `current` 软链切换 + 验收 + 证书提权复制 + 回滚 |
| 本文 | 团队统一部署说明 |

部署脚本的几个硬性约束（改动时务必保留）：

- **禁止服务器本地 `vite build`**：实测即使限制 2048m heap 仍在 gzip 阶段被 OOM killer 杀死（exit 137）。
- **前端 dist 必须外部编译传入**：`UI_DIST_TAR` 默认 `/opt/aec/.ui-dist.tar.gz`。
- **证书复制走 `cp_cert()` 提权**：`privkey.pem` 为 `root:root 600`，普通 `cp` 会失败导致 `web=0`。
- **AI 端口 8110**：对齐 nginx `proxy_pass http://host.docker.internal:8110`，勿改回 8102。
- **代码版本一致**：CI 传 `github.sha` 给脚本 checkout，前后端出自同一 commit。

## 四、部署后验收（必做，不能只看 200）

1. 看 Job Summary 的 `report-last.json`，确认各项验收通过。
2. 前端页面可查可复现：登录 → 菜单/数据正常加载（重点看之前反复出问题的商品图片、MCP 配置页、广告图表）。
3. 关键接口探活：
   - `/ai/api/v1/mcp` 应 200
   - `/ai/api/v1/market-mcp/xiyou/tools` 应 200
   - `/ai/api/v1/market-mcp/seller/tools` 带 provider 参数时应 200（缺参数 400 属正常）
4. HTTP/HTTPS 均 200，证书有效。
5. 充分等待业务异步刷新后再复验；未达标按 server-deploy.sh 的回滚路径切回上一版本并重新定位。

## 五、与其他文档的关系

- 本规范是部署与凭证的**唯一权威文档**；旧的 CI-CD-SETUP / CI-UPGRADE-PLAN / 生产验证 Runbook / ERP-CI-CD改造方案 / 一次性验收报告已清理，不再引用。
- 本规范变更时同步更新长期记忆文档，保持源码、CI、文档一致。

## 六、GitHub Secrets 与服务器前置条件

在仓库 `Settings → Secrets and variables → Actions` 配置（以 `.github/workflows/build.yml` 的 `deploy-production` job 为准）：

| Secret | 值 | 说明 |
|---|---|---|
| `PRODUCTION_SERVER_HOST` | `43.143.28.153` | 部署服务器公网 IP |
| `PRODUCTION_SSH_PRIVATE_KEY` | `ubuntu` 用户 SSH 私钥全文 | workflow 用 `ubuntu@$HOST` 登录（见 `.github/workflows/build.yml`，非 root） |
| `PRODUCTION_SERVER_DIR` | `/opt/aec` | 服务器部署根；留空则用 workflow 默认值 `/opt/aec` |
| `PRODUCTION_SOURCE_DIR` | `/home/ubuntu/aec-src` | 服务器源码目录；留空则用默认值 |

服务器前置条件：Docker + Compose v2 + **JDK 17**（`/usr/lib/jvm/java-17-openjdk-amd64`）、私有 jar 已 install、`/logs` 已授权、mysql/redis/nacos/nginx 镜像就位、数据库已初始化；私钥对应公钥追加到服务器 `ubuntu` 用户的 `~/.ssh/authorized_keys`。

> 注：部署根为 `/opt/aec`，systemd 服务名为 `aec-<svc>.service`（10 个），jar 在 `/opt/aec/current/jars/`。源码目录为 `/home/ubuntu/aec-src`。仓库地址 `AEC.git`（大写）。
