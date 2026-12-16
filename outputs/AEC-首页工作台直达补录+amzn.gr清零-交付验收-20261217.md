# AEC 首页问题工作台「点击直达补录」+ amzn.gr 残留清零 —— 交付验收报告

> 时间：2026-12-17 00:20　｜　commit：`02c6fb5eef23`　｜　部署：`release-02c6fb5e`，result=success，PASS=10/FAIL=0/SKIP=2

## 一、用户诉求与处置

| 诉求 | 处置 | 结果 |
|---|---|---|
| 首页点「修复」显示"暂不支持首页补录"，跳过去不知道去哪找 | 跳转携带 sku/asin/marketplaceid，目标页读 query 预填并自动查询定位 | ✅ 直达该 SKU |
| 库存健康分档修复要能直接点到"填数据的地方" | R5 repair_route=`/amazon/sales/replenish3`，该页已加 SKU 预填 | ✅ |
| 商品上架日期缺失里混着 amzn.gr SKU（本该过滤删除） | 数据清零 221 条 + R7/R5 规则加 amzn.gr 过滤 | ✅ 残留=0 |
| 日期用 API 有数据的拉回来 | 确认 openDate 唯一源是 All-List 报告（已受 SkuFilteringBufferedReader 保护）；历史老 SKU 报告本身无 open-date 列，无法强拉；保留 API 同步链路，真缺的走首页手填 | ⚠️ 见第五节 |

## 二、根因审计（代码 + 生产数据双重核实）

1. **首页数据流**：`/home` = 数据质量中心 DHC，问题只来自 `t_dq_issue`，由 `t_dq_rule`（enabled=1）经 `DqDetectEngine` 扫描生成。
2. **跳转不定位**：前端 `openRepair()` 原只 `router.push({path})` 不带 SKU；4 个目标页都不读 URL query → 跳过去停在列表顶部，用户得在整站里自己找。
3. **amzn.gr 回潮真相**（关键）：生产 `t_product_info` openDate 缺失 631 条，其中 **221 条是 amzn.gr 残留**（长期规则"永不入库"但历史没删净）；而 020 新增的 R7 规则 `WHERE openDate IS NULL` 又**没过滤 amzn.gr**，把这批垃圾扫上首页。
4. **openDate 影响面**：`getAvgSales()` 用 openDate 缩短新品期分母，`isNewProduct(openDate,7)` 判新品；openDate 为 null 时按"成熟老品"兜底（完整 30/15/7 天窗口、不当新品）→ **对存量老品补货无实质影响，仅真新品(<30天)算不准**。

## 三、改动清单（commit 02c6fb5e）

**前端（4 文件 + 1 子组件）**
- `dq/index.vue`：`openRepair()` 携带 sku/asin/marketplaceid query，采用后端已修正的 repairRoute（不再硬编码失效路径）。
- `sales/replenish3/index.vue`、`listing/products/index.vue`、`profit/product_strategy/index.vue`、`erp/baseinfo/material/components/header.vue`：mounted 读 URL query 预填 SKU/站点并自动查询定位。

**规则/SQL（3 文件）**
- `020-...sql`：R5/R7 check/count/evidence 三条 SQL 加 amzn.gr 过滤（大小写不敏感，sku/asin 双字段）。
- `022-dq-exclude-amzngr-open-date-health.sql`（新增）：UPDATE 生产已存在 R5/R7 规则 SQL + 清除关联 OPEN issue（先备份）。
- `rollback-022-...sql`（新增）：回滚。

> 注：并发会话已提交 `021-dq-fix-repair-route.sql` 从后端把失效 repair_route 修正为在册路径，本次前端改动与其互补，无冲突；我的迁移因此改号 022。

## 四、生产执行与验收

1. **备份后删除 amzn.gr 残留**（用户授权"直接删"，仍按长期规则先备份）：
   - 备份表：`_bak_amzngr_product_20261216`(221) / `_bak_amzngr_issue_20261216`(221) / `_bak_amzngr_evidence_20261216`(221)。
   - 删除：`t_product_info` 221 + `t_dq_issue` 221 + `t_dq_issue_evidence` 221。
   - 校验：三表 amzn.gr 残留 **0**，备份完整可回滚。
