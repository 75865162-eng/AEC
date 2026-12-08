#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
真实 Amazon Ads API 联调 —— 测试 Excel 生成器。

目的：按测试对象 ID 自动生成标准表头 Excel，避免手写表头出错或被字段字典静默丢弃。

重要（实测审计结论）：
  Controller 模板下载里的 "Campaign名称" / "AdGroup名称" / "目标默认竞价" 三列
  在 FieldMappingServiceImpl 字典中无法归一化（norm 后不以任何字典 key 开头），
  会被静默忽略。本生成器只使用可被精确识别的表头：
    CampaignName -> campaignname, AdGroupName -> adgroupname, 默认竞价 -> defaultbid。

用法：
  python3 gen_adv_batch_test_excel.py --config items.json --out /path/to/test.xlsx
  python3 gen_adv_batch_test_excel.py --config items.json --out /path/to/test.xlsx --with-invalid-demo

配置文件格式（全部为真实测试对象，禁止占位符/Mock）：
{
  "profileId": "123456789",
  "marketplace": "US",
  "items": [
    {"entityType":"CAMPAIGN","campaignId":"...","operation":"UPDATE","targetState":"paused"},
    {"entityType":"CAMPAIGN","campaignId":"...","operation":"UPDATE","targetBudget":"120.00"},
    {"entityType":"ADGROUP","adgroupId":"...","operation":"UPDATE","targetDefaultBid":"1.20"},
    {"entityType":"KEYWORD","keywordId":"...","operation":"UPDATE","targetBid":"1.50"},
    {"entityType":"KEYWORD","keywordId":"...","operation":"UPDATE","targetState":"enabled"}
  ]
}

字段映射（标准表头 -> 标准字段，来源 FieldMappingServiceImpl.DICT）：
  对象类型=entitytype, ProfileID=profileid, Marketplace=marketplace,
  CampaignID=campaignid, CampaignName=campaignname, AdGroupID=adgroupid,
  AdGroupName=adgroupname, KeywordID=keywordid, 关键词=keywordtext,
  匹配类型=matchtype, 操作=operation, 目标状态=state_target,
  目标竞价=bid_target, 目标预算=budget_target, 默认竞价=defaultbid
"""
import argparse
import json
import sys
from openpyxl import Workbook

HEADERS = [
    "对象类型", "ProfileID", "Marketplace", "CampaignID", "CampaignName",
    "AdGroupID", "AdGroupName", "KeywordID", "关键词", "匹配类型", "操作",
    "目标状态", "目标竞价", "目标预算", "默认竞价",
]

# 校验器支持的操作/状态值（来源 BatchConstants / AdChangeValidationServiceImpl）
VALID_ENTITY = {"CAMPAIGN", "ADGROUP", "KEYWORD"}
VALID_STATE = {"enabled", "paused"}


def build_row(item, profile_id, marketplace):
    entity = str(item.get("entityType", "")).strip().upper()
    if entity not in VALID_ENTITY:
        raise ValueError("entityType 非法：%s（仅 CAMPAIGN/ADGROUP/KEYWORD）" % item.get("entityType"))
    op = str(item.get("operation", "UPDATE")).strip().upper()
    row = {h: "" for h in HEADERS}
    row["对象类型"] = entity
    row["ProfileID"] = profile_id
    row["Marketplace"] = marketplace
    row["操作"] = op
    row["CampaignID"] = str(item.get("campaignId", "") or "")
    row["CampaignName"] = str(item.get("campaignName", "") or "")
    row["AdGroupID"] = str(item.get("adgroupId", "") or "")
    row["AdGroupName"] = str(item.get("adgroupName", "") or "")
    row["KeywordID"] = str(item.get("keywordId", "") or "")
    row["关键词"] = str(item.get("keywordText", "") or "")
    row["匹配类型"] = str(item.get("matchType", "") or "")

    if "targetState" in item:
        v = str(item["targetState"]).strip().lower()
        if v not in VALID_STATE:
            raise ValueError("targetState 非法：%s（仅 enabled/paused）" % item["targetState"])
        row["目标状态"] = v
    if "targetBid" in item:
        row["目标竞价"] = str(item["targetBid"])
    if "targetBudget" in item:
        row["目标预算"] = str(item["targetBudget"])
    if "targetDefaultBid" in item:
        row["默认竞价"] = str(item["targetDefaultBid"])

    # 至少有一个目标字段，否则校验会 NO_TARGET
    if not any(row[k] for k in ("目标状态", "目标竞价", "目标预算", "默认竞价")):
        raise ValueError("第 %s 项未指定任何目标字段（targetState/targetBid/targetBudget/targetDefaultBid）" % item)
    return [row[h] for h in HEADERS]


def main():
    ap = argparse.ArgumentParser(description="联调测试 Excel 生成器")
    ap.add_argument("--config", required=True, help="测试对象 JSON 配置路径")
    ap.add_argument("--out", required=True, help="输出 xlsx 路径")
    ap.add_argument("--with-invalid-demo", action="store_true",
                    help="追加一个异常样例 Sheet（仅用于验证校验阻断，不用于正式联调上传）")
    args = ap.parse_args()

    with open(args.config, "r", encoding="utf-8") as f:
        cfg = json.load(f)

    profile_id = str(cfg.get("profileId", "") or "")
    marketplace = str(cfg.get("marketplace", "") or "")
    items = cfg.get("items", [])
    if not profile_id or not items:
        print("配置错误：profileId 与 items 不能为空", file=sys.stderr)
        sys.exit(2)

    wb = Workbook()
    ws = wb.active
    ws.title = "批量调整"
    ws.append(HEADERS)
    for it in items:
        ws.append(build_row(it, profile_id, marketplace))

    if args.with_invalid_demo:
        bad = wb.create_sheet("异常样例")
        bad.append(HEADERS)
        # 非法值：ARCHIVED 状态、负数竞价、零预算、不支持对象
        bad.append(["CAMPAIGN", profile_id, marketplace, "", "示例活动", "", "", "", "", "",
                    "UPDATE", "archived", "", "", ""])
        bad.append(["KEYWORD", profile_id, marketplace, "", "", "", "", "123456789", "示例词", "EXACT",
                    "UPDATE", "", "-1", "", ""])
        bad.append(["CAMPAIGN", profile_id, marketplace, "", "示例活动", "", "", "", "", "",
                    "UPDATE", "", "", "0", ""])
        bad.append(["CAMPAIGN", profile_id, marketplace, "", "示例活动", "", "", "", "", "",
                    "DELETE", "enabled", "", "", ""])

    wb.save(args.out)
    print("已生成：%s（Sheet: %s，数据行: %d）" % (
        args.out, ", ".join(wb.sheetnames), len(items)))


if __name__ == "__main__":
    main()
