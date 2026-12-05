# AEC ERP 稳定性与安全整改草案（仅草案，未实施）

> 本目录为本轮"云电脑侧整改"产出。**全部为待授权草案，未在生效配置目录中落地，不影响当前生产。**
> 生产实施必须在测试账号/测试环境验证通过、并逐项取得明确授权后进行。
> 生成时间：2026-12-05。依据：第一阶段只读审计 + 专项审计报告的实测证据。

## 目录内容

| 文件 | 用途 | 状态 |
|---|---|---|
| `QuartzTaskFactory.java`（已在源码中改造） | Quartz Redis 分布式锁互斥，根治双实例/超周期重复执行 | 代码已改、JDK17 编译通过、本机隔离 Redis 验证 PASS |
| `sudoers-aec-deploy.draft` | sudo 最小权限白名单草案 | 草案，未生效 |
| `sudoers-restore.emergency` | sudo 旧配置应急恢复办法 | 草案 |
| `credentials-hardening.md` | 凭证轮换顺序与安全收口方案 | 方案 |
| `connection-pool-budget.md` | 连接池预算与 db 账号隔离方案 | 方案 |
| `nacos-secrets-template.md` | Nacos 密钥外置配置模板（占位，无真实值） | 模板 |
| `quartz-lock-test.py` / `javatest/` | 锁互斥验证用例（本机隔离 Redis，端口 16380） | 测试资产 |

## 实施纪律（务必遵守）

1. **sudo**：绝不先删除 `NOPASSWD: ALL` 再测试。先新增白名单测试账号 → 验证部署/回滚/运维命令全覆盖 → 观察期 → 最后移除旧配置，并保留 `sudoers-restore.emergency` 应急。
2. **凭证**：先准备并验证新认证（SSH Deploy Key / 加密 credential helper）→ 切换 → 观察 → 最后撤销旧 PAT、清理明文 `.git-credentials` 与 history 痕迹。PAT 有效性本轮 BLOCKED（网络 502），轮换决策不依赖该结果。
3. **密钥**：Nacos 中疑似密钥真伪待人工复核；确认后再逐一轮换并外置，**不得在报告/日志/仓库输出真实值**。
4. **连接池**：先在测试环境受控读取各服务真实 DataSource 属性（消 NOT TESTED），再定预算；不得直接改生产参数。
5. **DB 账号**：先测试环境建账号、逐表授权、验证跨库依赖，再生产切换；不得在生产直接建账号/改密码。
