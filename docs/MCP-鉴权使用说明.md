# AEC ERP MCP 商用级鉴权使用说明

> 版本：随 `8c5c68bc` 上线（2026-12-16）。适用端点：`/ai/api/v1/mcp`、`/lili/mcp`。

## 一、修了什么

上线前，`/ai/api/v1/mcp` 对公网**完全无鉴权**：任何人 `GET` 一下就能拿到全部 81 个工具清单（含写工具），`POST` 可调用工具。根因有两处：

1. `AiAuthFilter` 把 `/ai/api/v1/mcp`、`/lili/*` 加进了白名单放行，且注释错误地假设"所有工具只读"。
2. `LiliMcpController.INTERNAL_VIEW` 无条件 `Authorization.allow()`。

修复后采用**双通道鉴权 + 工具级分级**：

| 调用方 | 凭证 | 结果 |
|---|---|---|
| 前端页面（浏览器） | 自动携带 `jsessionid` | 走既有 Redis 登录态校验，**前端零改动** |
| 外部 AI 客户端 / IDE / 脚本 | `X-API-Key` 或 `Authorization: Bearer <key>` | 按 Key 的 scope 放行 |
| 黑客扫描 / 无凭证 | 无 | **401** 拒绝 |
| 只读 Key 调写工具 | read scope Key | **403** 拒绝 |

## 二、Key 的分类与权限（scope）

| scope | 能做什么 | 用途 |
|---|---|---|
| `read` | 连接、`tools/list`、调用所有 `readOnlyHint=true` 的只读工具 | 数据采集、BI、只读 Agent |
| `write` | 上述 + 调用 8 个写工具（广告活动/预算/竞价规则/关键词竞价更新） | 需要代运营写操作的自动化 |
| `admin` | 全部 | 管理用，一般不下发 |

写工具清单（8 个）：`ads_create_campaign`、`ads_update_campaign`、`ads_delete_campaigns`、`ads_create_budget_rule`、`ads_update_budget_rule`、`ads_create_bidding_rule`、`ads_update_bidding_rule`、`ads_update_keywords`，均标记 `readOnlyHint=false`，且全部走 prepare→confirm 闸门。

## 三、怎么用（调用示例）

### 1. 连接 / 列工具

```bash
# 无凭证 → 401（预期）
curl http://43.143.28.153/ai/api/v1/mcp

# 只读 Key（Bearer 或 X-API-Key 二选一）
curl -H "Authorization: Bearer <你的KEY>" \
     http://43.143.28.153/ai/api/v1/mcp

# 或
curl -H "X-API-Key: <你的KEY>" \
     http://43.143.28.153/ai/api/v1/mcp
```

### 2. JSON-RPC 调用工具

```bash
curl -X POST http://43.143.28.153/ai/api/v1/mcp \
  -H "Content-Type: application/json" \
  -H "X-API-Key: <你的KEY>" \
  -d '{
    "jsonrpc": "2.0", "id": 1,
    "method": "tools/call",
    "params": { "name": "<工具名>", "arguments": { ... } }
  }'
```

- 只读 Key 调写工具返回 `403 MCP_SCOPE_INSUFFICIENT`。
- 读写 Key 放行到业务层，业务层仍会做店铺归属（`store_scope`）等校验。

### 3. 在 Cursor / Claude / Codex 等 MCP 客户端配置

MCP Server URL 填：

```
http://43.143.28.153/ai/api/v1/mcp
```

在客户端的 HTTP Headers 配置里加（不同客户端字段名略有差异）：

```
Authorization: Bearer <你的KEY>
```

或

```
X-API-Key: <你的KEY>
```

> 建议生产尽快启用 HTTPS（当前 HTTPS 反代返回 502，见"剩余风险"），避免 Key 在公网明文传输。

## 三·补充、页面生成与管理调用方 Token（推荐，2026-12-19 起）

「系统管理 → AI 管理员 → MCP 服务配置」页面新增 **调用方 Token（MCP 鉴权）** 卡片：

