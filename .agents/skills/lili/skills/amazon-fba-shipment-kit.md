---
name: amazon-fba-shipment-kit
description: "把箱唛、提货交接和报价整理成一票货的资料清单。 Assemble labels, handoff notes, and the quote into one shipment kit. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"inventory","brand":"粒粒"}}
---

# FBA 发货资料包 / FBA shipment kit

## 这个技能做什么

把箱唛、提货交接和报价整理成一票货的资料清单。

Assemble labels, handoff notes, and the quote into one shipment kit.

本手册是粒粒lili 离线/Codex 镜像。在线优先 `meta_load_skill`（slug=`amazon-fba-shipment-kit`）拉服务端最新版；工具一律经 MCP server `lili` 调用。

## 什么时候用

处理「FBA 发货资料包」或用户提到 FBA shipment kit / `amazon-fba-shipment-kit` 相关诉求时加载。也适用于 12 条粒粒工作流里点名本技能的步骤。

## 能力要点

- 按可售天数列出两周内可能断货的 SKU
- 结合在途、预留、促销峰值估补货量与最晚下单日
- 生成货件/入库计划预览
- 标出滞销与老化库存处理选项

## 本技能专项要点

- （按本技能摘要与步骤执行，遇缺口再查相邻技能）

## 步骤

按下面顺序执行；每一步结束先汇报再往下（写操作必须停在预览）。

1. 按可售天数列出两周内可能断货的 SKU。 建议先调 `restock_get_shipment_labels`。
2. 给出建议数量和最晚下单日期，等确认实际发货量。
3. 货件、分仓和承运进入审批。箱规和重量不明就不要猜。
4. 批准后只在沙盒生成货件草稿，不会提交 Amazon。

### 流程补充（分类手册）

- 补货量 = 目标可售天数 × 日均 − 在途 − 可售，再加安全库存。
- 大促前单独拉高峰系数，不要用平销日均硬套。
- 货件标签、箱唛、预处理要求按站点核对。

## 相关工具

- `restock_get_shipment_labels` — STEP 10 — box label (箱唛) download links, one per shipment (optional shipment_id narrows to one). NOTE: Amazon's links expire in ~15 SECONDS — tell the seller to download immediately, and simply re-call this tool for a fresh link anytime. page_type: PackageLabel_Letter_4 (default) / PackageLabel_Letter_2 / PackageLabel_Letter_6 and other v0 enums; label_type: BARCODE_2D (default) / UNIQUE / PALLET 
- `restock_get_shipment_draft` — One FBA inbound draft in full: stage, items, totals, the options Amazon returned for the current step (packing/placement), selected option ids, last error if a step failed, and next_action saying exactly which tool to call next.
- `restock_list_shipment_drafts` — Recent FBA inbound shipment drafts: draft_id, name, stage, unit/box totals, created time, and what to do next for the latest one. The draft walks stages created → packing → placement →（二期）transportation → labels.

## 输出格式

- 补货清单（数量、最晚下单日）
- 货件预览 / 资料包
- 滞销处理建议

默认收尾：
1. 三句话结论（发生了什么 / 原因 / 这周先做什么）
2. 按优先级排序的动作清单（预估影响 + 负责人角色）
3. 需要运营去卖家后台确认的开放问题

---

## 本 skill 的 MCP 工具调用（经 `lili` server）

- `restock_get_shipment_labels` — STEP 10 — box label (箱唛) download links, one per shipment (optional shipment_id narrows to one). NOTE: Amazon's links expire in ~15 SECONDS — tell the seller to download immediately, and simply re-call this tool for a fresh link anytime. page_type: PackageLabel_Letter_4 (default) / PackageLabel_Letter_2 / PackageLabel_Letter_6 and other v0 enums; label_type: BARCODE_2D (default) / UNIQUE / PALLET (托盘发货, requires number_of_pallets). Carton labels cover every box submitted for the shipment. Paging: page_size (1–1000) + page_start_index fetch labels page by page — required by Amazon for own-carrier truck (LTL/FTL) shipments, which this tool pages automatically; it also retries with paging when Amazon asks for PageSize. Each page returns its own link (download_urls). Labels can always be re-fetched — never rebuild the shipment to get labels.
  - 类别：只读
  - 参数：
    - `draft_id`（必填）
    - `label_type`（可选）
    - `number_of_pallets`（可选）
    - `page_size`（可选）
    - `page_start_index`（可选）
    - `page_type`（可选）
    - `shipment_id`（可选）
- `restock_get_shipment_draft` — One FBA inbound draft in full: stage, items, totals, the options Amazon returned for the current step (packing/placement), selected option ids, last error if a step failed, and next_action saying exactly which tool to call next.
  - 类别：只读
  - 参数：
    - `draft_id`（必填）
- `restock_list_shipment_drafts` — Recent FBA inbound shipment drafts: draft_id, name, stage, unit/box totals, created time, and what to do next for the latest one. The draft walks stages created → packing → placement →（二期）transportation → labels.
  - 类别：只读
  - 参数：
    - `limit`（可选）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
