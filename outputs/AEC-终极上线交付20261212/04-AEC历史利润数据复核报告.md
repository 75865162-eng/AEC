# AEC 历史利润数据复核报告（交付物 4）

> 基线：`main @ 9ec73987`　｜　2026-12-12　｜　依据：生产 db_amazon 实证 + 独立复算

## 一、复核范围

`t_profit_result_v2` 历史版本全量复核（生产只读）：

| 版本 | 治理前行数 | 有毛利行 | 复核结论 |
|---|---|---|---|
| v2.0.0-p0-backfill | 279（009已删） | 241 | 虚假：缺成本按0算，平均假毛利33% |
| v2.0.0-p0-recalc | 279 | 241 | 虚假：本轮实证，50/50 D1违规 |
| v2.0.0-p0-needsdata | 279 | 0 | 正确：缺成本返回 NULL |

## 二、recalc 虚假利润铁证（本轮新发现）

生产实测 recalc 279 行：
- purchase_cost / inbound_cost / custom_fee **100% NULL**；
- missing_items 明确标注 `广告推广费;产品采购成本;头程物流费;财务费用`；
- 但 241 行有毛利。

采样 `8X-3Z27-8K25`：
```
收入24.99 + 调整0 + 其他0 − 平台费3.75 − 退款0 − 广告0 − 仓储5.22
− 采购0 − 头程0 − 财务0 = 16.02
毛利率 = 16.02 / 24.99 × 100 = 64.11%
```
4 项必需成本按 0 代入，产出 64.11% 假毛利——违反 D1 红线。

## 三、独立复算（50 真实 SKU）

脚本 `L1-L5验收升级-20261212/recalc_final_50sku.py`（不调用被测引擎，纯 Decimal）：

| 结论 | 数量 |
|---|---|
| D1 违规（缺成本却有毛利） | 50/50 |
| 正确 NEEDS_DATA | 0 |
| 成本齐全可算 | 0 |

证据：`outputs/AEC-50SKU独立复算证据-20261212.json`

## 四、治理执行

- **009**（上一轮）：删除 backfill 279 行（备份表留存）。
- **012**（本轮）：删除 recalc 279 行（负责人授权"删除、不备份"；needsdata 覆盖同样 160 SKU，不丢可信数据；迁移前对 SELECT + 50SKU证据留存）。
- 治理后：`t_profit_result_v2` 仅存 needsdata 279 行，全部毛利 NULL（正确 NEEDS_DATA）。
- 配套 API 隔离：ProfitV2ServiceImpl.UNTRUSTED_CALC_VERSIONS = {backfill, recalc}。

## 五、版本可追溯

保留 calc_version / calc_time / raw_data_version / cost_version / recalc_reason 字段，历史可追溯；迁移脚本幂等、含前后对账。
