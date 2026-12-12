# AEC-FORMULA-ISSUES — 第一轮只读审计问题清单

> 审计基线：`main @ c2ed4dda`　｜　审计日期：2026-12-12　｜　阶段：第一阶段（只读，未改任何代码）
> 纪律：每条问题均附**实际代码文件 + 行号/方法/SQL**证据。标注 `CONFIRMED`（已由代码证实）/ `REVIEW`（口径需负责人确认）/ `DOC-FIX`（文档表述与代码不符）/ `INFO`（说明性，非缺陷）。
> 本清单**不含任何代码修改**，供负责人确认公式基线后再统一整改。

---

## 一、P0 级（利润 / 日期窗口 / 单位 / 重复计数 / 精度）

### P0-01【REVIEW】合计毛利率使用算术平均，与其他率值口径不一致
- **页面**：`aec-ui/src/views/amazon/listing/analysisWide/index.vue`
- **代码证据**（第 550、559 行）：
  - 毛利率合计：`if (p === 'grossMargin') { sums[idx] = marginCount ? (marginSum / marginCount).toFixed(2) + '%' : '--'; }`
  - 对比同页其他率值：ACoS=`sum.adSpend/sum.adSales`、CTR=`sum.adClicks/sum.adImpressions`、CPC=`sum.adSpend/sum.adClicks`、转化率=`sum.order7/sum.sessions`——均为**先汇总分子分母再相除**。
- **问题**：毛利率是比率型指标，正确合计应 `Σ毛利 / Σ销售收入`，当前用各行毛利率的算术平均，在销售收入分布不均时会产生偏差（小销售额 SKU 与大销售额 SKU 等权）。代码注释自述"缺 principal 分母，不能用 7 日销售额加权"——属于**数据缺失下的降级口径**，但是否可接受需确认。
- **待确认选项**：
  1. 保持算术平均（承认缺分母，标注为估算口径）；
  2. 后端在结算汇总层补出 `Σ毛利`、`Σ销售收入`，前端改用 `Σ毛利/Σ销售收入`；
  3. 合计行毛利率显示 `--`（拒绝在无分母时给出合计率）。
- **影响面**：产品分析页合计行、任何导出合计。

### P0-02【REVIEW / DOC-FIX】"15% 佣金兜底污染 ACTUAL 利润"——代码中未发现该逻辑
- **文档原表述**（公式整理第 9 节）："毛利计算引擎中佣金缺失场景有默认 15% 兜底口径（见 ProfitServiceImpl）"。
- **代码核查**：全 `aec-amazon` 后端 `0.15` 仅两处：
  - `profit/service/impl/ProfitServiceImpl.java:245` → `marginList.add(new BigDecimal("0.15"))`：这是**定价测算的目标利润率档位列表**，不是佣金兜底；
  - `p4agent/engine/PriorityConflictResolver.java:199` → `acos7 < 0.15`：这是 **P4 低库存+低 ACOS 的阈值判断**。
  - 定价佣金实际来源 `referralFeeService.getReferralFeeByTypeCountry(...)`，缺失时 `ProfitServiceImpl.java:151` 注释明确"佣金费率缺失：整条利润结果标记为缺数据，不兜底、不补零"。
- **结论**：文档表述与代码不符，`0.15` 被误读为佣金兜底。实际佣金缺失是 `NEEDS_DATA`，不污染 ACTUAL。→ **DOC-FIX：修正文档表述**；同时请负责人确认定价测算里 `marginList` 的 15% 目标利润率是否为期望值（与佣金无关，属另一口径）。

### P0-03【INFO / REVIEW】统一利润引擎的适用范围有限，非"全系统唯一"
- **代码证据**：`UniformProfitEngine.calculate()` 调用点仅在 `profit/service/impl/ProfitV2ServiceImpl.java:105`（利润中心 v2）。
  - 旧利润服务 `ProfitServiceImpl.java`（1713 行）及各站点 `US/UK/AU/JP/CA/MX/SA/AE/IE/EU/INProfitServiceImpl.java` 仍有独立利润/定价公式；
  - 结算报表 `aec-finance/.../AmzPaymentTemplateStrategy.java`（1449 行）、`ProfitLossTemplateStrategy.java`（802 行）有自己的费用项汇总逻辑。
- **问题**：公式整理文档称"所有页面/报表/导出/决策必须调用本引擎，禁止各自实现"——这是 `UniformProfitEngine` 类注释里的**设计目标**，但**并非当前代码事实**。多套利润链路并存。
- **待确认**：这属于规划中收敛目标，还是已要求全量收敛？若要求收敛，则旧 ProfitServiceImpl 与各站点实现是 P0 整改对象（影响面极大，需专项）。

