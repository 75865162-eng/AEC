---
name: fba-inbound-shipment
description: "从数量确认走到装箱、分仓和承运预览，费用步骤必须等人点头。 Walk quantity, packing, placement, and carrier preview, and wait for a yes on fees. Use when running 粒粒lili / Codex workflows that mention this skill; call tools via MCP server lili."
metadata: {"lili":{"category":"inventory","brand":"粒粒"}}
---

# FBA 入库货件 / FBA inbound shipment

## 这个技能做什么

从数量确认走到装箱、分仓和承运预览，费用步骤必须等人点头。

Walk quantity, packing, placement, and carrier preview, and wait for a yes on fees.

本手册是粒粒lili 离线/Codex 镜像。在线优先 `meta_load_skill`（slug=`fba-inbound-shipment`）拉服务端最新版；工具一律经 MCP server `lili` 调用。

## 什么时候用

处理「FBA 入库货件」或用户提到 FBA inbound shipment / `fba-inbound-shipment` 相关诉求时加载。也适用于 12 条粒粒工作流里点名本技能的步骤。

## 能力要点

- 按可售天数列出两周内可能断货的 SKU
- 结合在途、预留、促销峰值估补货量与最晚下单日
- 生成货件/入库计划预览
- 标出滞销与老化库存处理选项

## 本技能专项要点

- （按本技能摘要与步骤执行，遇缺口再查相邻技能）

## 步骤

按下面顺序执行；每一步结束先汇报再往下（写操作必须停在预览）。

1. 按可售天数列出两周内可能断货的 SKU。 建议先调 `restock_preview_shipment`。
2. 给出建议数量和最晚下单日期，等确认实际发货量。
3. 货件、分仓和承运进入审批。箱规和重量不明就不要猜。 变更类调用 `ads_prepare_changes` / 对应 prepare 工具生成预览。
4. 批准后只在沙盒生成货件草稿，不会提交 Amazon。

### 流程补充（分类手册）

- 补货量 = 目标可售天数 × 日均 − 在途 − 可售，再加安全库存。
- 大促前单独拉高峰系数，不要用平销日均硬套。
- 货件标签、箱唛、预处理要求按站点核对。

## 相关工具

- `restock_preview_shipment` — Dry-run a shipment before anything is created on Amazon: validates the selected restock rows into MSKUs and, when boxes_json is given, checks the packing plan and returns the REAL physical box count. A box may hold SEVERAL MSKUs — pass items[] per box for mixed boxes. boxes_json is a JSON array; each entry is {box_count, dimensions:{length,width,height,unit:IN|CM}, weight:{value,unit:LB|KG}, items
- `restock_create_shipment_draft` — STEP 1 — create an FBA inbound plan (DRAFT) on Amazon from selected restock rows. Runs the same validation as restock_preview_shipment and refuses if any row is invalid, so preview first. Ship-from address comes from inbound settings. Creates a plan on Amazon but nothing is committed or charged — abandoned drafts simply expire. rows_json as in restock_preview_shipment. Optionally pass boxes_json (
- `restock_prepare_placement` — STEP 5 — prepare the placement confirmation: re-reads the LIVE placement options from Amazon (fees can change), verifies the chosen option still exists and isn't expired, flags fee_changed against what the draft cached, and creates a one-time write plan (30 min). Returns the fee preview and the confirmation phrase restock_execute_placement requires. Show the seller the fees and get explicit approv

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

- `restock_preview_shipment` — Dry-run a shipment before anything is created on Amazon: validates the selected restock rows into MSKUs and, when boxes_json is given, checks the packing plan and returns the REAL physical box count. A box may hold SEVERAL MSKUs — pass items[] per box for mixed boxes. boxes_json is a JSON array; each entry is {box_count, dimensions:{length,width,height,unit:IN|CM}, weight:{value,unit:LB|KG}, items:[{msku,quantity}], client_box_ids?:[...]} where dimensions, weight and item quantities are PER physical box. Without boxes_json the box count is only a per-SKU estimate (box_count_source=ESTIMATED_SINGLE_SKU) and must not be used for quoting. Writes nothing to Amazon; it does one read-only lookup of each MSKU's prep/label owner so the preview shows the SAME prepOwner/labelOwner the create will submit (owners_resolved=false means Amazon could not be reached and the shown values are defaults). Rows are {style, color, size, quantity}; for dated goods (food, cosmetics, supplements…) add expiration (YYYY-MM-DD) and optionally manufacturing_lot_code per row — one expiration per SKU per plan (Amazon rule; different dates need separate plans). marketplace: optional site (US/CA/MX/UK/DE/JP… or a marketplace id); default is the store's own marketplace.
  - 类别：只读
  - 参数：
    - `boxes_json`（可选）
    - `marketplace`（可选）
    - `rows_json`（必填）
- `restock_create_shipment_draft` — STEP 1 — create an FBA inbound plan (DRAFT) on Amazon from selected restock rows. Runs the same validation as restock_preview_shipment and refuses if any row is invalid, so preview first. Ship-from address comes from inbound settings. Creates a plan on Amazon but nothing is committed or charged — abandoned drafts simply expire. rows_json as in restock_preview_shipment. Optionally pass boxes_json (same shape as restock_preview_shipment) when the packing is already decided — the draft then carries the real physical box count instead of a per-SKU estimate. marketplace as in preview (the plan's destination marketplace). If Amazon is slow, returns operation_pending with the draft_id — call restock_get_shipment_draft later to settle it; never re-create (that makes a duplicate plan).
  - 类别：会写入/预览
  - 参数：
    - `boxes_json`（可选）
    - `marketplace`（可选）
    - `rows_json`（必填）
- `restock_prepare_placement` — STEP 5 — prepare the placement confirmation: re-reads the LIVE placement options from Amazon (fees can change), verifies the chosen option still exists and isn't expired, flags fee_changed against what the draft cached, and creates a one-time write plan (30 min). Returns the fee preview and the confirmation phrase restock_execute_placement requires. Show the seller the fees and get explicit approval before executing — placement confirmation is charged by Amazon and irreversible. Free to prepare.
  - 类别：只读
  - 参数：
    - `draft_id`（必填）
    - `placement_option_id`（必填）

> 工具调用与审批纪律见本目录顶层 `README.md`（全局规则，仅此一份）。
