<template>
	<div class="main-sty">
		<div class="stat-bar">
			<span class="title">补货建议</span>
		</div>

		<el-tabs v-model="activeTab" type="card" class="merge-tabs">
			<!-- ============ Tab 1：原补货建议主列表（P0：统计卡/筛选/补货规则/补货计划/详情/导出） ============ -->
			<el-tab-pane name="legacy">
				<template #label><i class="el-icon-s-order"></i> 补货建议</template>
				<div class="legacy-wrap"><LegacyReplenish /></div>
			</el-tab-pane>

			<!-- ============ Tab 2：智能补货（三场景 P3） ============ -->
			<el-tab-pane name="replenish">
				<template #label><i class="el-icon-s-goods"></i> 智能补货</template>
				<div class="stat-bar inner">
					<el-button size="small" @click="dryRun">重算预演(不写库)</el-button>
					<el-button size="small" type="primary" @click="writeRun">正式重算写库</el-button>
				</div>

				<div class="insight-bar" v-if="alertCount.length">
					<el-tag v-for="c in alertCount" :key="c.alertType" :type="alertTagType(c.alertType)">
						{{ alertLabel(c.alertType) }} {{ c.cnt }}
					</el-tag>
					<span class="tip">断货优先于冗余；NEEDS_DATA 表示数据不足，不臆造补货量。</span>
				</div>

				<el-form :inline="true" class="filter-bar" size="small">
					<el-form-item label="场景">
						<el-select v-model="form.scenario" clearable placeholder="全部场景" style="width:150px">
							<el-option label="保守 CONSERVATIVE" value="CONSERVATIVE" />
							<el-option label="基准 BASE" value="BASE" />
							<el-option label="增长 GROWTH" value="GROWTH" />
						</el-select>
					</el-form-item>
					<el-form-item label="预警">
						<el-select v-model="form.alertType" clearable placeholder="全部" style="width:130px">
							<el-option label="断货 STOCKOUT" value="STOCKOUT" />
							<el-option label="冗余 OVERSTOCK" value="OVERSTOCK" />
							<el-option label="正常 NONE" value="NONE" />
							<el-option label="数据不足 NEEDS_DATA" value="NEEDS_DATA" />
						</el-select>
					</el-form-item>
					<el-form-item label="SKU"><el-input v-model="form.sku" clearable placeholder="SKU" style="width:150px" /></el-form-item>
					<el-form-item label="模拟天数">
						<el-select v-model="form.simulationDays" style="width:110px">
							<el-option v-for="d in [90,120,180]" :key="d" :label="d + '天'" :value="d" />
						</el-select>
					</el-form-item>
					<el-form-item><el-button @click="loadRows">查询</el-button></el-form-item>
				</el-form>

				<el-table :data="rows" border stripe size="small" v-loading="loading" height="calc(100vh - 430px)" @row-click="onRowClick">
					<el-table-column label="ASIN" width="180" fixed="left" prop="asin" sortable>
						<template #default="{ row }"><SkuImageCell :row="row" :sku="row.asin || row.sku" /></template>
					</el-table-column>
					<el-table-column label="站点" width="120" prop="marketplaceid" sortable>
						<template #default="{ row }">{{ formatSiteLabel(row) }}</template>
					</el-table-column>
					<el-table-column label="场景" width="110">
						<template #default="{ row }"><el-tag size="small" :type="scenarioTag(row.scenario)">{{ scenarioName(row.scenario) }}</el-tag></template>
					</el-table-column>
					<el-table-column width="110" align="right">
						<template #header><tip-head label="30天总需求" :tip="tips.forecast30" /></template>
						<template #default="{ row }">{{ num(row.forecast30) }}</template>
					</el-table-column>
					<el-table-column width="90" align="right">
						<template #header><tip-head label="自然" :tip="tips.natural30" /></template>
						<template #default="{ row }">{{ num(row.naturalForecast30) }}</template>
					</el-table-column>
					<el-table-column width="90" align="right">
						<template #header><tip-head label="广告增量" :tip="tips.adIncremental30" /></template>
						<template #default="{ row }">{{ num(row.adIncremental30) }}</template>
					</el-table-column>
					<el-table-column width="110">
						<template #header><tip-head label="置信度" :tip="tips.confidence" /></template>
						<template #default="{ row }">
							<span class="conf-cell" @click.stop="openConfidenceDiagnosis(row)">
								<el-tag size="small" :type="confType(row.confidence)">{{ row.confidence }}</el-tag>
								<i class="el-icon-question conf-q" />
							</span>
						</template>
					</el-table-column>
					<el-table-column width="110">
						<template #header><tip-head label="首次断货" :tip="tips.firstStockoutDay" /></template>
						<template #default="{ row }">{{ row.firstStockoutDay == null ? '模拟期内不断' : ('第' + row.firstStockoutDay + '天') }}</template>
					</el-table-column>
					<el-table-column width="90" align="right">
						<template #header><tip-head label="缺口量" :tip="tips.gapQty" /></template>
						<template #default="{ row }">{{ num(row.gapQty) }}</template>
					</el-table-column>
					<el-table-column width="100" align="right">
						<template #header><tip-head label="建议补货" :tip="tips.suggestQty" /></template>
						<template #default="{ row }">{{ row.suggestQty == null ? '--' : row.suggestQty }}</template>
					</el-table-column>
					<el-table-column width="120">
						<template #header><tip-head label="最晚发货日" :tip="tips.latestShipDate" /></template>
						<template #default="{ row }">{{ row.latestShipDate || '--' }}</template>
					</el-table-column>
					<el-table-column width="120">
						<template #header><tip-head label="旺季阶段" :tip="tips.seasonPhase" /></template>
						<template #default="{ row }">{{ phaseName(row.seasonPhase) }}</template>
					</el-table-column>
					<el-table-column width="120">
						<template #header><tip-head label="预警" :tip="tips.alertType" /></template>
						<template #default="{ row }"><el-tag size="small" :type="alertTagType(row.alertType)">{{ alertLabel(row.alertType) }}</el-tag></template>
					</el-table-column>
					<el-table-column prop="reason" label="说明" min-width="200" show-overflow-tooltip />
				</el-table>

				<el-drawer :title="'逐日模拟推演 - ' + curAsin" v-model="drawerVisible" size="55%" v-if="curAsin">
					<div class="drawer-tip">按天扣减预测销量、按到货日加入在途；库存转负即为断货日。此推演不写库。</div>
					<div ref="chart" style="width:100%;height:360px"></div>
					<div class="sim-stat" v-if="simResult">
						<el-tag>基准30天需求 {{ num(simResult.baseForecast30) }}</el-tag>
						<el-tag type="danger" v-if="simResult.firstStockoutDay != null">首次断货 第{{ simResult.firstStockoutDay }}天</el-tag>
						<el-tag v-else type="success">模拟期内不断货</el-tag>
						<el-tag type="warning">缺口 {{ num(simResult.gapQty) }}</el-tag>
					</div>
				</el-drawer>
			</el-tab-pane>

			<!-- ============ Tab 3：需求预测 P1（原季节预测中心，整体移植） ============ -->
			<el-tab-pane name="forecast">
				<template #label><i class="el-icon-trend-charts"></i> 需求预测</template>
				<div class="stat-bar inner">
					<span class="tip">权重取值 10~100（100=中性不放大）；缺失月份留空=NEEDS_DATA，不伪造预销量。权重变更留版本，不自动触发预算/采购。</span>
					<el-button size="small" @click="dryRunForecast">预测预演(不写库)</el-button>
					<el-button size="small" type="primary" @click="writeForecast">正式重算写库</el-button>
				</div>

				<el-form :inline="true" class="filter-bar" size="small">
					<el-form-item label="模式">
						<el-select v-model="fcForm.mode" style="width:200px">
							<el-option label="基准月对比 BASE_MONTH" value="BASE_MONTH" />
							<el-option label="全年标准化 YEAR_NORMALIZED" value="YEAR_NORMALIZED" />
						</el-select>
					</el-form-item>
					<el-form-item label="目标月">
						<el-select v-model="fcForm.targetMonth" style="width:110px">
							<el-option v-for="m in 12" :key="m" :label="m + '月'" :value="m" />
						</el-select>
					</el-form-item>
					<el-form-item label="置信度">
						<el-select v-model="fcForm.confidence" clearable placeholder="全部" style="width:130px">
							<el-option label="HIGH" value="HIGH" />
							<el-option label="MEDIUM" value="MEDIUM" />
							<el-option label="LOW" value="LOW" />
						</el-select>
					</el-form-item>
					<el-form-item label="国家">
						<Market ref="marketRef" @change="onMarketChange" />
					</el-form-item>
					<el-form-item label="SKU"><el-input v-model="fcForm.sku" clearable placeholder="SKU" style="width:150px" /></el-form-item>
					<el-form-item><el-button @click="loadForecasts">查询预测</el-button></el-form-item>
				</el-form>

				<div class="insight-bar" v-if="recalcStat">
					<el-tag>扫描 {{ recalcStat.scanned }}</el-tag>
					<el-tag type="warning">低基数风险 {{ recalcStat.lowBaseRisk }}</el-tag>
					<el-tag type="danger">数据不足 {{ recalcStat.needsData }}</el-tag>
					<el-tag type="info">{{ recalcStat.mode }} / 目标月{{ recalcStat.targetMonth }}</el-tag>
					<span class="tip">低基数商品禁止按权重放大，须人工确认——杜绝误备货。</span>
				</div>

				<el-table :data="fcRows" border stripe size="small" v-loading="fcLoading" height="calc(100vh - 470px)">
					<el-table-column label="ASIN" width="180" fixed prop="asin" sortable>
						<template #default="{ row }"><SkuImageCell :row="row" :sku="row.asin || row.sku" /></template>
					</el-table-column>
					<el-table-column label="站点" width="120" prop="marketplaceid" sortable>
						<template #default="{ row }">{{ formatSiteLabel(row) }}</template>
					</el-table-column>
					<el-table-column label="近7天" width="90" align="right" prop="salesSeven" sortable>
						<template #default="{ row }">{{ row.salesSeven ?? '--' }}</template>
					</el-table-column>
					<el-table-column label="近15天" width="90" align="right" prop="salesFifteen" sortable>
						<template #default="{ row }">{{ row.salesFifteen ?? '--' }}</template>
					</el-table-column>
					<el-table-column label="近30天" width="90" align="right" prop="salesMonth" sortable>
						<template #default="{ row }">{{ row.salesMonth ?? '--' }}</template>
					</el-table-column>
					<el-table-column width="110" align="right" prop="forecast30" sortable>
						<template #header><tip-head label="30天预测" :tip="tips.forecast30" /></template>
						<template #default="{ row }">{{ num(row.forecast30) }}</template>
					</el-table-column>
					<el-table-column width="110" align="right" prop="forecast90" sortable>
						<template #header><tip-head label="90天预测" :tip="tips.forecast90" /></template>
						<template #default="{ row }">{{ num(row.forecast90) }}</template>
					</el-table-column>
					<el-table-column width="110" align="right" prop="naturalForecast" sortable>
						<template #header><tip-head label="自然需求" :tip="tips.natural30" /></template>
						<template #default="{ row }">{{ num(row.naturalForecast) }}</template>
					</el-table-column>
					<el-table-column width="110" align="right" prop="adIncremental" sortable>
						<template #header><tip-head label="广告增量" :tip="tips.adIncremental30" /></template>
						<template #default="{ row }">{{ num(row.adIncremental) }}</template>
					</el-table-column>
					<el-table-column width="130" prop="confidence" sortable>
						<template #header><tip-head label="置信度" :tip="tips.confidence" /></template>
						<template #default="{ row }">
							<span class="conf-cell" @click.stop="openConfidenceDiagnosis(row)">
								<el-tag :type="confType(row.confidence)" size="small">{{ row.confidence }}</el-tag>
								<i class="el-icon-question conf-q" />
							</span>
						</template>
					</el-table-column>
					<el-table-column width="80" prop="trend" sortable>
						<template #header><tip-head label="趋势" :tip="tips.trend" /></template>
						<template #default="{ row }">{{ trendIcon(row.trend) }}</template>
					</el-table-column>
					<el-table-column width="100" prop="lowBaseRisk" sortable>
						<template #header><tip-head label="低基数风险" :tip="tips.lowBaseRisk" /></template>
						<template #default="{ row }">
							<el-tag v-if="row.lowBaseRisk" type="danger" size="small">禁止放大</el-tag>
							<span v-else>--</span>
						</template>
					</el-table-column>
					<el-table-column prop="formulaVersion" label="公式版本" width="150" sortable />
					<el-table-column label="说明" min-width="180">
						<template #default="{ row }">
							<el-tooltip :content="row.reason || '数据充分'" placement="top"><span class="reason-cell">{{ row.reason || '--' }}</span></el-tooltip>
						</template>
					</el-table-column>
				</el-table>
			</el-tab-pane>
		</el-tabs>

		<!-- 置信度诊断弹窗：点击补货建议置信度查看具体缺失数据，快速定位补录来源 -->
		<el-dialog :title="'置信度诊断 - ' + diagAsin + (diagMarket ? '（' + formatSiteLabel({ marketplaceid: diagMarket }) + '）' : '')" v-model="diagVisible" width="720px" append-to-body>
			<div v-loading="diagLoading" class="diag-wrap">
				<template v-if="diagForecast">
					<div class="diag-summary">
						<el-tag :type="confType(diagForecast.confidence)" size="small">置信度 {{ diagForecast.confidence || '--' }}</el-tag>
						<el-tag v-if="diagForecast.lowBaseRisk" type="danger" size="small">低基数风险·禁止放大</el-tag>
						<el-tag :type="diagForecast.dataEnough ? 'success' : 'warning'" size="small">数据完整：{{ diagForecast.dataEnough === true ? '是' : diagForecast.dataEnough === false ? '否' : '未知' }}</el-tag>
						<span class="tip">规则版本：{{ diagForecast.formulaVersion || '--' }}</span>
					</div>
					<el-alert v-if="diagForecast.reason" :title="'判定依据：' + diagForecast.reason" type="info" :closable="false" show-icon class="diag-reason" />
					<el-alert type="info" :closable="false" show-icon class="diag-reason"
						title="历史同窗口口径：取「到货年度上一年的同窗口（到货月及后 2 个月）」月销量；例如 2026-12 补 2027 年 1~3 月的货，参考 2026 年 1/2/3 月销量。数据来自销量月表 t_orders_summary_month，按 SKU+站点聚合。" />
					<div class="diag-section-title">数据窗口核对（缺失项标红，不补零、不臆造）</div>
					<el-table :data="diagDataItems" border size="mini" class="diag-table">
						<el-table-column prop="label" label="数据项" width="150" />
						<el-table-column label="当前值" width="110" align="center">
							<template #default="{ row }"><span :class="row.missing ? 'diag-missing' : ''">{{ row.value }}</span></template>
						</el-table-column>
						<el-table-column prop="role" label="在预测中的作用" min-width="200" show-overflow-tooltip />
						<el-table-column prop="source" label="数据来源 / 补录方向" min-width="240" show-overflow-tooltip />
					</el-table>
					<div class="diag-section-title">诊断结论</div>
					<ul class="diag-conclusion">
						<li v-for="(c, i) in diagConclusions" :key="i">{{ c }}</li>
					</ul>
				</template>
				<el-empty v-else-if="!diagLoading" description="未找到该 ASIN/站点的需求预测记录，请先到「需求预测」页执行重算写库" />
			</div>
			<template #footer><el-button @click="diagVisible = false">关闭</el-button></template>
		</el-dialog>
	</div>
