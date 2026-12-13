# AEC amzn.gr. 开头 SKU：永不拉取 + 存量清理（2026-12-14）

## 一、需求
1. `amzn.gr` 开头的 SKU 不要拉回本地（系统）；固定到长期记忆。
2. 之前的数据全部删掉。
3. `https://aecob.com/home` 页面还有这个数据 → 需清掉。

## 二、根因与数据分布
- `amzn.gr.` 是 amazon.gr（希腊站）生成的虚拟物流 SKU，商品早已不在 listing/pricing（历史 404），属残留残缺商品（name/price 多为 NULL）。它们随官方报告反复拉回，污染库存/订单/财务/FBA 库，并被数据质量中心扫成"成本缺失"问题显示在首页。
- 清理前生产 `db_amazon` 命中 **25 张业务表约 4807 行**（t_product_info 884、t_inventory_report 884、t_inventory_reserved_report 884、t_inventory_report_his 821、t_orders_report 260、t_orders_summary 224 等），另有 `t_dq_issue` 15 条 + `t_dq_issue_evidence` 30 条关联数据。

## 三、做的三件事

### 1. 代码层杜绝再拉回（两道防线）
| 防线 | 位置 | 机制 |
|---|---|---|
| 报告拉取公共入口 | `ReportServiceImpl.download()` | 传给 39+ 报告解析器的 BufferedReader 统一包成 `SkuFilteringBufferedReader`，丢弃任一 TSV/CSV 字段以 `amzn.gr.` 开头的整行 |
| 商品同步 | `ProductBatchSyncServiceImpl.syncOne()` | 拿到 sku 后若以 `amzn.gr.` 开头直接跳过（第二道防线） |

- 判定口径：字段值（trim、允许前置引号）以 `amzn.gr.` 开头，大小写不敏感；描述文本/邮箱域名中的 amzn.gr 字样不误伤。
- 新增 4 项单测全绿；`SkuFilteringBufferedReaderTest`。

### 2. 存量数据清理（可回退）
- 删除 25 张业务表共 4807 行 + DQ 15 issue / 30 evidence。
- **删除前全部备份**到 `db_amazon._bak_amzngr_*`（28+ 备份表 + `_bak_amzngr_dq_issue` + `_bak_amzngr_dq_evidence`），可回退。
- 历史备份表（`_bak_`/`_archive`）中的 amzn.gr 数据保留用于追溯，不参与展示，不删除。

### 3. 长期记忆（已写入两处文档）
- 新建 `outputs/AEC-长期规则-amzn.gr开头SKU永不拉取.md`
- 追加"规则四"到总规则文档 `outputs/AEC-全站默认规则-站点显示与SKU图片列.md`（平台长期记忆引用的那份），并在落地检查清单加第 6 条。

## 四、发布与验证
- 发布铁律全程遵守：commit `7011cb3c` → push → 本地编译打包 `release-7011cb3c` → 服务器零编译 `--apply`。
- 部署成功版本 `7011cb3c1fd9`，10 服务重启，自动验收 `PASS=10|FAIL=0|SKIP=2`（含前端产物指纹闸门 `frontend_artifact|PASS`）。
- 部署后复验：核心业务表 amzn.gr 残留全部为 0；DQ OPEN 1181→1166（减少的 15 条即 amzn.gr 问题）。
- 首页 API `dq/issues?limit=5000` 响应中 amzn.gr 出现 0 次 → **用户给的 /home 页面已无该数据**。

## 五、长期保证
- 只要走标准报告/同步入口，amzn.gr. SKU 会在入库最上游被过滤，删了不会再来。
- 新增同步代码若绕开报告解析器，须按长期规则四显式过滤该前缀（检查清单已列入）。
- 本地 = 远端 = `7011cb3c1fd9ec2ab4b69f2b5760ffc7e7dd4d3f`，工作区干净。
