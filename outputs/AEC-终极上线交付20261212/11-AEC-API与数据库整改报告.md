# AEC API 与数据库整改报告（交付物 11）

> 基线：`main @ e402458b`　｜　2026-12-12

## 一、API 整改

| 项 | 处理 |
|---|---|
| 虚假版本隔离 | ProfitV2ServiceImpl.UNTRUSTED_CALC_VERSIONS={backfill,recalc}，默认查询排除；显式指定版本仍尊重（溯源） |
| calcVersion 查询BUG | 上一轮已修：后端接收 calcVersion 参数（前端常不传，靠返回数据聚合版本下拉） |
| 金额/大整数精度 | BigDecimal/decimal(20,8)，DTO 用 String 承载大整数，不丢精度 |
| 缺失值表达 | NEEDS_DATA→null，四态 dataStatus 供单一入口判定 |
| 返回结构 | Result<T> 统一；分页 limit/sku/marketplace/period 参数校验 |

## 二、数据库整改

| 项 | 处理 |
|---|---|
| 唯一约束 | product_demand_forecasts.uk_sku_market(sku,marketplaceid)；t_profit_result_v2 多维索引 |
| 历史版本治理 | 009删backfill、011治理forecast旧口径、012删recalc，均幂等+对账 |
| 迁移幂等 | CREATE TABLE IF NOT EXISTS + INSERT IGNORE + DELETE/UPDATE 可重复执行 |
| 原始数据保护 | 不删订单/结算/库存/广告原始记录；迁移只操作派生表与派生字段 |
| 备份 | 009备份279行、011备份18行；012按负责人"不备份"授权直接删除（needsdata覆盖同数据） |

## 三、迁移执行清单（部署后）

| 脚本 | 目标 | 预期对账 |
|---|---|---|
| 011-forecast-60-90 | forecast_60/90=forecast_30 | 旧口径行 18→0；备份18行 |
| 012-recalc-fake-profit | DELETE recalc | recalc 279→0；needsdata 保持279 |

## 四、定时任务审计

全仓 `@Scheduled` 仅 admin-boot 中少量（Quartz 主调度在 db_quartz）；影子任务 SQL 010-unified-shadow-recalc-quartz.sql（并行合入）已移至受控 migrations，description 改 ASCII 避免编码失败；影子任务保持 dryRun。

## 五、结论

API 版本隔离与精度、数据库迁移幂等对账、原始数据保护均落地。生产数据迁移在部署后执行并复验。
