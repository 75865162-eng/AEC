# 凭证安全收口方案（草案，未实施）

> 全程不输出任何真实凭证值。PAT 有效性本轮 BLOCKED（网络 502/连接失败，HTTP 000），**不推断有效或无效**，轮换决策不依赖该结果。

## 一、已确认风险

| # | 风险 | 证据 | 级别 |
|---|---|---|---|
| R1 | 云电脑明文记忆文件 644 × 多副本（`/root/uploads/...长期记忆v3.0...(1).md`、artifact `aec-memory.md`），含 PAT/密码/API Key/IP | 本地 stat/find | 高 |
| R2 | 生产 3 处 `NOPASSWD: ALL` | sudo -l | 高 |
| R3 | 生产 `/home/ubuntu/.git-credentials` 明文（600、ubuntu:ubuntu、1 条、无副本） | stat（未读内容） | 中 |
| R4 | Nacos prod 疑似密钥明文（minio/R2、mail/sms/wechat/feishu/deepseek 共 9 类字段），部分有占位特征，真伪待复核 | Nacos OpenAPI GET（脱敏） | 中（待复核） |
| R5 | MySQL 37 连接全用 `root@%` 全权限 | information_schema | 高 |
| R6 | 生产 shell history 112 行中 token/secret 命中 24 行、`github_pat_/ghp_` 命中 1 行 | grep -c（只统计） | 低-中 |

## 二、轮换顺序（严格：先建新→验证→切换→观察→最后撤销旧）

### 第 1 步：本地缓解（可立即做，需授权）
- 云电脑记忆文件所有明文副本改 `chmod 600`；清理多余副本（保留 1 份加密/受控），uploads 原件 readonly 故记录不删。
- 确认无 PAT 进入 git remote（当前 remote 干净）、shell history（云电脑侧当前干净）。

### 第 2 步：Git 认证新方式（轮换核心）
- **方案 A（推荐）**：SSH Deploy Key。生成仓库级专用 key（只读或限定写），存 `/home/ubuntu/.ssh/id_ed25519_aec_deploy`（600），remote 改 `git@github.com:...`。
- **方案 B**：HTTPS + credential helper 加密后端（libsecret/密钥环），替代明文 `.git-credentials`。
- **方案 C**：短期 token + 定期轮换（需 CI/CD 支持）。
- 在测试仓库/本地完成一次 clone + push 验证，确认可用后再切换生产。

### 第 3 步：Nacos 密钥外置
- 人工逐一确认 R4 中 9 类字段真伪（占位值 vs 真值）。
- 真实密钥迁移到环境变量/密钥管理（模板见 `nacos-secrets-template.md`），Nacos 配置只留 `${VAR}` 占位。
- 迁移后轮换真实密钥。

### 第 4 步：最后撤销旧凭证
- 新链路稳定观察期通过后：GitHub 撤销旧 PAT → 删除 `.git-credentials` → 清理 history 命中痕迹。
- **顺序不可颠倒**：先撤旧会导致部署中断。

## 三、最小权限认证方案对比

| 方案 | 明文风险 | 轮换成本 | 推荐度 |
|---|---|---|---|
| SSH Deploy Key | 无（私钥受控） | 中（需分发公钥） | 高 |
| HTTPS + 加密 helper | 低 | 中 | 中 |
| 长期 PAT + .git-credentials | 高（当前状态） | 低 | 不推荐 |
| GitHub App token | 无（短期） | 高（需 App 配置） | 中（未来） |
