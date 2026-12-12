# -*- coding: utf-8 -*-
"""
终极上线 · 50 真实 SKU 独立复算（不调用被测引擎）。
纪律：纯 Python Decimal 按 D1 公式重算，验证库值是否违反「缺必需成本→NEEDS_DATA，不补零」。

D1 公式（PROFIT-FORMULA-SPEC / UniformProfitEngine 口径）：
  毛利润 = 销售收入 + 销售调整 + 其他收入 - 平台费 - 退款 - 广告费 - 仓储费 - 采购成本 - 头程 - 财务费用
  必需成本项 = 广告费/仓储费/采购成本/头程/财务费用，任一为 NULL → 毛利应为 null（NEEDS_DATA）
  （平台费、退款按既有口径：null 视作 0，非"未采集成本"）
  毛利率 = 毛利润 / 销售收入 × 100；销售收入<=0 → null
"""
import os
from decimal import Decimal, ROUND_HALF_UP

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "recalc_input_tsv", "profit_50sku_final.tsv")

REQUIRED = ["ad_fee", "storage_fee", "purchase_cost", "inbound_cost", "custom_fee"]


def D(x):
    if x in ("NULL", "", "\\N", None):
        return None
    try:
        return Decimal(x)
    except Exception:
        return None


def nz(x):
    return x if x is not None else Decimal("0")


def recompute(row):
    income = nz(row["sales_income"]) + nz(row["sales_adjust"]) + nz(row["other_income"])
    missing = [k for k in REQUIRED if row[k] is None]
    if missing:
        return None, missing  # NEEDS_DATA：不产出毛利
    cost = (nz(row["platform_fee"]) + nz(row["refund_fee"]) +
            row["ad_fee"] + row["storage_fee"] + row["purchase_cost"] +
            row["inbound_cost"] + row["custom_fee"])
    gp = income - cost
    sales = nz(row["sales_income"])
    gm = (gp * 100 / sales).quantize(Decimal("0.00000001"), ROUND_HALF_UP) if sales > 0 else None
    return (gp, gm), []


rows = []
with open(SRC, encoding="utf-8") as f:
    for line in f:
        p = line.rstrip("\n").split("\t")
        if len(p) < 17:
            continue
        rows.append(dict(zip(
            ["sku", "marketplace", "sales_income", "sales_adjust", "other_income",
             "platform_fee", "refund_fee", "ad_fee", "storage_fee", "purchase_cost",
             "inbound_cost", "custom_fee", "gross_profit", "gross_margin",
             "data_completeness", "missing_items", "calc_version"], p)))

violations = []   # 缺成本却产出毛利（D1 违规）
consistent = []   # 缺成本且毛利为 NULL（正确）
detail = []
for r in rows:
    par = {k: D(r[k]) for k in ["sales_income", "sales_adjust", "other_income", "platform_fee",
                                "refund_fee", "ad_fee", "storage_fee", "purchase_cost",
                                "inbound_cost", "custom_fee"]}
    (res, missing) = recompute(par)
    db_gp = D(r["gross_profit"])
    expected_needs = bool(missing)
    actual_has_margin = db_gp is not None
    verdict = "D1违规:缺成本却有毛利" if (expected_needs and actual_has_margin) else (
        "正确:NEEDS_DATA" if (expected_needs and not actual_has_margin) else "成本齐全")
    if expected_needs and actual_has_margin:
        violations.append(r["sku"])
    elif expected_needs and not actual_has_margin:
        consistent.append(r["sku"])
    detail.append({
        "sku": r["sku"], "calc_version": r["calc_version"],
        "缺失必需成本": missing, "库毛利": r["gross_profit"],
        "库毛利率": r["gross_margin"], "完整率": r["data_completeness"],
        "判定": verdict})

print("=== 50 SKU 独立复算汇总 ===")
print("样本数:", len(detail))
print("D1违规(缺成本却有毛利):", len(violations))
print("正确NEEDS_DATA(缺成本且NULL):", len(consistent))
print("成本齐全可算:", len(detail) - len(violations) - len(consistent))
print()
print("=== 前5个违规样本 ===")
for d in [x for x in detail if x["判定"].startswith("D1违规")][:5]:
    print(" ", d["sku"], "缺失=", d["缺失必需成本"], "库毛利=", d["库毛利"], "毛利率=", d["库毛利率"])

import json
out = os.path.join(os.path.dirname(HERE), "AEC-50SKU独立复算证据-20261212.json")
with open(out, "w", encoding="utf-8") as f:
    json.dump({"meta": {"脚本": "recalc_final_50sku.py", "纪律": "独立复算不调用被测引擎",
                        "口径": "D1 缺必需成本→NEEDS_DATA不补零", "样本数": len(detail),
                        "数据源": "生产 db_amazon t_profit_result_v2 真实数据"},
               "summary": {"D1违规": len(violations), "正确NEEDS_DATA": len(consistent),
                           "成本齐全": len(detail) - len(violations) - len(consistent)},
               "detail": detail}, f, ensure_ascii=False, indent=2)
print("\n证据已写入:", out)
