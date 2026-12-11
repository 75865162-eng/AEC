# 数据库迁移方案（DATABASE-MIGRATION-PLAN）

日期：2026-12-11
状态：方案草案，待口径确认后分阶段实施。**本阶段未执行任何 DDL/DML。**
原则：增量脚本、幂等、可回滚、版本号受 migrate.sh checksum 校验；不修改已执行脚本；新旧结果并存不覆盖。

---

## 0. 迁移前置条件
- 用户确认：利润页面统一口径（建议以结算真实财务利润为准）、佣金硬编码处理方式、成本历史方案。
- 完成 DATA-GAP-REPORT 中 P0 数据的来源核实。
- 所有新表置于 `db_amazon`（与现有财务/利润表同库同实例），跨库引用用全限定名。

## 1. 新增表清单（建议，均为新建，不动原表）

### 1.1 统一利润结果表 `t_profit_result_v2`（P0）
- 主键：id；唯键：(pid/sku, marketplaceid, 期间period, calc_version)
- 字段：销售收入、调整收入、其他收入、平台费用、退款、广告费、仓储费、采购成本、头程、自定义费用、毛利润、毛利率、原始金额/币种、汇率/汇率日期
- 审计字段：calc_version、raw_data_version、cost_version、calc_time、scope、reason、source_tables
- 支持新旧对比（旧 profit_week 保留原表不动）

### 1.2 财务科目映射表 `t_fin_subject_mapping`（P0）
- 原始交易字段 → 标准科目 → DB字段 → 利润科目 → 正负号 → 归类规则版本 → 去重来源

### 1.3 财务标准化交易表 `t_fin_transaction_std`（P0）
- 原始交易ID(唯一键)、店铺/站点/SKU/ASIN/订单ID、交易时间/结算时间、原始金额/币种、标准化金额、科目、来源、规则版本、是否纳入利润、归属状态(含未分摊)
- 用于承载当前为空的 transaction/payment 明细

### 1.4 采购成本历史表 `t_purchase_cost_history`（P0）
- SKU、生效起始月、成本、币种、来源(采购单/手动)、版本、录入时间
- 禁止当前价覆盖历史（按生效月取价）

### 1.5 头程物流批次与分摊表 `t_freight_batch` / `t_freight_allocation`（P1）
- 批次：批次ID、发货时间、总费用、币种、分摊依据类型(数量/重量/体积/手动)
- 分摊：批次ID、SKU、分摊数量/重量/体积、分摊金额、依据快照

### 1.6 自定义费用表 `t_custom_fee`（P1）
- 费用ID、SKU/店铺/站点、科目、金额、币种、发生时间、规则版本、是否纳入利润

### 1.7 利润计算审计表 `t_profit_calc_log`（P1）
- 版本、范围(月/店/站点/SKU)、原始数据版本、成本版本、开始/结束时间、结果行数、状态、原因

## 2. 字段补齐（ALTER，P1）
- `t_amz_settlement_summary_sku_month`：评估新增 parentasin/pid 回填（当前 89.6% 空），或建 asin→pid 映射辅助表（推荐后者，不动结算表）。
- FBA 可售天数：确认 `t_inventory_report` 已含 afn_inbound_shipped/receiving 字段（Mapper 已有引用），统一引擎直接取，无需改表。

## 3. 迁移脚本规范
- 命名：`39-profit-engine-base.sql` 起递增；每个文件顶部注释目的/影响/回滚。
- 全限定名（db_amazon.），可在 db_admin/db_ai 通道幂等执行（与既有 33-38 脚本一致）。
- 幂等：`CREATE TABLE IF NOT EXISTS` + 种子 `WHERE NOT EXISTS`。
- 回滚：每条 DDL 附对应 `DROP TABLE IF EXISTS`（仅新表）注释块。
- **不修改任何已执行脚本**（18 号 checksum 冲突的教训）。

## 4. 数据回填计划（P1，确认后执行）
- 财务明细：重跑 SP-API Finance 拉取补 t_fin_transaction_std（历史区间，注意限流）。
- 成本历史：从采购单/历史价格备份回溯；无数据则明确标"缺失"，不补零。
- parentasin/pid：按 asin→t_product_info 回填映射辅助表。
- 利润重算：按月/店/站点/SKU 跑统一引擎，结果写入 t_profit_result_v2，与旧 profit_week 对比。

## 5. 风险控制
- 灰度：新引擎结果先写 v2 表，前端开关切换，不直接覆盖旧页面。
- 对账：结算利润(体系B) vs 统一引擎结果，差异超阈值告警。
- 备份：每次 DDL 前 mysqldump；migrate.sh 自动迁移前备份已具备。
- 不破坏现有商品/广告/库存/财务/权限功能（原则第 10 条）。