### P0-04【REVIEW】销量字段来源与"7/15/30 日"命名需确认口径
- **代码证据**：
  - 页面声明 `analysisWide/index.vue:330`："7日销量：近7天（today-9 ~ today-2）……取自 t_product_in_order"；
  - 实际字段来自 `t_product_in_order.sales_today/sales_seven/sales_fifteen/sales_month`（Mapper：`product/ProductInOrderMapper.xml`、`inventory/ReplenishCalcMapper.xml:8`、`strategy/StrategyMapper.xml:123`）；
  - 补货 Mapper 里 `ReplenishMapper.xml:30`：`avgSales = sales_seven / 7.0`；可售天数 `(available)/(sales_seven/7.0)`。
- **问题**：页面注释写"today-9 ~ today-2"（暗示排除今明两天），但快照表字段 `sales_seven` 的实际生成 SQL（定时任务）未在本次只读审计中逐一定位到窗口边界。**字段名"7日销量"到底是自然 7 天还是固定偏移窗口，需查生成该快照的定时任务确认。**
- **待确认**：请提供 `t_product_in_order` 快照的写入任务/SQL，以确认日期边界、是否排除 today/yesterday、时区（站点本地 vs UTC）、订单日/发货日/结算日口径。

### P0-05【REVIEW】`DemandForecastEngine.normalizeBase` 权重与文档不致（口径数值）
- **代码证据**（`strategy/engine/DemandForecastEngine.java:134-146`）：
  - `d7×0.3 + d15×0.3 + dailyFrom30×0.4`，再 `×30` 还原为 30 天基准量；
  - 其中 `d7=s7/7`、`d15=s15/15`、`dailyFrom30` 需确认是否已是 `s30/30`。
- **对照**：公式整理文档第 3 节写"引擎兜底加权 7日量×0.3 + 15日销量×0.3 + 30日日均×0.4"——与代码**数值一致**（0.3/0.3/0.4），但文档第 5.2 节又写 `加权基准=7日销量×0.3+15日销量×0.3+30日/30×0.4`，表述含混易被读成"周期总量×权重"（会把 7 天总量与日均混算）。
- **审计判定**：代码本身把 `s7/s15` 先转日均再加权，**未发现周期总量与日均混算的缺陷**（任务书重点怀疑项，此处以代码证伪）；但文档表述需修正为"各周期**日均**×权重"。

---

## 二、P1 级（补货完整度 / 库存 / 广告 / 决策安全 / 季节性）

### P1-01【PASS】在途到货按预计到货日进入模拟（未提前抵扣）
- **代码证据**：`replenish3/engine/InventorySimulationEngine.java:80-85`：`arrivals.get(d)` 仅当 `到货日<=当日` 才 `qty += in`；注释"晚于需求日的在途不提前抵扣"。
- **结论**：任务书重点验证项，代码**正确**，PASS。`buildArrivals()` 第 127-135 行将到货日期转为"距今天数→数量"，`day<1` 跳过（已到货的在 FBA 可售里，避免重复）。

### P1-02【REVIEW】FBA 可售 / 预留 / 在途的口径页内声明，需与取数核对
- **代码证据**（`analysisWide/index.vue:347-348`）：
  - `fbaAvailable = FBA可售(afn_fulfillable_quantity) + 预留转运 + 预留处理中`；
  - `fbaInbound = 入库处理中 + 入库已发货 + 入库正在接收`。
- **问题**：页面把"预留"计入可售，属于保守可发库存口径；与 P3 补货 `fbaAvailable` 入参是否一致未核对（P3 用 `fbaAvailable` 作模拟起点）。需确认两处口径统一，且"不可售/损坏/过期"是否排除。

### P1-03【INFO】季节权重与三场景系数为规则/常量，非数据驱动
- **代码证据**：
  - `SeasonalityWeightEngine.java:27` `W_NEUTRAL=100`；权重 10~100；
  - `ReplenishScenarioEngine.java:35-37` `CONSERVATIVE=0.85`、`GROWTH=1.15`、`MAX=1.30`；
  - `DemandForecastEngine.java:39` `MAX_AMPLIFY=2.0`。
- **结论**：这些是硬编码风控常量，公式整理文档已如实记录。低基数保护（`lowBaseRisk`→系数1、GROWTH退化BASE）代码存在。属设计选择，非缺陷；请确认常量值是否经业务核准。

