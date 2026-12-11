# 数据差距报告（DATA-GAP-REPORT）

日期：2026-12-11
说明：每条差距标注 P0/P1/P2、真实证据、影响范围、修复方向。仅审计，不含实施。
优先级：**P0 = 阻断可信利润底座；P1 = 影响完整性/可追溯；P2 = 体验/规范**。

---

## 差距清单

### GAP-01【P0】毛利为 0 是 sales7 缺失被补零，非真实 0
- 证据：`SummaryOrderReportServiceImpl.java:1215-1220`，`sales7==null` 时 `setProfitWeek(0)` 但 `setMarginWeek(真实毛利率)`；DB 中 `t_product_in_profit` 37 行"profit_week=0 且 margin>0"，其 `costDetail.profit` 实为正数（如 pid 102184196314784553：profit_week=0、margin=65.89、costDetail.profit=35.95）。
- 影响：用户所见"毛利0/毛利率68%"；毛利被系统性低估，广告/库存/补货决策建立在错误数据上。
- 修复方向：禁止补零；sales7 缺失时标记 NEEDS_DATA，毛利留空并给出"7日销量缺失"原因；由统一引擎重算。

### GAP-02【P0】三套利润口径互不统一
- 证据：体系A `t_product_in_profit.profit_week`（选品预估，页面用）；体系B `t_amz_settlement_summary_sku_month.profit`（结算真实财务，279行健康，独立 Controller）；体系C `costDetail.profit`（单件明细）。`ProductInfoMapper.xml:1058-1062` 明确复用 A 作页面毛利。
- 影响：用户"两项指标可能来自不同计算链路"属实；无法核对、无法追溯。
- 修复方向：建立唯一利润结果服务/表（带 version），所有页面统一读取；A/B 并存期支持对比，不覆盖历史。

### GAP-03【P0】硬编码 15% 佣金兜底（违反"禁止硬编码/假设"）
- 证据：远端提交 187b7c29 `ProfitServiceImpl.java:1602`：`return sellingPrice × 0.15`（费率表无匹配时）。提交说明"配合生产导入 9 张预置费率表"（来源/权威性未验证）。
- 影响：佣金是利润关键扣项，硬编码会系统性扭曲毛利；且"9张表"未纳入本审计可信范围。
- 修复方向：改为可追溯费率或明确"费率缺失"状态；核实预置费率表权威来源。

### GAP-04【P0】财务交易明细表全空
- 证据：`t_amz_transaction_report`=0、`t_amz_payment_report`=0、`t_orders_financial`=0 行。
- 影响：无法逐笔追溯财务事件；退款/税费/调整的原始数据缺失，无法验证结算汇总正确性。
- 修复方向：核实 SP-API Finance 拉取链路（AEC-SYNC-FIN/FIN-DATA）为何未落库，补齐历史。

### GAP-05【P0】采购成本无历史版本
- 证据：`t_product_info` 仅有 `price` 列（单一当前价）；`t_product_price_his`=0 行；无 `%cost%` 表。
- 影响：违反原则第 6 条"禁止用当前采购价覆盖历史成本"；历史月份成本不可重算。
- 修复方向：新建采购成本历史表（SKU+生效月+成本+来源+版本），回溯历史。

### GAP-06【P1】父ASIN/商品主档关联覆盖不足
- 证据：`t_amz_settlement_summary_sku_month` 279 行中 parentasin 空 250 行(89.6%)、pid 空 250 行(89.6%)。
- 影响：无法按父 ASIN 汇总（用户要求 P1 功能）；结算数据无法关联商品主档做盈利分析。
- 修复方向：补 parentasin/pid 回填机制（按 asin→t_product_info 映射）。

### GAP-07【P1】头程物流分摊不可追溯
- 证据：db_amazon 无独立头程表（`%head%`/`%first%` 空）；头程散见 `t_product_in_profit.shipmentfee`/`local_shipment_item_fee`/`local_fifo_shipment_fee`，无批次/分摊依据（数量/重量/体积/手动）记录。
- 影响：违反"头程按发货批次关联 SKU 并记录分摊依据"要求。
- 修复方向：新建头程批次表 + 分摊明细（含依据类型与追溯）。

### GAP-08【P1】自定义费用无独立表
- 证据：`%custom%fee%` 无表；仅 `t_product_in_profit.othersfee`（金额），无来源/科目/规则版本。
- 影响：自定义费用不可分类、不可追溯、无法纳入科目映射。
- 修复方向：新建自定义费用表（交易ID/科目/金额/币种/规则版本）。

### GAP-09【P1】FBA 可售天数公式与目标不符
- 证据：`ProductInfoMapper.xml:257-270` 分子只含 fulfillable + reserved_fc_transfers + reserved_fc_processing，缺 inbound_shipped/inbound_receiving；日均仅 7/15/30 加权，不支持 60/90。
- 影响：库存/补货判断偏差；用户明确公式未落地。
- 修复方向：分子补两项入库数量；日均支持 7/30/60/90 可配置；保留 nullif 防除零。

### GAP-10【P1】库存明细报告空表
- 证据：`t_amz_rpt_inventory_detail`=0 行（`t_inventory_report`/`t_inventory_reserved_report` 各 2320 行有数据）。
- 影响：库存明细维度缺失（疑依赖其他表，需确认是否真需要）。
- 修复方向：确认该表用途，如需则补同步。

### GAP-11【P2】数据过期被主动置空，语义不明
- 证据：`ProductInProfitMapper.xml:39` 定期将 7 天前的 `profit_week` 置 NULL。
- 影响：history 利润被清空，无法追溯历史快照；与"历史可追溯"冲突。
- 修复方向：改为归档而非置空；保留历史利润快照。

### GAP-12【P2】费用重复计算风险（待核实）
- 证据：结算表同时有 `share_adv_spend_fee`（分摊广告费）、`rpt_adv_spend_fee`（报表广告费）、`rpt_adv_sales`（广告归因销售额）；广告表另有 `adv_spend7`。
- 影响：若统一引擎同时取结算分摊广告费与广告表花费，会重复扣除；rpt_adv_sales 若计入收入会重复。
- 修复方向：科目映射中明确唯一来源，去重规则写入版本化配置。

---

## 差距统计
- P0：5 项（GAP-01~05），P1：5 项（GAP-06~10），P2：2 项（GAP-11~12）。
- 阻断结论：在 GAP-01/02/03/04/05 修复前，无法交付"可信、可追溯、可重算"的利润底座；当前页面毛利数据不可信。
