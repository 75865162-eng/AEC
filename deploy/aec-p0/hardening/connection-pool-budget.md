# 数据库连接池预算与账号隔离方案（草案，未实施）

## 一、实测基线（2026-12-05）

| 项 | 值 |
|---|---|
| MySQL | 8.0.46，`max_connections=300` |
| 当前 / 峰值 | 37 / 38（Max_used_connections） |
| 账号分布 | 37 个业务连接 100% `root@%`（Super/Create/Drop 全权限） |
| 来源 | Docker 网桥网关 172.18.0.1（DB 侧无法区分具体服务） |
| 按库推断 | db_ai=10、db_amazon_adv=10、db_amazon=6、db_erp=5、db_admin=5 |
| 运行时连接池上限 | **NOT TESTED**：Nacos prod 11 配置中 `maxActive` 类字段出现 0 次；Actuator 未暴露，本轮不开放 |

## 二、连接池配置校准（重要）

- 此前"理论上限约 730"的推算**依据不足，已撤销**：那是基于源码 `druid.properties(maxActive=100)` 默认值的假设，非运行时实证。
- 运行时连接池类型（日志实证）：admin/erp/amazon/finance/quote/data=Druid；amazon-adv/gen/ai=Hikari；gateway 不连库。
- amazon-adv JAR 内有 `druid.properties(maxActive=100)` 但运行时是 HikariPool——配置加载路径存疑。
- **结论**：当前 37/300 余量充足、运行健康；但因运行时上限缺失实证，不能给出"理论连接数保证低于 300"的实证结论。禁止仅凭峰值 38 认定配置合理。

## 三、建议连接预算（须测试环境实测后确定）

| 服务 | 建议预算 | 说明 |
|---|---|---|
| admin | 20 | 调度中心+管理后台 |
| erp | 30 | 主业务 |
| amazon | 40 | 订单/库存/报告高频同步 |
| amazon-adv | 20 | 广告数据同步 |
| finance | 20 | dynamic-datasource 单 master |
| quote/data/gen/ai | 各 10–15 | 辅助模块 |
| 管理及监控预留 | 40 | 备份/监控/临时查询 |
| **总计** | **≤ 260** | 留 40 缓冲，不打满 300 |

## 四、DB 账号隔离（消除 root 共用）

| 服务 | 建议账号 | 主库 | 跨库只读依赖（逐表，禁止整库 SELECT） |
|---|---|---|---|
| admin | aec_admin | db_admin | + db_quartz 全部 |
| erp | aec_erp | db_erp | db_admin/db_amazon 指定表（~5） |
| amazon | aec_amazon | db_amazon | db_amazon_adv/db_erp/db_admin（~25） |
| amazon-adv | aec_adv | db_amazon_adv | db_amazon/db_erp（~7） |
| finance | aec_finance | db_finance | db_erp（~5） |
| quote/data/gen/ai | aec_* | 各自库 | data 需 db_admin+db_datamove |

## 五、测试要求（测试环境，NOT TESTED）

- 受控读取各服务真实 DataSource 属性（消 NOT TESTED）：maxActive/initialSize/minIdle/maxWait/activeCount/poolingCount。
- 压力场景：正常并发、连接池打满、慢 SQL、连接超时、DB 短暂不可用与恢复、连接泄漏、重启恢复。
- 检查长时间占用连接、连接未释放、线程等待、池耗尽。禁止用增大 maxActive 掩盖问题。
- 账号隔离：测试环境建账号 → 逐表授权 → 验证跨库依赖 → 切换 → 观察。

## 六、实施纪律

- 不得在生产直接建账号/改密码/替换连接账号/改连接池参数。
- 改账号前确认无存储过程/视图依赖（查 `information_schema.ROUTINES/VIEWS`）。
- 每项生产变更须单独授权，并附实施/验证/回滚命令三件套。