</template>

<script>
import { h, resolveComponent } from 'vue';
import api from '@/api/amazon/sales/replenish3Api';
import fcApi from '@/api/amazon/profit/p1ForecastApi';
import Market from '@/components/header/market.vue';
import LegacyReplenish from '../replenish/index.vue';
import * as echarts from 'echarts';

// 表头字段说明组件：字段名右侧问号，悬停展示该字段的计算公式与业务含义。
// 用渲染函数实现，避免在每个 el-table-column 里重复写 tooltip 模板。
const TipHead = {
	name: 'TipHead',
	props: { label: { type: String, default: '' }, tip: { type: String, default: '' } },
	setup(props) {
		return () => h('span', { class: 'th-tip-wrap' }, [
			h('span', { class: 'th-tip-label' }, props.label),
			h(resolveComponent('el-tooltip'), {
				content: props.tip,
				placement: 'top',
				effect: 'light',
				'popper-class': 'field-tip-popper',
				'show-after': 80
			}, {
				default: () => h('span', {
					class: 'th-tip-icon',
					onClick: (e) => { if (e && e.stopPropagation) e.stopPropagation(); }
				}, '?')
			})
		]);
	}
};

export default {
	name: 'Replenish3Center',
	components: { Market, TipHead, LegacyReplenish },
	data() {
		return {
			// 表头问号说明：字段来源 + 计算公式 + 业务含义（与后端引擎口径一致）
			tips: {
				forecast30: '【30天总需求】公式=场景微调后自然需求 + 场景调整后广告增量。基准场景=自然+广告增量；自然按场景系数微调（保守×0.85、基准×1、增长×1.15，上限×1.30）；低基数/低置信度时系数恒为1不放大。含义：未来30天预计总销量，作为补货与逐日模拟的需求基准。来源：场景引擎 v1.1.0。',
				natural30: '【自然需求】公式=基准需求(近7日日均×0.3 + 近15日日均×0.3 + 近30日日均×0.4，多窗口加权降噪、归一到月)。自然需求保持"去季节基准"，淡旺季系数统一在补货建议层按"到货窗口"加权乘入（季节只作用一次，避免多重叠加）。不含广告归因。来源：需求预测引擎 v1.2.0。',
				adIncremental30: '【广告增量】公式=相对当前广告策略带来的新增销量预测，不是历史广告归因销售额，不与历史总销量重复相加；可为空按0处理，负数按0。场景调整：保守=0、基准=原值、增长=原值×1.15（低基数/低置信度不提升）。含义：广告投放额外拉动的销量，与自然需求相加得总需求。来源：需求预测引擎 v1.2.0 + 场景引擎 v1.1.0。',
				confidence: '【置信度】三级判定：HIGH=近7/15日窗口齐备 且 去年同窗口（到货年度上一年的到货月及后2月，如 2026-12 补 2027 年 1~3 月货→取 2026-01/02/03）3个月销量齐全；MEDIUM=窗口有波动或缺去年同窗口销量；LOW=低基数（月销<30/新品/断货）或无目标月权重。含义：数据可信度，LOW 或低基数时禁止按权重放大、增长场景退化为基准，须人工确认。点击单元格内问号可查看诊断与补录方向。来源：需求预测引擎 v1.2.0。',
				firstStockoutDay: '【首次断货】公式=逐日库存模拟中预计库存首次转负的天数。日均销量=30天总需求÷30，每天扣减销量、按到货日加入在途（晚于需求日的在途不提前抵扣）。含义：预计第几天开始断货；显示"模拟期内不断"表示整个模拟周期(90~180天)库存始终≥0。来源：模拟引擎 v1.0.0。',
				gapQty: '【缺口量】公式=max(0, 目标覆盖量 − 模拟期内最低预计库存)。目标覆盖量=日均销量 × 30 × 目标覆盖月数（默认3个月）。含义：为达到目标覆盖所缺的件数，衡量断货缺口大小。来源：模拟引擎 v1.0.0。',
				suggestQty: '【建议补货】分步公式：① 场景30天总需求 = 自然需求×场景系数 + 广告增量×场景系数（保守×0.85/基准×1/增长×1.15，上限1.30；低基数或低置信度时系数=1不放大）；② 最终日均 = 场景30天总需求÷30 × 历史系数histCoef × 到货窗口季节系数S_eff（histCoef=clamp(1+(历史指数−系统指数)×α,0.70,1.30)；S_eff=1+(S−1)×强度，S=到货日→到货日+覆盖天数逐日f_m均值，f_m=clamp(w_m÷w̄,0.5,2.0)，低基数/低置信度λ折半；无权重/开关关/强度0→S_eff=1）；③ 目标库存=⌈最终日均×(补货周期+目标覆盖天数+安全库存天数)⌉；④ 库存位置=FBA可售(扣预留)+有效在途（仅到货日≤今天+补货周期+覆盖+安全天的在途）；⑤ 建议补货=max(0,目标库存−库存位置)；⑥ 清库存标签C_CLEAR/F_CLEARANCE强制=0。含义：建议补货件数；只生成草稿不自动下采购单。来源：补货建议引擎 v1.1.0。',
				latestShipDate: '【最晚发货日】公式=预计断货日 − 总补货周期。总周期=生产+国内+头程+清关+FBA入仓（分段相加，各段不重复扣减）。含义：为不断货，最晚必须发货的日期。来源：补货建议引擎 v1.0.0。',
				seasonPhase: '【旺季阶段】按到货月及前后月的季节权重(10~100)判定：下月转旺=旺季前(提前备货)、当月旺=旺季中、上月旺本月回落=旺季后、否则常态；无权重=NEEDS_DATA。季节数量系数另按"到货窗口"逐日加权乘入日均(见建议补货说明)。来源：补货建议引擎 v1.1.0。',
				alertType: '【预警】双向预警，断货优先于冗余：STOCKOUT=模拟期内库存转负；OVERSTOCK=期末库存远超目标覆盖(>3.5倍)；NEEDS_DATA=数据不足，不臆造补货量；NONE=健康。来源：模拟引擎 v1.0.0。',
				forecast90: '【90天预测】按冻结口径 D6/3.6（2026-12-12），90天预测沿用30天值，不再×3线性放大；真正的90~180天跨度由补货页逐日模拟(simulationDays)独立驱动。含义：需求预测口径诚实对齐，避免短窗口外推误导补货。来源：需求预测引擎 v1.2.0。',
				trend: '【趋势】近7日日均销量 与 近30日日均销量比较：上升UP / 下降DOWN / 平稳FLAT。含义：反映近期需求走向，供补货决策参考。来源：需求预测引擎 v1.2.0。',
				lowBaseRisk: '【低基数风险】触发条件：月销<30 或 新品/无历史 或 因断货导致的低基数。命中则"禁止放大"——季节系数恒为1、增长场景退化为基准，须人工确认真实需求。含义：防止 166×10=1660 式的权重误放大备货。来源：需求预测引擎 v1.2.0。'
			},
			activeTab: 'legacy',
			loading: false,
			// 默认按基准场景 BASE 展示：三场景结果行并存，不指定场景时 top 计数会把同 SKU 三场景重复相加
			form: { scenario: 'BASE', alertType: '', sku: '', simulationDays: 90 },
			rows: [],
			alertCount: [],
			recalcStat: null,
			drawerVisible: false,
			curAsin: '',
			curMarket: '',
			simResult: null,
			chart: null,
			// 需求预测 Tab（原季节预测中心）
			fcLoading: false,
			fcForm: { mode: 'BASE_MONTH', targetMonth: new Date().getMonth() + 1, confidence: '', sku: '', marketplaceid: '' },
			fcRows: [],
			fcLoaded: false,
			// 置信度诊断弹窗
			diagVisible: false,
			diagLoading: false,
			diagAsin: '',
			diagMarket: '',
			diagForecast: null,
			diagDataItems: [],
			diagConclusions: []
		};
	},
	mounted() {
		// 首页问题工作台跳转直达：读取 URL query 预填 SKU/站点并自动定位
		const q = this.$route && this.$route.query ? this.$route.query : {};
		if (q.sku) {
			this.form.sku = q.sku;
			// 数据质量工作台按 SKU/站点直达：默认切到「智能补货」页签定位该 SKU；
			// 需求预测类问题(tab=forecast)则切到「需求预测」并预填其 SKU 筛选。
			if (q.tab === 'forecast') {
				this.activeTab = 'forecast';
				this.fcForm.sku = q.sku;
			} else {
				this.activeTab = 'replenish';
			}
		} else if (['legacy', 'replenish', 'forecast'].includes(q.tab)) {
			this.activeTab = q.tab;
		}
		// query.marketplaceid 可能是站点名称(Amazon.com)也可能是站点ID：仅ID可传给需求预测筛选，
		// 名称为展示口径，直接当 ID 过滤会查无结果。
		if (q.marketplaceid && !/^Amazon\./i.test(String(q.marketplaceid))) this.fcForm.marketplaceid = q.marketplaceid;
		this.loadRows();
		this.loadCount();
		this.loadForecasts();
	},
	beforeDestroy() { if (this.chart) this.chart.dispose(); },
	watch: {
		activeTab(val) {
			// 切到预测 Tab 时刷新一次，保证数据最新
			if (val === 'forecast') this.loadForecasts();
		},
		'form.scenario'() {
			// 顶部预警计数按当前场景统计，切换场景时同步刷新，避免三场景合计重复计数
			this.loadCount();
		}
	},
	methods: {
		// ===== 补货建议 P3 =====
		loadRows() {
			this.loading = true;
			api.queryScenarios({ sku: this.form.sku, scenario: this.form.scenario, alertType: this.form.alertType, limit: 500 })
				.then(res => {
					this.rows = res.data || [];
					if (this.rows.length) this.enrichRowsWithImages(this.rows);
				})
				.finally(() => { this.loading = false; });
		},
		loadCount() { api.countByAlert(this.form.scenario || 'BASE').then(res => { this.alertCount = res.data || []; }); },
		runRecalc(dryRun) {
			this.loading = true;
			api.recalculate({ dryRun, simulationDays: this.form.simulationDays })
				.then(res => {
					this.recalcStat = res.data;
					this.$message.success(dryRun ? '预演完成（未写库）' : '重算写库完成');
					this.loadCount();
					if (!dryRun) this.loadRows();
					if (res.data) this.$notify({
						title: '重算统计',
						message: `扫描 ${res.data.scanned} / 断货 ${res.data.stockout} / 冗余 ${res.data.overstock} / 数据不足 ${res.data.needsData}`,
						type: 'info'
					});
				})
				.finally(() => { this.loading = false; });
		},
		dryRun() { this.runRecalc(true); },
		writeRun() {
			this.$confirm('正式重算将写入三场景补货结果表（只出建议，不写亚马逊、不下采购单），是否继续？', '确认', { type: 'warning' })
				.then(() => this.runRecalc(false)).catch(() => {});
		},
		onRowClick(row) {
			this.curAsin = row.asin || row.sku; this.curMarket = row.marketplaceid; this.simResult = null;
			this.drawerVisible = true;
			api.simulateOne({ sku: row.sku, marketplaceid: row.marketplaceid, simulationDays: this.form.simulationDays })
				.then(res => {
					this.simResult = res.data;
					this.$nextTick(() => this.renderChart(this.simResult));
				});
		},
		renderChart(data) {
			if (!data || !data.simulationJson || !this.$refs.chart) return;
			if (this.chart) this.chart.dispose();
			this.chart = echarts.init(this.$refs.chart);
			let points = [];
			try { points = JSON.parse(data.simulationJson); } catch (e) { points = []; }
			this.chart.setOption({
				tooltip: { trigger: 'axis' },
				xAxis: { type: 'category', name: '天', data: points.map(p => p.day) },
				yAxis: { type: 'value', name: '预计库存' },
				visualMap: { show: false, pieces: [{ lt: 0, color: '#f56c6c' }, { gte: 0, color: '#409eff' }] },
				series: [{ name: '预计库存', type: 'line', data: points.map(p => p.qty), symbol: 'none', smooth: false,
					markLine: { data: [{ yAxis: 0, name: '断货线', lineStyle: { color: '#f56c6c' } }] } }]
			});
		},
		num(v) { return (v === null || v === undefined) ? '--' : Number(v).toFixed(1); },
		confType(c) { return c === 'HIGH' ? 'success' : c === 'MEDIUM' ? 'warning' : 'danger'; },
		scenarioName(s) { return s === 'BASE' ? '基准' : s === 'CONSERVATIVE' ? '保守' : s === 'GROWTH' ? '增长' : s; },
		scenarioTag(s) { return s === 'BASE' ? '' : s === 'CONSERVATIVE' ? 'info' : 'success'; },
		alertLabel(a) { return ({ STOCKOUT: '断货', OVERSTOCK: '冗余', NONE: '正常', NEEDS_DATA: '数据不足' })[a] || a; },
		alertTagType(a) { return a === 'STOCKOUT' ? 'danger' : a === 'OVERSTOCK' ? 'warning' : a === 'NEEDS_DATA' ? 'info' : 'success'; },
		phaseName(p) { return ({ PRE_SEASON: '旺季前准备', IN_SEASON: '旺季中增长', POST_SEASON: '旺季后回落', NORMAL: '常态', NEEDS_DATA: '数据不足' })[p] || p || '--'; },

		// ===== 需求预测 P1（原季节预测中心） =====
		onMarketChange(val) {
			this.fcForm.marketplaceid = typeof val === 'string' ? val : (val && val.marketplaceid) || '';
			this.loadForecasts();
		},
		loadForecasts() {
			this.fcLoading = true;
			fcApi.queryForecasts({ sku: this.fcForm.sku, confidence: this.fcForm.confidence, marketplaceid: this.fcForm.marketplaceid || undefined, limit: 300 })
				.then(res => { this.fcRows = res.data || []; this.fcLoaded = true; })
				.finally(() => { this.fcLoading = false; });
		},
		runForecast(dryRun) {
			this.fcLoading = true;
			fcApi.recalcForecast({ mode: this.fcForm.mode, targetMonth: this.fcForm.targetMonth, dryRun })
				.then(res => {
					this.recalcStat = res.data;
					this.$message.success(dryRun ? '预演完成（未写库）' : '重算写库完成');
					if (!dryRun) this.loadForecasts();
				})
				.finally(() => { this.fcLoading = false; });
		},
		dryRunForecast() { this.runForecast(true); },
		writeForecast() {
			this.$confirm('正式重算将写入需求预测表，是否继续？', '确认', { type: 'warning' })
				.then(() => this.runForecast(false)).catch(() => {});
		},
		confidenceSource(row) {
			const parts = [];
			parts.push('判定依据：' + (row.reason || '数据充分'));
			parts.push('数据完整：' + (row.dataEnough === true ? '是' : row.dataEnough === false ? '否' : '未知'));
			parts.push('月销量基准：' + (row.salesMonth != null ? row.salesMonth : '缺失'));
			if (row.lowBaseRisk) parts.push('低基数风险：禁止按权重放大');
			if (row.baseWeight != null && row.targetWeight != null) {
				parts.push('季节权重：基准' + row.baseWeight + ' → 目标' + row.targetWeight);
			}
			if (row.formulaVersion) parts.push('规则版本：' + row.formulaVersion);
			return parts.join('；');
		},

		// ===== 置信度诊断（点击补货建议置信度，定位缺失数据来源）=====
		openConfidenceDiagnosis(row) {
			this.diagAsin = row.asin || row.sku;
			this.diagMarket = row.marketplaceid;
			this.diagForecast = null;
			this.diagDataItems = [];
			this.diagConclusions = [];
			this.diagVisible = true;
			this.diagLoading = true;
			// 复用现有 P1 需求预测查询接口，按 sku + 站点取该行完整诊断字段
			fcApi.queryForecasts({ sku: row.sku, marketplaceid: row.marketplaceid, limit: 20 })
				.then(res => {
					const list = res.data || [];
					// 同一 sku+site 取目标月权重相关那条；记录可能有多条（不同目标月），取第一条有诊断意义的
					this.diagForecast = list.find(f => f && (f.lowBaseRisk || f.confidence === 'LOW' || f.dataEnough === false)) || list[0] || null;
					if (this.diagForecast) {
						this.diagDataItems = this.buildDiagDataItems(this.diagForecast);
						this.diagConclusions = this.buildDiagConclusions(this.diagForecast);
					}
				})
				.finally(() => { this.diagLoading = false; });
		},
		buildDiagDataItems(f) {
			const has = v => v !== null && v !== undefined;
			const disp = v => has(v) ? String(v) : '缺失';
			// 去年同窗口(目标月+后2月)三月销量：置信度增强项，缺失不报错但降置信度
			const refMonths = String(f.histRefMonths || '').split(',').map(s => s.trim()).filter(Boolean);
			const qty = (() => { try { return f.histMonthQty ? JSON.parse(f.histMonthQty) : {}; } catch (e) { return {}; } })();
			const mName = m => (Number(m) >= 1 && Number(m) <= 12) ? (Number(m) + '月') : (m || '?');
			const histItems = [0, 1, 2].map(i => {
				const m = refMonths[i];
				const v = m ? qty[m] : undefined;
				const ok = has(v) && Number(v) > 0;
				return {
					label: '去年同窗口·' + (i === 0 ? '到货月' : i === 1 ? '到货次月' : '到货第三月') + (m ? '(' + mName(m) + ')' : '') + '销量',
					value: ok ? String(v) : '缺失', missing: !ok,
					role: '历史同窗口销量（到货年度-1）：用于历史叠加系数与置信度校验；缺任一月→置信度最多 MEDIUM（不阻断补货）',
					source: '销量月表 t_orders_summary_month（到货年度的上一年同月，如 2026-12 补 2027 年 1~3 月货→取 2026-01/02/03）；新品无去年数据属正常；如数据已存在仍缺失，先检查月销同步再重算补货与需求预测'
				};
			});
			return [
				...histItems,
				{ label: '近30天销量', value: disp(f.salesMonth), missing: !has(f.salesMonth),
				  role: '需求预测基准（无有效月销量则整行判 NEEDS_DATA）', source: '来自订单/销量报表同步（补货结果 sales_month）' },
				{ label: '近15天销量', value: disp(f.salesFifteen), missing: !has(f.salesFifteen),
				  role: '多窗口中位数降噪，提升短期预测稳定性', source: '来自订单/销量报表同步（补货结果 sales_fifteen）' },
				{ label: '近7天销量', value: disp(f.salesSeven), missing: !has(f.salesSeven),
				  role: '短期趋势判定（上升/下降/平稳）', source: '来自订单/销量报表同步（补货结果 sales_seven）' },
				{ label: '今日销量', value: disp(f.salesToday), missing: !has(f.salesToday),
				  role: '当日销量参考', source: '来自订单/销量报表同步（补货结果 sales_today）' },
				{ label: '目标月季节权重', value: disp(f.targetWeight), missing: !has(f.targetWeight),
				  role: '按旺季权重放大/收缩自然需求；缺失则不放大并降置信度为 LOW', source: '在「商品经营策略中枢 / 季节权重」按站点+类目维护' },
				{ label: '基准月权重', value: disp(f.baseWeight), missing: !has(f.baseWeight),
				  role: '与目标月权重对比计算放大系数', source: '同上，季节权重表对应基准月' },
				{ label: '低基数风险', value: f.lowBaseRisk === true ? '是' : f.lowBaseRisk === false ? '否' : '缺失',
				  missing: f.lowBaseRisk === null || f.lowBaseRisk === undefined,
				  role: '命中则完全禁止按权重放大，须人工确认', source: '月销<30 或 新品(上架≤30天) 或 断货信号，自动判定' },
				{ label: '数据完整标记', value: f.dataEnough === true ? '是' : f.dataEnough === false ? '否' : '缺失',
				  missing: f.dataEnough === null || f.dataEnough === undefined,
				  role: '数据是否足以支撑预测', source: '由断货/数据充足信号（补货结果 data_enough）判定' }
			];
		},
		buildDiagConclusions(f) {
			const out = [];
			// 历史同窗口缺失专项结论（缺任一月即提示，不报错、不阻断）
			const refMonths = String(f.histRefMonths || '').split(',').map(s => s.trim()).filter(Boolean);
			const qty = (() => { try { return f.histMonthQty ? JSON.parse(f.histMonthQty) : {}; } catch (e) { return {}; } })();
			const missHist = refMonths.filter(m => !qty[m] || Number(qty[m]) <= 0);
			if (f.confidence === 'HIGH') {
				out.push('该预测置信度为 HIGH：当前销量窗口、季节权重与去年同窗口(' + (refMonths.join('/') || '--') + '月)销量均齐备，数据充分，无需补录。');
				return out;
			}
			if (missHist.length) {
				out.push('【历史同窗口缺失】去年同窗口 ' + missHist.map(m => m + '月').join('、') + ' 销量缺失或为0（口径为到货年度上一年的同月，例：2026-12 补 2027 年 1~3 月货 → 参考 2026 年 1/2/3 月）→ 置信度由 HIGH 降为 MEDIUM（不报 NEEDS_DATA、不阻断补货）。补录方向：新品无去年数据属正常；若月销表已有该月销量仍缺失，说明历史窗口取数/重算链路未更新，请重算补货与需求预测。');
			} else if (f.confidence === 'MEDIUM' && !refMonths.length) {
				out.push('【无历史同窗口数据】未取得去年同窗口(到货月及后2月)销量 → 置信度最多 MEDIUM。新品/无去年数据属正常；如需提升置信度，请补齐去年同窗口销量后重算。');
			}
			const has = v => v !== null && v !== undefined;
			if (!has(f.salesMonth) || (has(f.salesMonth) && Number(f.salesMonth) <= 0)) {
				out.push('【关键缺失】近30天销量缺失或为0 → 预测无法启动，整行判 NEEDS_DATA。补录方向：核对订单/销量报表同步是否正常，补回该 ASIN 在该站点的销量数据。');
			}
			if (!has(f.salesSeven) || !has(f.salesFifteen)) {
				const miss = [!has(f.salesSeven) ? '近7天' : '', !has(f.salesFifteen) ? '近15天' : ''].filter(Boolean).join('、');
				out.push('【历史不足】' + miss + '销量缺失 → 无法做多窗口降噪与趋势判定，置信度最多 MEDIUM。补录方向：恢复对应窗口的销量同步数据。');
			}
			if (!has(f.targetWeight)) {
				out.push('【权重缺失】目标月季节权重未维护 → 不做旺季放大，置信度降为 LOW。补录方向：在「商品经营策略中枢 / 季节权重」按站点+类目补录该月权重（10~100，100=中性）。');
			}
			if (f.lowBaseRisk === true) {
				const why = (f.reason && /断货/.test(f.reason)) ? '因断货' : (f.reason && /新品|无历史/.test(f.reason)) ? '因新品/无历史' : '月销量低于 30';
				out.push('【低基数风险】' + why + ' → 系统已完全禁止按权重放大，须人工确认真实需求后再决策补货。补录方向：如为断货导致，先补齐断货期销量/库存数据；如为新品，补充历史销售后重算。');
			}
			if (f.dataEnough === false) {
				out.push('【数据不足信号】补货结果 data_enough=0 / 断货状态异常 → 触发低基数保护。补录方向：核对库存与断货状态数据后重算需求预测。');
			}
			if (!out.length) {
				out.push('置信度为 ' + (f.confidence || '--') + '，但未识别到明确缺失项，判定依据：' + (f.reason || '无') + '。可结合上方数据窗口核对具体字段。');
			}
			return out;
		},
		trendIcon(t) { return t === 'UP' ? '↑ 上升' : t === 'DOWN' ? '↓ 下降' : t === 'FLAT' ? '→ 平稳' : '--'; }
	}
};
</script>

