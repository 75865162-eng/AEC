# 生产部署说明：预构建发布包（服务器零编译）

> 本文是当前唯一 authoritative 部署规范。服务器**只接收已构建发布包，绝不编译**。
> 目标仓库：`AEC`（https://github.com/75865162-eng/AEC.git），分支 `main`。
> ⚠️ 仓库地址已由旧 `aec.git` 迁移为大写 `AEC.git`，旧地址会返回 502，务必用新地址。
> 技术基线：**JDK 17 + Spring Boot 3.3.9 + Spring Cloud 2023.0.5**，10 个服务，部署根 `/opt/aec`。

## 一、架构与红线

| 环节 | 在哪做 | 做什么 |
| --- | --- | --- |
| 源码合并 / commit / push | 本地沙箱 | 先合并远端最新，保留双方改动，再推送 |
| 后端编译（mvn clean package） | 本地沙箱 / CI runner | JDK17，10 个服务瘦 jar（app-classes + app-libs 硬链接去重） |
| 前端构建（vite build） | 本地沙箱 / CI runner | 需 ≥6G 堆；**严禁在服务器跑，会 OOM 拖垮生产 JVM** |
| 组装发布包 | 本地沙箱 / CI runner | `scripts/build-release.sh` 产出 `cloud-prebuilt` 发布包 tar.gz + sha256 |
| 接收部署 | 生产服务器 | `deploy/aec-p0/deploy-release.sh`：校验 SHA256 / manifest → 备份 → `server-deploy.sh` 原子切换 + 验收 + 回滚；**零编译** |

红线：

- 生产服务器**禁止**执行 `mvn` / `npm` / `pnpm` / `vite` 等任何编译命令。
- 发布包 `manifest.json` 的 `build_mode` 必须为 `cloud-prebuilt`，否则 `deploy-release.sh` 拒收。
- `build-on-server.sh`（服务器本地编译）已废弃删除，禁止复用。

## 二、部署步骤

### 1. 本地预构建

前置：JDK 17、Maven、Node 22 + pnpm；两个私有 jar 随源码在 `aec/aec-erp/erp-boot/src/main/resources/lib/`。

```bash
# 合并远端最新 → commit/push（部署前必做）
git checkout main && git pull origin main

# 前端 dist（内存充足的机器，≥6G 堆）
cd aec/aec-ui
NODE_OPTIONS="--max-old-space-size=6144" pnpm install --frozen-lockfile
NODE_OPTIONS="--max-old-space-size=6144" pnpm run build
cd ../..

# 预构建发布包（干净工作区；也可传 commit 与输出目录）
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
bash scripts/build-release.sh            # → artifacts/release-<commit>.tar.gz + .sha256
```

### 2. 传包 + 服务器接收

```bash
TAR=$(ls artifacts/release-*.tar.gz | head -1)
scp "$TAR" "$TAR.sha256" ubuntu@43.143.28.153:/opt/aec/incoming/

# dry-run：只校验 + 预检 + 备份，不切换不重启
ssh ubuntu@43.143.28.153 "cd /opt/aec && sudo -n bash deploy/aec-p0/deploy-release.sh /opt/aec/incoming/$(basename "$TAR")"

# --apply：实际接收部署
ssh ubuntu@43.143.28.153 "cd /opt/aec && sudo -n bash deploy/aec-p0/deploy-release.sh /opt/aec/incoming/$(basename "$TAR") --apply"
```

### 3. CI 入口（可选）

GitHub Actions → "Build Aec Java+MySQL Stack" → Run workflow → 勾选 `deploy_production`：
CI runner 本地预构建发布包 → scp 到服务器 → `deploy-release.sh` 接收部署，服务器零编译。

## 三、关键文件

| 文件 | 作用 |
| --- | --- |
| `scripts/build-release.sh` | 本地沙箱 / CI 侧预构建发布包（唯一编译入口） |
| `deploy/aec-p0/deploy-release.sh` | 生产端接收：校验 / 备份 / 调用 server-deploy / 上报 |
| `deploy/aec-p0/server-deploy.sh` | 版本目录 + current 软链 + systemd 原子切换 + 9 项验收 + 回滚 |
| `.github/workflows/build.yml` | CI：前端构建校验 + 预构建发布包部署 |
| 本文 | 部署唯一权威说明 |

## 四、部署后验收（必做，不能只看 200）

1. 看部署报告 `report-last.json`，确认各项验收通过。
2. 前端页面可查可复现：登录 → 菜单/数据正常加载（重点看商品图片、MCP 配置页、广告图表）。
3. 关键接口探活：`/ai/api/v1/mcp`、`/ai/api/v1/market-mcp/xiyou/tools`、`/ai/api/v1/market-mcp/seller/tools`（带 provider 参数）。
4. HTTP/HTTPS 均 200，证书有效。
5. 充分等待业务异步刷新后再复验；未达标按 `server-deploy.sh` 回滚路径切回上一版本。

## 五、与其他文档的关系

- 本文是部署与凭证的唯一权威说明；历史验收/审计报告（`acceptance/`、`outputs/`）仅作事实记录，不代表当前部署方式。
- 本文变更时同步更新长期记忆文档，保持源码、CI、文档一致。
