# 07 GitHub Actions 整改报告

> 只读审计，基于 `.github/workflows/build.yml` + 12月3日验收报告遗留问题 6.4.1。

## 一、12月3日遗留问题回顾

原文（12-03 报告 6.4.1）："Secrets `PRODUCTION_SERVER_DIR` 指向 ubuntu 无权限创建的目录，`mkdir -p` 报 Permission denied，导致 workflow_dispatch 部署 job 失败。改用密码直连手动执行方案A完成。"

## 二、当前代码状态（本轮只读核对）

| 检查项 | 当前 build.yml 实现 | 判断 |
|---|---|---|
| 部署凭证 | `actions/setup-java` + `~/.ssh/id_ed25519` 从 Secrets KEY 写入，chmod 600，ssh-keyscan | ✅ 规范 |
| SSH 连接 | `BatchMode=yes -i ~/.ssh/id_ed25519`，连接失败 `exit 1`（30s 超时） | ✅ 失败即明确失败 |
| 目录创建 | `ssh ... "mkdir -p $ROOT_DIR/incoming"` | ⚠ 仍依赖远端账号对 `$ROOT_DIR` 有写权限 |
| 部署调用 | `ssh ... "cd '$ROOT_DIR' && sudo -n bash deploy/aec-p0/deploy-release.sh '$REMOTE_TAR'"`（`--apply` 同理） | ✅ 已用 `sudo -n`，绕开 ubuntu 对系统目录无权限问题 |
| 失败语义 | SSH/连接步骤显式 `exit 1`；部署步骤无 `|| true` 吞错 | ✅ 不会假装成功 |
| 部署报告回传 | `scp ... deployment-report.json \|\| true` + 检查文件存在 | ⚠ 回传失败被 `\|\| true` 吞掉（仅报告回传，不影响部署本身） |

## 三、结论与建议

1. **权限问题**：12月3日的 `mkdir -p` Permission denied 在当前代码中**通过 `sudo -n` 调用部署脚本**得到缓解（部署脚本内目录创建以 root 执行）。但 `mkdir -p $ROOT_DIR/incoming`（第147行）仍在 sudo 之外执行——若 `PRODUCTION_SERVER_DIR` 指向 ubuntu 无写权限路径，此步仍会失败。建议：将其纳入 sudo，或确保 Secrets 指向 ubuntu 可写的 incoming 路径。
2. **不允许假装成功**：当前连接与部署步骤失败均会 exit 1；唯一吞错是部署报告回传（`|| true`），仅影响证据回传、不影响部署判定，可接受但建议在日志中显式标注"报告回传失败"。
3. **部署账号**：CI 使用 SSH 密钥（非密码）连接 ubuntu，再由 `sudo -n` 提权——账号边界清晰。需确认 ubuntu 的 sudoers 对 deploy-release.sh 免密策略在生产仍有效（本轮只读未在服务器验证 sudoers 明细，列为待确认）。
4. **本轮结论**：⚠ 部分整改到位（sudo 提权已加），但 incoming 目录创建权限与 sudoers 免密仍需负责人确认；**未执行任何 CI 改动或生产发布**。

## 四、待确认清单

- `secrets.PRODUCTION_SERVER_DIR` 的实际值是否为 ubuntu 可写路径？
- 生产 ubuntu 的 `sudo -N` 是否对 deploy-release.sh 免密（12月3日为手动密码直连）？
- 是否需要把 147 行 `mkdir -p` 纳入 `sudo -n`？
