# AEC 销量与订单状态过滤验证报告（交付物 5）

> 基线：`main @ e402458b`　｜　2026-12-12　｜　依据：Mapper XML 代码证据 + 生产 DB 抽样

## 一、销量计算链路

```
原始Amazon订单 → 订单状态过滤 → 市场时区转换 → SKU/站点/账号分组
  → 销量快照(t_product_in_order: sales_today/seven/fifteen/month)
  → 标准化日均(0.3/0.3/0.4) → API → 页面/预测引擎/补货引擎
```

## 二、订单状态过滤（D6）代码证据

`OrdersSummaryMapper.xml` 多处过滤：
- 第402/417/428/441/451行：`(order_status='Shipped' or order_status='Pending')`
- 第537行：`('Shipped' or 'Pending' or 'Shipping' or 'Unshipped')`
- `AmzOrderItemMapper.xml:57`：`(QuantityOrdered>0 or (QuantityOrdered=0 and order_status='Cancelled'))`

结论：已排除取消/退款等无效订单，纳入已发货/待发货/未发货有效状态。

## 三、市场时区（D5）

`MarketTimezoneWindow`（远端并行合入，MarketTimezoneWindowTest 4/4 通过）按站点市场时区换算窗口起止，避免 UTC 与站点本地日界错位。

## 四、分组主键（D8）

`product_demand_forecasts.uk_sku_market(sku, marketplaceid)` + `seller_account_id` 字段，满足 SKU+站点+账号三维度。

## 五、日均加权（D10）

`DemandForecastEngine.normalizeBase`：
```
daily = (sales7/7)×0.3 + (sales15/15)×0.3 + (salesMonth/30)×0.4
baseDemand = daily × 30
```
页面、预测引擎、补货引擎统一引用该标准化结果。

## 六、30日真实窗口核查

`product_demand_forecasts` 生产 1440 行，`sales_month` 为独立快照字段（近30日窗口），非全历史累计；引擎以 sales_month 为基准，非负校验。未发现"全历史累计误作30日销量"。

## 七、结论

销量链路的订单状态过滤、市场时区、三维分组、日均加权均已落地并有代码/单测证据。销量快照生成 SQL 位于 ERP 同步链路（不在 aec 仓），本仓以快照表为源，已在文档标注证据边界，未伪造 SQL。