<style scoped>
.main-sty { padding: 8px; }
/* 内嵌原补货建议主列表：去掉其外层 .main-sty 二次内边距，避免双层留白 */
.legacy-wrap :deep(.main-sty) { padding: 0; margin: 0; box-shadow: none; min-height: auto !important; }
.stat-bar { display: flex; align-items: center; gap: 12px; margin-bottom: 6px; }
.stat-bar .title { font-size: 15px; font-weight: bold; }
.stat-bar.inner { margin: 4px 0 6px; }
.merge-tabs :deep(.el-tabs__header) { margin-bottom: 4px; }
.insight-bar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-bottom: 6px; padding: 6px 8px; background: #f5f7fa; }
.filter-bar { margin-bottom: 4px; }
.filter-bar :deep(.el-form-item) { margin-bottom: 4px; margin-right: 10px; }
.tip { color: #909399; font-size: 12px; }
.drawer-tip { color: #909399; font-size: 12px; margin-bottom: 8px; }
.sim-stat { display: flex; gap: 10px; margin-top: 12px; }
.reason-cell { display: inline-block; max-width: 180px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.conf-help { display: inline-flex; align-items: center; justify-content: center; width: 15px; height: 15px; margin-left: 4px; border-radius: 50%; background: #e4e7ed; color: #909399; font-size: 11px; cursor: help; vertical-align: middle; }
.conf-help:hover { background: #409eff; color: #fff; }
/* 置信度诊断：可点击 */
.conf-cell { display: inline-flex; align-items: center; gap: 2px; cursor: pointer; }
.conf-cell:hover .el-tag { box-shadow: 0 0 0 2px rgba(64,158,255,.35); }
.conf-q { color: #909399; font-size: 12px; }
.conf-cell:hover .conf-q { color: #409eff; }
/* 表头问号说明 */
.th-tip-wrap { display: inline-flex; align-items: center; gap: 4px; }
.th-tip-label { vertical-align: middle; }
.th-tip-icon {
	display: inline-flex; align-items: center; justify-content: center;
	width: 14px; height: 14px; border-radius: 50%;
	background: #e4e7ed; color: #fff; font-size: 11px; line-height: 14px;
	font-style: normal; cursor: help; vertical-align: middle; flex: 0 0 14px;
}
.th-tip-icon:hover { background: #409eff; }
.diag-wrap { min-height: 120px; }
.diag-summary { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-bottom: 10px; }
.diag-reason { margin-bottom: 12px; }
.diag-section-title { font-weight: 600; font-size: 13px; margin: 12px 0 8px; padding-left: 8px; border-left: 3px solid #409eff; }
.diag-table { font-size: 12px; }
.diag-missing { color: #f56c6c; font-weight: 600; }
.diag-conclusion { margin: 0; padding-left: 20px; font-size: 13px; line-height: 22px; color: #606266; }
.diag-conclusion li { margin-bottom: 4px; }
</style>

<!-- 表头问号 tooltip 弹层挂在 body 下，需全局样式控制宽度与换行 -->
<style>
.field-tip-popper.el-popper { max-width: 440px; }
.field-tip-popper .el-popper__inner {
	white-space: normal;
	line-height: 1.7;
	font-size: 12px;
	padding: 10px 12px;
	color: #303133;
}
</style>
