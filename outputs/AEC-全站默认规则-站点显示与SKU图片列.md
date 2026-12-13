# AEC ERP 全站显示默认规则（以后所有任务必须先读、必须遵守）

> 生效日期：2026-12-13。本文件是站点显示与 SKU 图片列的**默认规则**，来源 `system-docs/aec库长期记忆-完整版-v3.0整合版`（DOCS 分支）「八、全站显示默认规则」章节。
> 任何新增/修改页面，只要出现「站点」或「SKU」列，必须按本规则实现，不得各自拼接或新增私有口径。

---

## 规则一：站点显示统一为「国家-店铺名」

- **格式**：`国家码-店铺名`，大写，如 `US-AECOB`、`CA-AECOB`、`MX-AECOB`。
  - 示例：`US-AECOB`、`CA-AECOB`；不是裸 `ATVPDKIKX0DER`，不是 `Amazon.com`，不是 `AECOB-US`。
- **唯一实现**：前端公共函数 `formatSiteLabel(row)`（`aec-ui/src/utils/index.js`），已挂全局 `app.config.globalProperties.formatSiteLabel`。
  - 国家段优先级：`marketplacename / market / marketname` → `getCountryCode(marketplaceid)` → 站点文本 `Amazon.com/.ca/.com.mx` 映射。
  - 店铺段优先级：`groupname / shopName / groupName / gname`；缺失按系统默认店铺 `AECOB`（**不臆造**其它店铺名）。
  - 解析不出国家时回退原始 marketplaceid，不补造。
- **要求**：所有「站点 / Marketplace / 店铺站点」展示列必须调用 `formatSiteLabel(row)`；禁止页面内再写 `{{ row.marketplaceid }}` 或自行拼 `groupname-marketname` 作为站点标识。
- **例外（保持原业务语义，不改）**：报表中确属业务维度的「店铺」「国家」两列、「收货站点」「付款站点」、FBA 费率按国家维度配置、按 marketplaceid 分组时只有国家码无店铺维度的场景——这些不是统一站点标识，保留原展示，避免改变业务口径（G-DATA / G-NO-FAKE）。

## 规则二：SKU 列左侧默认带产品图片

- **格式**：凡有 `SKU` 列，SKU 文字左侧默认展示产品缩略图；无图显示统一占位图 `empty/noimage40.png`；图片加载失败自动降级占位。
- **唯一实现**：全局组件 `<SkuImageCell :row="row" />`（`aec-ui/src/components/SkuImageCell/index.vue`，main.js 已全局注册）。
  - 图片字段解析用 `formatSkuImage(row)`，兼容 `image / pimage / mainimage / simage / img / location`。
  - **不补造 URL**：无图不编造地址，只显示占位图。
- **要求**：新增 SKU 列一律用 `<SkuImageCell :row="row" />`；存量 SKU 列在新页面/本任务触及页面逐步替换。
- **补图数据链路**：需要真实图片时调用 `enrichRowsWithImages(rows, { skuKey, marketKey })`（`aec-ui/src/utils/strategyDisplay.js`，已挂全局），后端走只读端点 `GET /amazon/api/v1/strategy/product-images?skus=...`（`StrategyMapper.selectProductImages` + `FileUpload.getPictureImage`）。补图只写展示字段 `image`，不改业务字段、不落库，失败不影响主数据。

## 规则三：菜单归属（本次新增入口参考）

- `经营决策驾驶舱`、`AI 决策任务中心` 归属一级「销售」(`parent_id=121`)；`商品策略中心`、`季节预测中心` 归属一级「产品」(`parent_id=16`)。
- 菜单为运行时从 `db_admin.t_sys_menu` 动态读取；改归属后必须清理 Redis 路由缓存 `system::<userId>`（保留其它 system 缓存）。

## 规则四：amzn.gr. 开头的 SKU 永不拉取、永不入库（2026-12-14 永久规则）

- **硬性要求**：任何来源、任何模块，SKU（含 sku/msku/SellerSKU/fnsku 等）以 `amzn.gr.` 开头（大小写不敏感）一律不入库、不落库、不展示。这是 amazon.gr（希腊站）残留的虚拟物流 SKU，早已不在 listing/pricing 中，会随官方报告反复拉回污染数据。
- **已落实防线**：① 报告拉取公共入口 `ReportServiceImpl.download()` 用 `SkuFilteringBufferedReader` 包裹 reader（覆盖 39+ 报告解析器）；② 商品同步 `ProductBatchSyncServiceImpl.syncOne()` 拿到 sku 后显式过滤。
- **判断口径**：字段值以 `amzn.gr.` 开头即命中；文本中偶然出现（描述、邮箱域名）不误伤。
- **新增同步代码**：不走报告解析器的拉取路径，写入前必须显式过滤该前缀。详见 `outputs/AEC-长期规则-amzn.gr开头SKU永不拉取.md`。

---

## 落地检查清单（每个任务收尾自检）
1. 页面出现「站点」列 → 是否调用 `formatSiteLabel`？
2. 页面出现「SKU」列 → 左侧是否为 `<SkuImageCell>`？
3. 图片是否来自真实主档（补图端点）而非臆造 URL？
4. 缺失数据是否留空/占位，而非补零/补造（G-DATA / G-NO-FAKE）？
5. 若改菜单 → 是否同步清路由缓存并复核生产 DB？
6. 若涉及数据拉取/同步 → 是否过滤了 `amzn.gr.` 开头的 SKU（规则四）？