- **生成**：点击「生成 Token」→ 填写名称（如 Agent 名称）→ 选择权限 `read`（只读，默认）或 `read,write`（含广告写工具）→ 生成。**明文 token 仅在生成结果弹窗中显示一次**，请立即复制给 Agent；服务端仅存 SHA-256 哈希，关闭后无法再次查看。
- **使用**：MCP 端点 `http://<host>/ai/api/v1/mcp`，HTTP Header 使用 `Authorization: Bearer <token>` 或 `X-API-Key: <token>`（Cursor / Claude / Codex 等客户端在 MCP Server 的 HTTP Headers 里配置即可）。
- **列表 / 吊销**：列表展示名称、Key ID、前缀、权限、创建时间、最近使用、状态；点击「吊销」立即失效（保留记录），已吊销记录可「删除」。
- **存储**：表 `db_ai.ai_mcp_api_keys`（`deploy/aec-p0/mysql-init/69-mcp-api-keys.sql` 幂等创建），只存 `token_hash`、前缀与时间戳；列表接口不回传明文与哈希。
- **与运维 env 的关系**：鉴权同时接受环境变量 `AEC_MCP_API_KEYS` 中的静态 Key 与页面生成的动态 Key；两者皆为空时 fail-closed（503）。生产已移除 env 中的 `k_prod_ro` / `k_prod_rw`，统一改由页面生成。

## 四、Key 的配置与轮换（运维）

### 配置位置

Key 配置存于生产服务器 `/opt/aec/config/ai.env`（权限 600，aec:aec），systemd 通过 `EnvironmentFile` 注入，**不写入源码、CI、发布包或 git**：

```
AEC_MCP_API_KEYS=k_prod_ro:<sha256>:read;k_prod_rw:<sha256>:read,write
```

格式为 `keyId:secretSha256:scope1|scope2`，分号分隔多个 Key。存的是明文 Key 的 SHA-256，不是明文本身。

### 生成新 Key

```bash
# 1. 生成随机明文 Key
NEW_KEY="aec_rw_$(python3 -c 'import secrets;print(secrets.token_urlsafe(32))')"

# 2. 计算 SHA-256
HASH=$(python3 -c "import hashlib,sys;print(hashlib.sha256(sys.argv[1].encode()).hexdigest())" "$NEW_KEY")

# 3. 编辑 /opt/aec/config/ai.env，追加或替换一行
#    AEC_MCP_API_KEYS=<keyId>:$HASH:read,write

# 4. 重启 ai 服务使配置生效
sudo systemctl restart aec-ai
```

### 轮换步骤

1. 先**追加**新 Key 行并重启（此时新旧 Key 都有效）。
2. 把所有客户端切换到新 Key。
3. 确认无旧 Key 流量后，从 `ai.env` 移除旧 Key，再重启一次。
4. 每次改动前备份：`sudo cp -p /opt/aec/config/ai.env /opt/aec/config/ai.env.bak-<日期>`。

### 紧急关闭鉴权（仅本机可信环境）

在 `ai.env` 加 `AI_MCP_AUTH_ENABLED=false` 并重启。注意：生产环境**不要**这么做，会重新暴露公网。

## 五、安全机制

- **恒定时间比较**：Key 比对用逐字节异或，防时序侧信道。
- **失败锁定**：同一来源连续 10 次错误 Key → 锁定 60 秒（返回 429），锁定期内正确 Key 也被拒。
- **fail-closed**：未配置任何 Key 时，所有 MCP 请求拒绝（503），避免误部署再次裸奔。
- **审计日志**：认证成功/失败/锁定/越权均写入应用日志，标记 `[MCP_AUDIT]`，可被日志系统采集告警。
- **工具级分级**：写工具需 `write`/`admin` scope，基于 `readOnlyHint` 注解判定；未知工具保守按写处理。

## 六、剩余风险与建议

| 风险 | 说明 | 建议 |
|---|---|---|
| HTTPS 502 | 当前 HTTPS 反代返回 502，Key 只能走 HTTP 明文 | 修复 nginx 443 配置 / 证书，启用 HTTPS 后再下发生产 Key |
| 失败锁定按网桥 IP 聚合 | nginx 容器用 `$remote_addr` 透传，服务端看到的来源都是 docker 网关 `172.18.0.1`，所有请求共享一个失败计数桶 | 改 nginx `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for`，并让后端信任该头；或改用按 Key 维度限流 |
| Key 明文交付 | 明文 Key 只能通过安全渠道交付给调用方 | 不要写入代码库/聊天记录/工单；用密钥管理工具分发 |
| 并发部署 | 本轮部署期间检测到另一会话在改同一服务器 | 建立部署协调/锁机制，避免多会话同时切换生产 |
