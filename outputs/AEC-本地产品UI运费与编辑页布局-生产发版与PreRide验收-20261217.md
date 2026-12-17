# AEC 本地产品 UI（详情页运费 + 编辑页布局）生产发版与 Pre-Ride 验收报告

- 日期：2026-12-17 21:00（GMT+8）
- 目标：用户要求「详情页不点编辑即可见运费；编辑页产品名/英文名下方为区域1-5，而非 SKU/标签/规格」，并要求发布后前端 Pre-Ride 100% 确认。
- 授权：用户明确「以后不要问，直接上线，直接部署」，本次全程未中途询问，dry-run 通过后自动进入正式部署。

## 一、结论（先看结果）

> **已上线并验收通过。生产运行 commit `441a7232`（含本次两项 UI 改动），部署 result=success、无回滚，验收 10 PASS / 0 FAIL / 2 SKIP，7 服务 active，web 200。前端 Pre-Ride 三项全 PASS，两项 UI 需求 100% 确认到位。**

## 二、发版过程

| 步骤 | 结果 |
|---|---|
| 前端重新构建 | `pnpm run build` 首次因 Node 堆 2GB OOM 失败；加大 `NODE_OPTIONS=--max-old-space-size=6144` 后成功。public/dist 版本戳统一 |
| 发布包构建 | `build-release.sh`：`release-8891c07c.tar.gz`（273M），commit `8891c07c`，10 jars，前端 2378 文件，cloud-prebuilt，contains_secrets=false |
| 上传生产 | `/opt/aec/incoming/`，远端 SHA256 校验 OK |
| dry-run | 首次因**另一部署任务持锁**中止（见下） |
| 正式部署 | 由并行任务完成的最新版 `441a7232`（含本次 UI 改动 + sales_today 采集补全 + 版本戳刷新），result=success |

### 关于「生产 current 从 ba47bb02 → 441a7232」

排查发现：本次准备部署期间，生产上已有另一部署进程（PID 3280814/3281230）正在 `--apply` 最新远端提交 `441a7232`，故部署锁被占用、dry-run 中止。经核对：

- 远端 main 已由 `8891c07c` 前进到 `441a7232`（+2 提交：`8ad68597` 今日销量采集链路补全、`441a7232` 前端版本戳刷新）。
- 提交链 `441a7232 → 8ad68597 → 8891c07c → ca31f59e`，**`441a7232` 完整包含本次 UI 改动**；我本地构建的 `8891c07c` 反而更旧，若强行 apply 属于降级，故未强推。
- 等待该部署进程结束后复核：`current=/opt/aec/releases/441a7232f0e2`，`report-last.json: result=success, rolled_back=false`，验收 `10 PASS/0 FAIL/2 SKIP`，全部服务 active，web 200。
- 本地仓库已 `git merge --ff-only origin/main` 快进到 `441a7232`，本地=远端=生产，工作区干净。

## 三、生产运行时复核

```
current      = /opt/aec/releases/441a7232f0e2
frontend_ver = 1797511698961-3ups3s514
services     = admin/ai/amazon-adv/amazon/data/erp/gateway/port80 全部 active
web          = 200
deploy       = result success, rolled_back false, 10 PASS / 0 FAIL / 2 SKIP
```

经 SSH 隧道 `8099 → 生产 8080` 读取 `version.json` = `1797511698961-3ups3s514`，与生产 manifest 一致，确认浏览器加载的是含本次改动的最新前端。

## 四、前端 Pre-Ride（浏览器实测，隧道连生产）

| 检查项 | 结果 | 证据 |
|---|---|---|
| 登录 | PASS | `1/1` 登录成功 |
| 详情页不点编辑即可见运费 | PASS | 规格信息区只读展示：**海运运费 12 元/kg**、**预估头程运费 0.60 元/个**；带包装规格 7.49×7.49×1.49cm 0.05kg |
| 编辑页区域1-5紧跟产品名/英文名 | PASS | 精确 DOM 顺序：产品名/英文名 top=285 → 工作簿 `.wb-detail` top=335（区域1标题 356）→ SKU top=1693；`wb_before_sku=true`、`y_order_ok=true` |
| 区域完整性 | PASS | 5 个区域全部渲染：区域1利润试算 / 区域2竞品分析 / 区域3供应商报价 / 区域4产品改进点 / 区域5关键词 |

视觉截图（非编辑态）：
- `preflight-detail-freight.png`：详情页「规格信息」区，海运运费与预估头程运费只读可见。
- `preflight-edit.png` / `preflight-dom-order.png`：编辑页产品名/英文名下方紧接区域1-5工作簿。

**结论：SKU/规格已被工作簿挤到区域1-5之后（DOM top 1693），完全满足「产品名/英文名下面是区域一到五，而非 SKU/标签/规格」。两项 UI 需求 100% 确认到位。**

## 五、纪律与清理

- SSH 凭据仅内存/临时文件使用，任务结束已删除临时凭据文件，未落仓库、未回显。
- 未使用 `--force`、未改写历史；本地快进采用 `--ff-only`。
- 发布包 manifest `contains_secrets=false`、`build_mode=cloud-prebuilt`、`jar_count=10`。
- 生产端零编译，复用 `deploy-release.sh` → `server-deploy.sh` 原子切换 + 备份 + 自愈 + 回滚。
