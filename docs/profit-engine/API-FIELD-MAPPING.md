# API 字段级映射审计（API-FIELD-MAPPING）

日期：2026-12-11
状态口径（严格，未核实不标正常）：
- ✅ 已接入且正常落库
- ⚠️ 已接入但未落库 / 已落库但未参与计算
- ❌ API未接入 / 数据关联失败 / 数据同步失败 / 历史数据不完整
- ➖ 不适用

说明：本表基于代码静态审计 + 生产库只读检查。API 原始字段名参考 Amazon SP-API / Ads API 官方模型（本地 `amazon-sp-api` 模块含对应 model 类）。"参与利润计算"指是否进入当前利润页面所用的 `t_product_in_profit.profit_week` 或结算利润表 `settlement_summary_sku_month.profit`。

---

## 一、SP-API Finance（财务结算）

| 字段(利润要素) | API接口 | API原始字段 | 数据库表 | 数据库字段 | 同步状态 | 参与利润计算 |
|---|---|---|---|---|---|---|
| 销售收入 | GET_FINANCIAL_EVENTS / Settlement | principal / orderAmount | t_amz_settlement_summary_sku_month | principal | ✅ 汇总表落库(279行) | ✅ 结算利润 |
| 平台佣金 | Settlement | commission / referralFee | t_amz_settlement_summary_sku_month | commission | ✅ | ✅ 结算利润 |
| FBA费用 | Settlement | fbafee / feeAmount | 同上 | fbafee | ✅ | ✅ |
| 退款 | Settlement | refund / refundAmount | 同上 | refund | ✅ | ✅ |
| 运费 | Settlement | shipping | 同上 | shipping | ✅ | ✅ |
| 促销折扣 | Settlement | promotion | 同上 | promotion | ✅ | ✅ |
| 税费 | Settlement | tax | 同上 | tax | ✅ | ✅ |
| 其他费用 | Settlement | otherfee | 同上 | otherfee | ✅ | ✅ |
| 仓储分摊 | Settlement share | — | 同上 | share_storage_fee / share_long_storage_fee | ✅ | ✅ |
| 广告花费分摊 | Settlement share | — | 同上 | share_adv_spend_fee | ✅ | ⚠️ 与广告表可能重复(待去重) |
| 广告归因销售额 | Ads attributedSales | attributedSales | 同上 | rpt_adv_sales | ⚠️ 落库 | ❌ 不得计入收入(GAP-12) |
| 财务交易明细(逐笔) | GET_FINANCIAL_EVENTS | ShipmentEvent/Retrocharge/Adjustment | t_amz_transaction_report | — | ❌ **0 行** | ❌ 未落库 |
| 付款明细 | GET_FINANCIAL_EVENTS | DirectPayment/CouponPayment | t_amz_payment_report | — | ❌ **0 行** | ❌ |
| 订单财务流水 | Finance | — | t_orders_financial | — | ❌ **0 行** | ❌ |
| 退货/赔付 | Settlement | reimbursement | 同上 | share_reimbursement_fee / rpt_reimbursements_fee | ✅ | ✅ |

SDK 证据：`amazon-sp-api/.../model/finances/` 含 ShipmentEvent、Retrocharge、Adjustment、CouponPayment、DirectPayment 等模型类。结论：**SDK 已接入，但明细表未落库，仅结算汇总落库**。

---

## 二、SP-API Inventory / FBA Fee

| 字段 | API接口 | API原始字段 | 数据库表 | 数据库字段 | 同步状态 | 参与利润计算 |
|---|---|---|---|---|---|---|
| FBA可售 | GET_FINANCIAL_EVENTS / Inventory | afn_fulfillable_quantity | t_inventory_report | afn_fulfillable_quantity | ✅ 2320行 | ➖ 库存计算 |
| 预留-客户订单 | Inventory | reserved_customerorders | t_inventory_reserved_report | reserved_customerorders | ✅ 2320行 | ➖ |
| 预留-转运 | Inventory | reserved_fc_transfers | 同上 | reserved_fc_transfers | ✅ | ➖ |
| 预留-处理中 | Inventory | reserved_fc_processing | 同上 | reserved_fc_processing | ✅ | ➖ |
| 入库已发货 | Inventory | afn_inbound_shipped_quantity | t_inventory_report | afn_inbound_shipped_quantity | ⚠️ 字段存在未纳入可售天数 | ❌ GAP-09 |
| 入库接收中 | Inventory | afn_inbound_receiving_quantity | 同上 | afn_inbound_receiving_quantity | ⚠️ 同上 | ❌ GAP-09 |
| 库存明细报告 | Inventory Report | — | t_amz_rpt_inventory_detail | — | ❌ 0行 | ❌ GAP-10 |
| FBA预估费用 | FbaFeeReport | estimatedFeeTotal / estimatedReferralFeePerUnit | t_fba_estimated_fees | — | ✅ | ✅ 用于 profit_week(选品口径) |

---

## 三、Amazon Ads API

| 字段 | API接口 | API原始字段 | 数据库表 | 数据库字段 | 同步状态 | 参与利润计算 |
|---|---|---|---|---|---|---|
| 广告花费(7日) | SP Campaigns/ProductAds | cost / spend | t_product_in_adv | adv_spend7 | ✅ 247行 | ⚠️ 仅 profitall 扣减，非 profit_week |
| 广告销售额(7日) | Ads attributed | attributedSales | t_product_in_adv | adv_sales7 | ⚠️ 12-10修正为真实销售额 | ❌ 不得当收入 |
| 曝光/点击 | Ads | impressions/clicks | t_product_in_adv | adv_impr7/adv_clicks7 | ✅ | ➖ |
| ACoS/CPC | Ads | — | t_product_in_adv | adv_acos7/adv_cpc7 | ✅ 派生 | ➖ |
| 广告原始报表(rpt2) | Ads report | — | db_amazon_adv.t_amz_adv_rpt2_sp_* | 多表 | ✅ 30+表 | ❌ 汇总后才用 |

---

## 四、成本 / 汇率 / 自定义费用

| 字段 | 来源 | 数据库表 | 数据库字段 | 同步状态 | 参与利润计算 |
|---|---|---|---|---|---|
| 采购成本(当前) | ERP维护 | t_product_info | price | ✅ 单值 | ✅ |
| 采购成本(历史) | — | t_product_price_his | — | ❌ 0行 | ❌ GAP-05 |
| 头程物流分摊 | — | t_product_in_profit | shipmentfee | ⚠️ 金额无批次依据 | ⚠️ |
| 自定义费用 | — | t_product_in_profit | othersfee | ⚠️ 金额无科目/规则版本 | ⚠️ GAP-08 |
| 汇率 | ERP维护 | t_exchangerate | rate | ✅ 31行 | ✅ 币种转换 |

---

## 五、映射审计结论
1. 结算汇总财务字段（收入/佣金/FBA/退款/税/促销/分摊）落库完整且参与"结算利润"——可作为统一引擎的财务底座。
2. 财务**逐笔交易明细全空**（transaction/payment/orders_financial），无法逐笔追溯，违反"每笔原始交易须有交易ID/时间/科目/规则版本"要求。
3. SP-API SDK 已接入但未落明细表。
4. 成本无历史、头程无批次、自定义费用无科目——三项成本能力不满足要求。
5. 广告归因销售额、结算广告分摊、广告表花费三者并存，必须明确唯一来源防重复。
6. 所有"⚠️/❌"项在确认前不得标记为正常。
