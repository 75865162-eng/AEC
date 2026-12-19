<template>
	<div class="main-sty">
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
					<el-table-column label="ASIN" width="160" fixed="left" prop="asin" sortable>
						<template #default="{ row }"><SkuImageCell :row="row" :sku="row.asin || row.sku" /></template>
					</el-table-column>
					<el-table-column label="站点" width="108" prop="marketplaceid" sortable>
						<template #default="{ row }">{{ formatSiteLabel(row) }}</template>
					</el-table-column>
					<el-table-column label="场景" width="70">
						<template #default="{ row }"><el-tag size="small" :type="scenarioTag(row.scenario)">{{ scenarioName(row.scenario) }}</el-tag></template>
					</el-table-column>
					<el-table-column width="92" align="right">
						<template #header><tip-head label="30天总需求" :tip="tips.forecast30" /></template>
						<template #default="{ row }">{{ num(row.forecast30) }}</template>
					</el-table-column>
					<el-table-column width="80" align="right">
						<template #header><tip-head label="自然" :tip="tips.natural30" /></template>
						<template #default="{ row }">{{ num(row.naturalForecast30) }}</template>
					</el-table-column>
					<el-table-column width="80" align="right">
						<template #header><tip-head label="广告增量" :tip="tips.adIncremental30" /></template>
						<template #default="{ row }">{{ num(row.adIncremental30) }}</template>
					</el-table-column>
					<el-table-column width="82">
						<template #header><tip-head label="置信度" :tip="tips.confidence" /></template>
						<template #default="{ row }">
							<span class="conf-cell" @click.stop="openConfidenceDiagnosis(row)">
								<el-tag size="small" :type="confType(row.confidence)">{{ confLabel(row.confidence) }}</el-tag>
								<i class="el-icon-question conf-q" />
							</span>
						</template>
					</el-table-column>
					<el-table-column width="82">
						<template #header><tip-head label="首次断货" :tip="tips.firstStockoutDay" /></template>
						<template #default="{ row }">{{ row.firstStockoutDay == null ? '模拟期内不断' : ('第' + row.firstStockoutDay + '天') }}</template>
					</el-table-column>
					<el-table-column width="78" align="right">
						<template #header><tip-head label="缺口量" :tip="tips.gapQty" /></template>
						<template #default="{ row }">{{ num(row.gapQty) }}</template>
					</el-table-column>
					<el-table-column width="82" align="right">
						<template #header><tip-head label="建议补货" :tip="tips.suggestQty" /></template>
						<template #default="{ row }">{{ row.suggestQty == null ? '--' : row.suggestQty }}</template>
					</el-table-column>
					<el-table-column width="102">
						<template #header><tip-head label="最晚发货日" :tip="tips.latestShipDate" /></template>
						<template #default="{ row }">{{ fmtDay(row.latestShipDate) }}</template>
					</el-table-column>
					<el-table-column width="98">
						<template #header><tip-head label="旺季阶段" :tip="tips.seasonPhase" /></template>
						<template #default="{ row }">{{ phaseName(row.seasonPhase) }}</template>
					</el-table-column>
					<el-table-column width="76">
						<template #header><tip-head label="预警" :tip="tips.alertType" /></template>
						<template #default="{ row }"><el-tag size="small" :type="alertTagType(row.alertType)">{{ alertLabel(row.alertType) }}</el-tag></template>
					</el-table-column>
					<el-table-column prop="reason" label="说明" min-width="120" show-overflow-tooltip />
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
					<span class="tip">唯一口径：P0加权日均×30×权重比R（1~10倍）；权重取值 10~100，缺失目标月权重时系数=1并判LOW，不伪造预销量。</span>
					<el-button size="small" @click="dryRunForecast">预测预演(不写库)</el-button>
					<el-button size="small" type="primary" @click="writeForecast">正式重算写库</el-button>
				</div>

				<el-form :inline="true" class="filter-bar" size="small">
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
							<el-option label="数据不足 NEEDS_DATA" value="NEEDS_DATA" />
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
					<el-tag type="info">单一口径 P0加权日均 / 目标月{{ recalcStat.targetMonth }}</el-tag>
					<span class="tip">低基数商品仅标风险不拦截权重比（仍按 1~10 倍），须人工确认。</span>
				</div>

				<el-table :data="fcRows" border stripe size="small" v-loading="fcLoading" height="calc(100vh - 470px)">
					<el-table-column label="ASIN" width="160" fixed prop="asin" sortable>
						<template #default="{ row }"><SkuImageCell :row="row" :sku="row.asin || row.sku" /></template>
					</el-table-column>
					<el-table-column label="站点" width="108" prop="marketplaceid" sortable>
						<template #default="{ row }">{{ formatSiteLabel(row) }}</template>
					</el-table-column>
					<el-table-column label="近7天" width="76" align="right" prop="salesSeven" sortable>
						<template #default="{ row }">{{ row.salesSeven ?? '--' }}</template>
					</el-table-column>
					<el-table-column label="近15天" width="76" align="right" prop="salesFifteen" sortable>
						<template #default="{ row }">{{ row.salesFifteen ?? '--' }}</template>
					</el-table-column>
					<el-table-column label="近30天" width="76" align="right" prop="salesMonth" sortable>
						<template #default="{ row }">{{ row.salesMonth ?? '--' }}</template>
					</el-table-column>
					<el-table-column width="102" align="right" prop="avgSales" sortable>
						<template #header><tip-head label="P0加权日均" :tip="tips.avgSalesP1" /></template>
						<template #default="{ row }">{{ num(row.avgSales) }}</template>
					</el-table-column>
					<el-table-column width="90" align="right" prop="forecast30" sortable>
						<template #header><tip-head label="30天预测" :tip="tips.forecast30P1" /></template>
						<template #default="{ row }">{{ num(row.forecast30) }}</template>
					</el-table-column>
					<el-table-column width="90" align="right" prop="forecast90" sortable>
						<template #header><tip-head label="90天预测" :tip="tips.forecast90" /></template>
						<template #default="{ row }">{{ num(row.forecast90) }}</template>
					</el-table-column>
					<el-table-column width="88" align="right" prop="naturalForecast" sortable>
						<template #header><tip-head label="自然需求" :tip="tips.natural30P1" /></template>
						<template #default="{ row }">{{ num(row.naturalForecast) }}</template>
					</el-table-column>
					<el-table-column width="88" align="right" prop="adIncremental" sortable>
						<template #header><tip-head label="广告增量" :tip="tips.adIncrementalP1" /></template>
						<template #default="{ row }">{{ num(row.adIncremental) }}</template>
					</el-table-column>
					<el-table-column width="92" prop="confidence" sortable>
						<template #header><tip-head label="置信度" :tip="tips.confidence" /></template>
						<template #default="{ row }">
							<span class="conf-cell" @click.stop="openConfidenceDiagnosis(row)">
								<el-tag :type="confType(row.confidence)" size="small">{{ confLabel(row.confidence) }}</el-tag>
								<i class="el-icon-question conf-q" />
							</span>
						</template>
					</el-table-column>
					<el-table-column width="68" prop="trend" sortable>
						<template #header><tip-head label="趋势" :tip="tips.trend" /></template>
						<template #default="{ row }">{{ trendIcon(row.trend) }}</template>
					</el-table-column>
					<el-table-column width="86" prop="lowBaseRisk" sortable>
						<template #header><tip-head label="低基数风险" :tip="tips.lowBaseRisk" /></template>
						<template #default="{ row }">
							<el-tag v-if="row.lowBaseRisk" type="danger" size="small">场景放大受限</el-tag>
							<span v-else>--</span>
						</template>
					</el-table-column>
					<el-table-column prop="formulaVersion" label="公式版本" width="128" sortable />
					<el-table-column label="说明" min-width="130">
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
						<el-tag :type="confType(diagForecast.confidence)" size="small">置信度 {{ confLabel(diagForecast.confidence) }}</el-tag>
						<el-tag v-if="diagForecast.lowBaseRisk" type="danger" size="small">低基数风险·场景放大受限</el-tag>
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
import { dateFormat } from '@/utils/index.js';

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
				forecast30: '【30天总需求】公式 = 自然需求 × 场景系数（保守×0.85 / 基准×1 / 增长×1.15，任何场景上限1.30；低基数或置信度LOW时场景系数恒为1不放大，增长退化为基准）。自然需求 = P0加权日均 × 30 × 淡旺季生效倍数（R=到货月权重÷当前月权重，权重W1~W12 10~100，权重比夹逼1~10倍；R>1 时再×影响因子 season_intensity，R≤1 按1）；广告增量恒为0。旧版7/15/30固定加权基准(0.3/0.3/0.4)已停用，仅在诊断面板保留只读参考，不参与计算。注意：逐日模拟/建议补货还会再乘「历史同期系数 histCoef」，R已在自然需求中乘入、不再重复。含义：未来30天预计总销量，与P0补货建议同一需求基数。来源：场景引擎 v1.1.0 + P0融合口径。',
				natural30: '【自然需求】本列 = P0加权日均(店铺日销公式：7日50%+15日30%+30日20%) × 30 × 淡旺季生效倍数（R=到货月权重÷当前月权重，权重W1~W12 10~100，权重比夹逼1~10倍；R>1 时再×影响因子 season_intensity，R≤1 按1） × 场景系数。影响因子按开关启用，关闭/缺失→按1。例：P0加权日均1.67（折月≈50件）、当月权重10、到货月权重50 → R=5，影响因子0.8 → 生效倍数4 → 自然需求1.67×30×4≈200件。仅当补货结果 data_enough=1 且加权日均>0 时生成，否则整行 NEEDS_DATA。不含广告增量。来源：P0补货建议加权日均 + 淡旺季权重比直达 + 影响因子。',
				adIncremental30: '【广告增量】当前口径恒为0：P3不再叠加广告归因，避免与历史总销量重复计算；总需求由 P0加权日均 × 淡旺季生效倍数（R=到货月权重÷当前月权重，R>1 时再×影响因子 season_intensity，R≤1 按1） × 场景系数 驱动。字段保留，后续接入时保守=0、基准=原值、增长×1.15，低基数/低置信度不提升。来源：场景引擎 v1.1.0。',
				confidence: '【置信度】衡量预测输入数据的完备度（不按销量规模判 LOW）：HIGH=近7/15天销量窗口齐备、目标月权重已配置 且 去年同窗口（到货年度上一年的到货月及后2月，如 2026-12 补 2027年1~3月货→取2026-01/02/03）3个月销量齐全；MEDIUM=缺近7/15天窗口 或 去年同窗口缺任一月/为0；LOW=缺关键输入（无目标月季节权重）；NEEDS_DATA=无有效P0加权日均(avg_sales) / P0 data_enough=0 / 需求预测无记录，不生成预测（不是低置信度）。低基数风险由“低基数风险”列独立标记（权重比仍按1~10倍，P3场景系数受限），不改变置信度。点击单元格内问号可看诊断与补录方向。来源：需求预测引擎 v1.5.0。',
				firstStockoutDay: '【首次断货】逐日库存模拟：模拟天数=90~180天；起始库存=max(0, FBA可售−FBA预留)；每日先加入预计到货日=当天的在途，再扣减当日销量。模拟日均=场景30天总需求÷30 × 历史同期系数 histCoef（保留4位，扣减时四舍五入到整数件）；库存首次<0的天数即首次断货日，“模拟期内不断”表示全程库存≥0。来源：逐日模拟引擎 v1.0.0。',
				gapQty: '【缺口量】公式=max(0, 目标覆盖量 − min(模拟期内最低库存, 期末库存))；目标覆盖量=模拟日均 × 30 × 目标覆盖月数（默认3个月）。模拟日均=场景30天总需求÷30×历史同期系数histCoef（已含场景系数与淡旺季权重比R）。含义：为达到目标覆盖所缺的件数，衡量断货缺口大小。来源：逐日模拟引擎 v1.0.0。',
				suggestQty: '【建议补货】与P0统一库存位置口径、不做MOQ/包装取整：① 自然需求 = 加权日均(店铺日销公式) × 30 × 淡旺季生效倍数（R=到货月权重÷当前月权重，权重10~100，权重比夹逼1~10倍；R>1 时再×影响因子 season_intensity，R≤1 按1；开关关/任一月权重缺失或≤0→1）；② 场景30天需求 = 自然需求 × 场景系数（保守×0.85/基准×1/增长×1.15，上限1.30；低基数或置信度LOW时场景系数=1不放大）；③ 最终日均 = 场景30天需求÷30 × 历史系数 histCoef（clamp(1+(历史指数−系统指数)×α,0.70,1.30)）；④ 目标库存 = ⌈最终日均 × (补货周期 + 目标覆盖天数 + 安全库存天数)⌉；⑤ 库存位置 = max(0, FBA可用 + FBA在途W/S/R − FBA预留)；⑥ 建议补货 = max(0, 目标库存 − 库存位置)；⑦ 清库存标签 C_CLEAR/F_CLEARANCE 强制=0。含义：建议补货件数；只生成草稿不自动下采购单。来源：补货建议引擎 v1.1.0 + P0融合口径。',
				latestShipDate: '【最晚发货日】公式=预计断货日 − 补货总周期；预计断货日优先取逐日模拟首次断货日，否则取补货结果的预计断货日(stockout_date)；总周期=补货结果 lead_days（采购+国内处理+头程+FBA接收；海外中转路径另加海外仓处理，分段相加不重复）；无断货日或周期为空显示“--”。含义：为不断货最晚必须发货的日期。来源：补货建议引擎 v1.1.0。',
				seasonPhase: '【旺季阶段】按“到货月”(到货日所在月)及前后月权重 W1~W12(10~100) 判定：权重≥70视为旺季；当月非旺且下月旺=旺季前(提前备货)、当月旺=旺季中、上月旺且当月回落=旺季后、其余=常态；到货月权重缺失=数据不足；相邻月权重缺失按中性100处理。数量影响统一按淡旺季生效倍数（R=到货月权重÷当前月权重，R>1 时再×影响因子 season_intensity，R≤1 按1）乘入自然需求（见建议补货说明）。来源：补货建议引擎 v1.1.0。',
				alertType: '【预警】双向预警，断货优先于冗余：STOCKOUT=逐日模拟库存转负（含首次断货日）；OVERSTOCK=模拟期末库存 > 目标覆盖总量×3.5（目标覆盖总量=模拟日均×30×3个月），或命中清库存标签强制建议量=0；NEEDS_DATA=无有效自然需求/销量基准，不臆造补货量；NONE=模拟期内健康。来源：逐日模拟引擎 v1.0.0。',
				avgSalesP1: '【P0加权日均】需求预测唯一基数 = 补货结果 avg_sales（店铺日销公式：默认近7天÷7×0.5 + 近15天÷15×0.3 + 近30天÷30×0.2，可按店铺配置）。它替代了旧版预测引擎额外做的 7/15/30 固定加权基准（7日日均×0.3 + 15日日均×0.3 + 30日日均×0.4）；近7/15/30天原始销量仍保留，继续用于趋势、低基数与置信度校验，旧公式在诊断面板作为只读参考对照保留（不参与计算）。缺失或≤0、或补货结果 data_enough=0 → 整行 NEEDS_DATA，不补零。来源：P0补货引擎 v1.1.0。',
				forecast30P1: '【30天预测】唯一口径 = 自然需求 + 广告增量（广告增量当前固定0）。自然需求 = P0加权日均(avg_sales) × 30 × 权重比 R；R = 目标月权重 ÷ 当前月权重（权重W1~W12，10~100；系数1~10倍，低于1按1、高于10按10；目标月权重缺失/≤0 则系数=1并判LOW）。旧版7/15/30固定加权基准(0.3/0.3/0.4)已停用，仅在置信度诊断保留只读参考对照，不参与计算。forecast60/90沿用30天值。无有效P0加权日均或 data_enough=0 时显示“--”(NEEDS_DATA，不补零)。来源：需求预测引擎 v1.5.0。',
				natural30P1: '【自然需求】唯一口径 = P0加权日均(avg_sales) × 30 × 权重比 R。R = 目标月权重 ÷ 当前月权重，权重W1~W12 10~100，系数1~10倍（低于1按1、高于10按10；任一月缺失/≤0 → R=1）。与P0补货建议、P3三场景同一需求基数；不含广告归因。例：P0加权日均1.67、当前月权重10、到货月权重50 → R=5 → 自然需求1.67×30×5≈250.5。来源：需求预测引擎 v1.5.0。',
				adIncrementalP1: '【广告增量】当前口径固定输出0：尚未接入广告增量模型，不与历史总销量重复相加；故30天预测=自然需求。字段保留，后续接入后再参与合计。来源：需求预测引擎 v1.5.0。',
				forecast90: '【90天预测】当前口径为沿用30天预测（forecast90=forecast30），不做×2/×3线性外推；90~180天的跨月需求由补货页逐日模拟(simulationDays=90~180)独立驱动。来源：需求预测引擎 v1.5.0。',
				trend: '【趋势】近7日日均销量 vs 近30日日均销量：7日日均大于30日日均=UP上升，小于=DOWN下降，相等=FLAT平稳；近7天销量或近30天销量缺失/≤0时不判定（显示--）。来源：需求预测引擎 v1.4.0。',
				lowBaseRisk: '【低基数风险】触发任一条件：近30天销量<30件；或新品（t_product_info.openDate 起上架≤30天）；或断货信号（stockout_status=无法预测/数据不足）；P3场景页另将“近30天销量<30 或 data_enough=0 或 需求预测lowBaseRisk”并入限制。命中后：P3场景系数恒为1、增长退化为基准、广告不提升；P0/P1/P3权重比不受拦截，仍按1~10倍计算；须人工确认真实需求。置信度独立按数据完备度判定，不因低基数降级。来源：需求预测引擎 v1.5.0 + P0/P3融合口径。'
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
			fcForm: { targetMonth: new Date().getMonth() + 1, confidence: '', sku: '', marketplaceid: '' },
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
		confType(c) { return c === 'HIGH' ? 'success' : c === 'MEDIUM' ? 'warning' : c === 'LOW' ? 'danger' : 'info'; },
		confLabel(c) { return c === 'NEEDS_DATA' ? '数据不足' : (c || '--'); },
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
			fcApi.recalcForecast({ targetMonth: this.fcForm.targetMonth, dryRun })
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
			parts.push('P0数据充足：' + (row.dataEnough === true ? '是' : row.dataEnough === false ? '否' : '未知'));
			parts.push('P0加权日均：' + (row.avgSales != null ? row.avgSales : '缺失'));
			parts.push('近30天销量：' + (row.salesMonth != null ? row.salesMonth : '缺失'));
			if (row.lowBaseRisk) parts.push('低基数风险：P3场景放大受限（权重比仍按1~10倍）');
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
			// 旧版预测引擎 7/15/30 固定加权基准日均（7日×0.3 + 15日×0.3 + 30日×0.4），仅诊断参考，不参与任何计算
			const s7v = has(f.salesSeven) ? Number(f.salesSeven) : NaN;
			const s15v = has(f.salesFifteen) ? Number(f.salesFifteen) : NaN;
			const s30v = has(f.salesMonth) ? Number(f.salesMonth) : NaN;
			const legacyDaily = [s7v, s15v, s30v].every(n => Number.isFinite(n) && n >= 0)
				? (s7v / 7 * 0.3 + s15v / 15 * 0.3 + s30v / 30 * 0.4) : null;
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
				{ label: 'P0加权日均(avg_sales)', value: disp(f.avgSales), missing: !has(f.avgSales) || Number(f.avgSales) <= 0,
				  role: '需求预测唯一基数：自然需求 = avg_sales × 30 × 权重比R；缺失或≤0则整行 NEEDS_DATA', source: '补货结果 t_replenish_result.avg_sales（店铺日销公式：7日50%+15日30%+30日20%，未取整）' },
				{ label: '旧版7/15/30加权日均(参考)', value: legacyDaily != null ? legacyDaily.toFixed(2) : '窗口不全不可算',
				  missing: legacyDaily == null,
				  role: '仅参考对照（已停用，不参与预测/补货计算）：旧版 v1.4 基准 = 7日日均×0.3 + 15日日均×0.3 + 30日日均×0.4',
				  source: '由上方近7/15/30天销量实时折算；当前唯一基数改用 P0加权日均（店铺日销公式，默认7日50%+15日30%+30日20%）' },
				{ label: 'P0数据充足(data_enough)', value: f.dataEnough === true ? '是' : f.dataEnough === false ? '否' : '缺失',
				  missing: f.dataEnough === null || f.dataEnough === undefined,
				  role: 'P0是否足够生成建议；false则整行 NEEDS_DATA（与P0补货建议一致）', source: '补货结果 t_replenish_result.data_enough' },
				{ label: '近30天销量', value: disp(f.salesMonth), missing: !has(f.salesMonth),
				  role: '近30天销量（低基数判定与权重比基数参考，不再作为预测基数）', source: '来自订单/销量报表同步（补货结果 sales_month）' },
				{ label: '近15天销量', value: disp(f.salesFifteen), missing: !has(f.salesFifteen),
				  role: '置信度完备度校验（7/15天窗口）', source: '来自订单/销量报表同步（补货结果 sales_fifteen）' },
				{ label: '近7天销量', value: disp(f.salesSeven), missing: !has(f.salesSeven),
				  role: '短期趋势判定与置信度完备度校验', source: '来自订单/销量报表同步（补货结果 sales_seven）' },
				{ label: '今日销量', value: disp(f.salesToday), missing: !has(f.salesToday),
				  role: '当日销量参考', source: '来自订单/销量报表同步（补货结果 sales_today）' },
				{ label: '目标月季节权重', value: disp(f.targetWeight), missing: !has(f.targetWeight),
				  role: '权重比R分子（目标月权重÷当前月权重，系数1~10倍）；缺失则系数=1并降置信度为 LOW', source: '季节权重表 product_seasonality_weights' },
				{ label: '当前月权重(基准月)', value: disp(f.baseWeight), missing: !has(f.baseWeight),
				  role: '权重比R分母（当前月权重）；缺失/≤0则系数=1', source: '同上，季节权重表当前月' },
				{ label: '低基数风险', value: f.lowBaseRisk === true ? '是' : f.lowBaseRisk === false ? '否' : '缺失',
				  missing: f.lowBaseRisk === null || f.lowBaseRisk === undefined,
				  role: 'P3场景系数不放大，权重比仍按1~10倍，须人工确认', source: '月销<30 或 新品(上架≤30天) 或 断货信号，自动判定' },
				{ label: '数据完整标记', value: f.dataEnough === true ? '是' : f.dataEnough === false ? '否' : '缺失',
				  missing: f.dataEnough === null || f.dataEnough === undefined,
				  role: '数据是否足以支撑预测', source: '由断货/数据充足信号（补货结果 data_enough）判定' }
			];
		},
		buildDiagConclusions(f) {
			const out = [];
			const has = v => v !== null && v !== undefined;
			const hasAvg = has(f.avgSales) && Number(f.avgSales) > 0;
			const isNeeds = f.confidence === 'NEEDS_DATA' || !hasAvg || f.dataEnough === false;
			const refMonths = String(f.histRefMonths || '').split(',').map(s => s.trim()).filter(Boolean);
			const qty = (() => { try { return f.histMonthQty ? JSON.parse(f.histMonthQty) : {}; } catch (e) { return {}; } })();
			const missHist = refMonths.filter(m => !qty[m] || Number(qty[m]) <= 0);
			if (isNeeds) {
				out.push('【无P0基数/数据不足 · NEEDS_DATA】P0加权日均(avg_sales)缺失或≤0、或补货结果 data_enough=0 → 不生成预测（forecast 为空），置信度记为 NEEDS_DATA（数据不足，不是低置信度）。补录方向：先核对补货主表是否已重算（avg_sales/data_enough）及店铺日销公式配置；确无销量的滞销/下架品可忽略，不补零、不臆造。');
			} else {
				if (f.confidence === 'HIGH' && !f.lowBaseRisk && has(f.targetWeight)) {
					out.push('该预测置信度为 HIGH：当前 7/15 天销量窗口、目标月权重与去年同窗口(' + (refMonths.join('/') || '--') + '月)销量均齐备，数据充分。');
				} else if (f.confidence === 'MEDIUM') {
					if (missHist.length) {
						out.push('【历史同窗口缺失】去年同窗口 ' + missHist.map(m => m + '月').join('、') + ' 销量缺失或为0（口径为到货年度上一年的同月，例：2026-12 补 2027 年 1~3 月货 → 参考 2026 年 1/2/3 月）→ 置信度降为 MEDIUM（不影响预测数值、不阻断补货）。补录方向：新品无去年数据属正常；若月销表已有该月销量仍缺失，说明历史窗口取数/重算链路未更新，请重算补货与需求预测。');
					} else if (!has(f.salesSeven) || !has(f.salesFifteen)) {
						const miss = [!has(f.salesSeven) ? '近7天' : '', !has(f.salesFifteen) ? '近15天' : ''].filter(Boolean).join('、');
						out.push('【历史不足】' + miss + '销量缺失 → 无法做多窗口降噪与趋势判定，置信度降为 MEDIUM。补录方向：恢复对应窗口的销量同步数据。');
					} else if (!refMonths.length) {
						out.push('【无历史同窗口数据】未取得去年同窗口(到货月及后2月)销量 → 置信度降为 MEDIUM。新品/无去年数据属正常；如需提升置信度，请补齐去年同窗口销量后重算。');
					} else {
						out.push('置信度为 MEDIUM：当前销量窗口或去年同窗口数据不完整，详见上方数据窗口核对。');
					}
				}
				if (!has(f.targetWeight)) {
					out.push('【权重缺失】目标月季节权重未维护 → 不做旺季放大，置信度降为 LOW。补录方向：在「商品经营策略中枢 / 季节权重」按站点+类目补录该月权重（10~100，100=中性）。');
				}
			}
			if (f.lowBaseRisk === true) {
				const why = (f.reason && /断货/.test(f.reason)) ? '因断货/数据不足' : (f.reason && /新品|无历史/.test(f.reason)) ? '因新品/上架≤30天' : ('近30天销量' + (has(f.salesMonth) ? '仅' + f.salesMonth + '件(低于30件阈值)' : '低于阈值'));
				out.push('【低基数风险】' + why + ' → P3场景系数恒1/增长退化为基准；淡旺季权重比与P1权重系数不受拦截，仍按1~10倍计算（置信度仍按数据完备度判定，不因低基数降级）。须人工确认真实需求后再决策补货。');
			}
			if (f.dataEnough === false && !f.lowBaseRisk && !isNeeds) {
				out.push('【数据不足信号】补货结果 data_enough=0 → 请核对销量同步与库存状态后重算。');
			}
			// 旧版7/15/30固定加权日均参考对比（只读，不参与预测）
			const s7c = has(f.salesSeven) ? Number(f.salesSeven) : NaN;
			const s15c = has(f.salesFifteen) ? Number(f.salesFifteen) : NaN;
			const s30c = has(f.salesMonth) ? Number(f.salesMonth) : NaN;
			if ([s7c, s15c, s30c].every(n => Number.isFinite(n) && n >= 0)) {
				const legacy = s7c / 7 * 0.3 + s15c / 15 * 0.3 + s30c / 30 * 0.4;
				const cur = has(f.avgSales) ? Number(f.avgSales) : null;
				const diff = cur != null && legacy > 0 ? ((cur - legacy) / legacy * 100) : null;
				out.push('【公式参考对照】旧版7/15/30固定加权日均(0.3/0.3/0.4)=' + legacy.toFixed(2)
					+ (cur != null ? '，当前P0加权日均(店铺日销公式，默认7日50%+15日30%+30日20%)=' + cur.toFixed(2) : '')
					+ (diff != null && Number.isFinite(diff) ? '（当前较旧版' + (diff >= 0 ? '+' : '') + diff.toFixed(1) + '%）' : '')
					+ '；旧公式已停用，仅保留参考对照，不参与预测。');
			}
			if (!out.length) {
				out.push('置信度为 ' + confLabel(f.confidence) + '，未识别到明确缺失项，判定依据：' + (f.reason || '无') + '。可结合上方数据窗口核对具体字段。');
			}
			return out;
		},
		fmtDay(v) { if (!v) return '--'; try { return dateFormat(v); } catch (e) { return '--'; } },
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