### P1-04【INFO】P2/P4 影子决策确为"不自动执行"
- **代码证据**：`p4agent/engine/PriorityConflictResolver.java:257` 注释"EXECUTABLE_DRAFT 仅表示可人工确认执行的草稿，永不自动执行"；`strategy/dashboard/index.vue` 按钮为"影子预演(不写库)"/"生成影子决策(写留痕)"，状态 EXECUTABLE_DRAFT/NEEDS_REVIEW/BLOCKED。
- **结论**：符合任务书"影子决策是否真正不执行"的安全要求，PASS（写留痕但不写亚马逊、不下采购单）。

### P1-05【REVIEW】效果学习引擎为统计反馈层，无公式版本/输入留痕声明
- **代码证据**：`p4agent/engine/EffectLearningEngine.java`（121 行）；`strategy/dashboard/index.vue:55`"暂无反馈样本（影子运行积累后生效）"。
- **问题**：任务书 P2/P4 要求"决策结果能追溯输入数据、公式版本和策略版本"。P4 决策有 `dataScope`、`CALC_VERSION` 痕迹，但效果学习部分的样本口径与版本留痕需确认是否已覆盖。

---

## 三、P2 级（非核心统计 / 报表一致性 / 历史公式）

### P2-01【REVIEW】体积重除数 139 与 5000 的适用口径
- **代码证据**：`profit/calculator/index.vue:309-322`：`getLbVolume = 长×宽×高/139`（in）、`getKgVolume = 长×宽×高/5000`（cm）；`getOzVolume = kg×35.274`。
- **说明**：139 是英制抛重除数（lb），5000 是公制（kg/cm³），属行业常用。请确认与当前承运商/渠道计费口径一致。

### P2-02【REVIEW】单位换算常量精度
- **代码证据**（同文件 341-381 行）：`0.3937`、`2.54`、`2.2046`、`0.4536`、`16`、`35.274`。均为标准换算近似值；展示 `toFixed(2)`。属可接受近似，确认无精度敏感场景即可。

### P2-03【INFO】951 个 Mapper XML 含 SQL 计算表达式
- **代码证据**：后端扫描统计，951/全部 Mapper 含 `SUM/AVG/CASE WHEN//` 等计算 token；41 个定时任务。
- **说明**：数量巨大，第一轮未逐条审计其公式（超出首轮范围）。建议在负责人确认核心基线后，按"导出一致性"维度抽查高价值报表 SQL（结算报表、库存估值、利润报表）。

---

## 四、文档修正项（DOC-FIX 汇总，均针对《所有页面计算公式整理-20261212.md》）

| 编号 | 文档位置 | 现状 | 应修正为 |
|---|---|---|---|
| D-01 | 第 9 节 平台佣金说明 | "佣金缺失有默认 15% 兜底口径" | 删除该表述；15% 实为定价目标利润率档位；佣金缺失走 NEEDS_DATA |
| D-02 | 第 5.2 节 加权基准 | "7日销量×0.3+15日销量×0.3+30日/30×0.4" | "各周期**日均** sale/周期天数×权重(0.3/0.3/0.4)" |
| D-03 | 第 1.1 节 | "所有页面必须调用本引擎（禁止各自实现）" | 标注为"设计目标"，并说明当前仅利润中心 v2 调用，旧利润服务仍并存 |
| D-04 | 第 1 节标题 | 标题"统一利润引擎（唯一标准，全系统共用）" | 改为"统一利润引擎（利润中心 v2 口径；全系统收敛目标）" |

---

## 五、待负责人确认的口径清单（阻塞整改）

1. **合计毛利率**口径：算术平均 vs `Σ毛利/Σ收入` vs 合计显示 `--`（P0-01）。
2. **利润公式是否要求全系统收敛**到 UniformProfitEngine（P0-03）——决定旧服务整改范围。
3. **`t_product_in_order` 7/15/30 日快照**的日期窗口、时区、订单日/结算日口径（P0-04）——需提供生成任务/SQL。
4. **季节/场景风控常量**（0.85/1.15/1.30/2.0、权重10~100、中性100）是否经业务核准（P1-03）。
5. **FBA 可售是否含预留**，及与补货口径一致性（P1-02）。
6. **15% 定价目标利润率**是否为期望配置（P0-02，与佣金无关）。

> 以上口径未确认前，不进入整改阶段。第一轮审计结束，未修改任何代码。
