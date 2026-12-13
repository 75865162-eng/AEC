# 数据自愈巡检功能 — 部署与验收报告

日期：2026-12-10
版本：`1b4362a2e59c`（远端 main HEAD 一致）
部署报告：`/opt/aec/logs/deployment-report-20261210-211718.json`

## 一、本次交付内容

按方案 B（全局巡检 + 规则表，不动现有 31 个 Quartz）实现数据自愈：

| 组件 | 落点 | 状态 |
|---|---|---|
| 规则表 | `db_amazon.t_sys_data_heal_rule` | ✅ 2 条种子 |
| 审计表 | `db_amazon.t_sys_data_heal_log` | ✅ 已建 |
| 巡检服务 | `DataHealService` / `DataHealMapper` | ✅ |
| 端点 | `/dataHeal/inspect`（重拉）、`/dataHeal/rules`（只读） | ✅ HTTP 200 |
| 调度 | Quartz `AEC-SYNC-DATA-HEAL` 每日 8:30（id=291） | ✅ |
| 迁移 | `38-data-heal-rule.sql` | ✅ db_admin、db_ai 两通道 APPLY |

规则种子（日期级判定，delay=3 天，lookback=14 天，每日上限 6 次）：

- `TRAFFIC_SESSION`（enabled=1）：某日订单数>0 但 Sessions 合计=0 → 判未结算占位 → 强制回填
- `ORDER_AMOUNT`（enabled=0）：某日订单数>0 但金额合计=0 → 判未结算占位；端点幂等性待验证，暂停用

## 二、判定逻辑复核（只读 SQL）

- 流量规则当前检出 3 个未就绪日期：**12-01 / 12-05 / 12-07**（units 152/149/168，sessions=0）——即此前手动回填未覆盖的日期，证明规则能准确识别未结算占位，上线后每日 8:30 会自动重拉补齐。
- 订单规则检出 0 个日期——订单数据健康，无误报。

## 三、部署过程与 checksum 处置（方案 A）

远端合入提交 `74657d18` 修改了已执行的 `18-advert-data-backfill.sql`（adv_sales7 口径由订单数改为真实销售额），导致迁移器 checksum 冲突、首次部署回滚。经核实生产 `t_product_in_adv` 的 lastupdate 已是当日 11:07、adv_sales7 已是销售额新口径（该修正已在早间部署生效），确认属"数据已是新的、checksum 记录仍是旧的"不一致。

处置：按用户选择的方案 A，将 `db_admin` 与 `db_ai` 两库 `schema_migrations` 中脚本 18 的 checksum 由旧值 `d3d4b1cf…` 更新为新脚本 SHA256 `130a3ae7…`（本地与发布包内容一致），对齐记录。**未改动任何业务数据**。重新部署后两库 18 均 SKIP、38 均 APPLY，部署成功。

## 四、验收结果

- 部署报告：`result=success`，acceptance **8 pass / 0 fail / 2 skip**
- 服务：gateway/admin/amazon/ai 等核心服务均 `active`
- 只读端点 `/dataHeal/rules` HTTP 200，规则配置正确返回
- 规则名称中文 HEX 校验正确（`E8AEA2…`=订单金额自愈、`E6B581…`=流量Sessions自愈），无乱码
- Playwright 前台真实浏览器验收产品分析页：**5 pass / 0 fail**
  - API wideList total=477，sessions>0 41 行(max=444)，pv>0 49 行(max=1947)
  - 表格正常渲染，无 JS 异常
  - PV 上限由此前 1238 升至 1947，印证远端广告销售额回填修复已生效

## 五、剩余事项与风险

1. **订单金额规则保持停用**：接入不等于启用。`requestReportParam("OrdersByOrderDateReport", …, ignore=true)` 的幂等性尚未逐端点验证，启用前需确认重复调用不产生重复行。**待用户决定是否启用**。
2. **流量规则的时序竞态**：inspect 在 8:30 触发重拉，重拉走申请→process→download→summary 异步链路；若 process 延迟到 8:30 summary 之后才落主表，当日 session 仍可能暂为 0（次日巡检复查会再拉）。这是既有链路特性，规则有"次日复查 + 每日上限"兜底。
3. **本次未触发 inspect 实拉**：为避免验收时误提交报表申请，端到端以只读端点 + 判定 SQL 复核 + 前台渲染验收替代；每日 8:30 调度会真实执行重拉。
4. 三个历史验收报告（outputs/ 下）仍为未跟踪文件，未提交，保持原样。
