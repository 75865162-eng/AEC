# 08 systemd 部署整改报告

> 只读审计，基于生产 systemd 实况（本轮 SSH 只读采集）+ 部署脚本 + 12月3日遗留问题 6.4.2。

## 一、生产 systemd 实况（本轮只读）

10 个业务服务全部 `loaded active running`、`NRestarts=0`：

gateway / admin / erp / amazon / amazon-adv / finance / data / gen / quote / ai。
另有 aec-port80.service（`active exited`，一次性 iptables 端口转发，非业务服务）。

- unit 文件统一管理目录：`/etc/systemd/system/aec-*.service`（本轮只读确认存在并由 systemd 加载）。
- 所有服务 ExecStart 均指向 `/opt/aec/current/app-classes/<svc>` + `app-libs/<svc>/*`，使用 JDK17（`/usr/lib/jvm/java-17-openjdk-amd64`）。
- 关键 JVM 参数 `--add-opens java.base/java.lang=ALL-UNNAMED` 已注入（setup-systemd.sh 注释证实为修复 Amazon 数据页 400 的统一注入）。

## 二、12月3日遗留问题回顾与当前状态

原文（6.4.2）：setup-systemd.sh 写 `/etc/systemd/system/*.service` 时 Permission denied，USE_SYSTEMD 未置位，回退到 start-all.sh，导致 jar 切换后 ai 服务未及时重启。

| 遗留点 | 当前代码/生产状态 | 判断 |
|---|---|---|
| unit 文件管理方式 | setup-systemd.sh 明确 `UNIT_DIR=/etc/systemd/system`，并有"生产整改 2026-12-03"注释：部署由 sudo 执行，写 unit 前把关键目录属主归一到 aec | ✅ 已整改（脚本层） |
| 部署脚本检测失败必须明确失败 | deploy-release.sh 第40行 `mkdir -p ... \|\| fail "无法创建目录（权限？需 root/sudo 运行）"`；preflight docker 不可用 `fail` | ✅ 失败显式 fail |
| 不允许未经验证回退 start-all.sh | deploy-release.sh 中**已无** USE_SYSTEMD/start-all 回退逻辑（grep 无命中）；重启走 systemd unit | ✅ 已移除回退 |
| 部署后确认每个服务实际运行新版本 | 生产 10 服务 active、ExecStart 指向 current；但 **manifest commit=5b24bcf7 ≠ main c2ed4dda**（见 01 号 P0-2） | ⚠ 服务在运行，但运行的是旧 commit |

## 三、结论与建议

1. systemd 管理方式、失败显式化、移除 start-all 回退三项**已整改到位**（代码层 + 生产运行态验证）。
2. 唯一未闭环项：当前生产运行的是 5b24bcf7（旧版），与公式基线 c2ed4dda 不一致——属部署版本问题（P0-2），非 systemd 机制问题。
3. `systemctl enable` 在 setup-systemd.sh 中失败仅告警不 fail（第202行）——建议改为显式 fail 或记录到部署报告，避免"enable 未生效但部署报成功"。
4. **本轮结论**：systemd 部署机制基本合规，无遗留的"静默回退 start-all"风险；版本对齐见部署报告（11号）。

## 四、待确认

- 生产 sudoers 中 ubuntu → deploy-release.sh 免密策略（本轮未验证明细）。
- 是否在部署验收步骤加入"逐服务校验运行 jar 的 commit 戳"（当前仅 active 校验，缺 commit 校验）。