2. **022 迁移执行**：R7/R5 规则 SQL 更新成功（excl_amzngr 校验=1）。
3. **部署**：cloud-prebuilt 包 SHA256 OK → dry-run 通过 → --apply：result=success、rolled_back=false、PASS=10/FAIL=0/SKIP=2。
4. **线上验收**：7 服务 active（gateway/admin/ai/amazon/amazon-adv/data/erp）；web https://aecob.com=200、本机 8080=200；版本 `02c6fb5e`；Nacos 未带 token 查询 403（鉴权生效正常）。
5. **规则口径**：R7 新口径命中 410（真实缺 openDate），amzn.gr 残留 0；repair_route 全部为在册路径。

## 五、剩余事项 / 注意

- **API 回填 openDate 的边界**：唯一数据源 All-List 报告的 open-date 列对历史老 SKU 多为空，触发同步也不保证补回；本次未强行触发全站报告重拉（避免大面积数据波动）。真缺的 410 条由首页「修复」跳本地产品页手填，或后续按站点灰度重拉报告补齐。
- 存量 OPEN 上架日期 issue 209 条，下次定时扫描（scan-scheduled）会按新规则口径刷新到 410 条真实 SKU。
- 备份表保留用于回滚，不参与前端展示。
- 锁文件 `/opt/aec/.deploy-release.lock` 为空壳（flock 无进程持有不影响下次部署），未手动删除。

---

## 六、返工：点击「修复」仍弹"暂不支持首页补录"的根因与二次修复（2026-12-17 01:40）

### 现象
首轮部署后用户反馈：首页问题工作台点「修复」，**仍提示"该类型暂不支持首页补录，请走既有修复入口"**。

### 真正根因（首轮遗漏）
不是前端跳转逻辑，也不是 021 快照问题，而是**后端 `DqIssueMapper.xml` 的 `upsertIssue` 从未写入 `repair_route` 列**：
- `DqDetectEngine.buildBase()` 虽 `i.setRepairRoute(r.getRepairRoute())` 设了值；
- 但 `upsertIssue` 的 INSERT 列清单/VALUES **不含 repair_route**，从首次扫描起所有 issue 的该列**一直是 NULL**；
- 021 只修了规则表 `t_dq_rule.repair_route`（有值），issue 表这列是另一套、从未写入；
- 前端 `openRepair()` 取 `row.repairRoute` 为空 → 弹提示卡死。
- 生产实测：OPEN issue 中 repair_route 为空的达 **2010 条**（覆盖全部规则）。

### 处置（三层）
1. **数据回填（即时生效）**：按 `rule_code` 从 `t_dq_rule` JOIN 回填 2010 条 issue 的 `repair_route`，OPEN 空路由归零；备份 `_bak_issue_repairroute_20261217`（2010 行，可回滚）。
2. **后端根治**：`DqIssueMapper.upsertIssue` 的 INSERT/VALUES/`ON DUPLICATE KEY UPDATE` 三处补 `repair_route`——新扫描写入、规则路由变更时存量自动刷新，免维护。
3. **前端兜底**：`dq/index.vue` 加 `repairRouteFallback`（13 条规则码→在册路由），`repairRoute||fallback` 取值，任何漏写场景都直达补录页，杜绝卡死。

### 交付与验收（二次）
- commit `1e9a5baf` → push → 部署 `release-1e9a5baf`，`result=success`、`rolled_back=false`。
- 7 服务 active、web 200、前端新 js `index-QR-IwKRP.js` 上线。
- 生产 `app-classes/amazon/mapper/dq/DqIssueMapper.xml` 已含 `repair_route = VALUES(repair_route)`（根治上线）。
- 生产 OPEN 空路由 = **0**，规则表路由（上架日期→localproduct、库存健康→replenish3、标签→localproduct）与前端兜底表一致。
- 远端同步 0/0（注：部署 SSH 客户端 180s PipeTimeout 属客户端断连，服务器日志明确部署成功，未回滚）。
