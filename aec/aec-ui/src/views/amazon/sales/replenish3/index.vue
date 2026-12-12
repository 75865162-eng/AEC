<template>
	<div class="main-sty">
		<div class="stat-bar">
			<span class="title">智能补货中心 · P3</span>
			<span class="tip">总需求=自然需求+广告增量（不重复计历史广告归因）；低基数/低置信度禁止放大；在途按到货日抵扣，晚于断货日的在途不提前抵扣；只出建议草稿，不自动下采购单。</span>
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

		<el-table :data="rows" border stripe size="small" v-loading="loading" height="calc(100vh - 400px)" @row-click="onRowClick">
			<el-table-column label="SKU" width="180" fixed="left" prop="sku" sortable>
				<template #default="{ row }"><SkuImageCell :row="row" /></template>
			</el-table-column>
			<el-table-column label="站点" width="120" prop="marketplaceid" sortable>
				<template #default="{ row }">{{ formatSiteLabel(row) }}</template>
			</el-table-column>
			<el-table-column label="场景" width="110">
				<template #default="{ row }"><el-tag size="small" :type="scenarioTag(row.scenario)">{{ scenarioName(row.scenario) }}</el-tag></template>
			</el-table-column>
			<el-table-column label="30天总需求" width="110" align="right"><template #default="{ row }">{{ num(row.forecast30) }}</template></el-table-column>
			<el-table-column label="自然" width="90" align="right"><template #default="{ row }">{{ num(row.naturalForecast30) }}</template></el-table-column>
			<el-table-column label="广告增量" width="90" align="right"><template #default="{ row }">{{ num(row.adIncremental30) }}</template></el-table-column>
			<el-table-column label="置信度" width="90"><template #default="{ row }"><el-tag size="small" :type="confType(row.confidence)">{{ row.confidence }}</el-tag></template></el-table-column>
			<el-table-column label="首次断货" width="110"><template #default="{ row }">{{ row.firstStockoutDay == null ? '模拟期内不断' : ('第' + row.firstStockoutDay + '天') }}</template></el-table-column>
			<el-table-column label="缺口量" width="90" align="right"><template #default="{ row }">{{ num(row.gapQty) }}</template></el-table-column>
			<el-table-column label="建议补货" width="100" align="right"><template #default="{ row }">{{ row.suggestQty == null ? '--' : row.suggestQty }}</template></el-table-column>
			<el-table-column label="最晚发货日" width="120"><template #default="{ row }">{{ row.latestShipDate || '--' }}</template></el-table-column>
			<el-table-column label="旺季阶段" width="120"><template #default="{ row }">{{ phaseName(row.seasonPhase) }}</template></el-table-column>
			<el-table-column label="预警" width="120"><template #default="{ row }"><el-tag size="small" :type="alertTagType(row.alertType)">{{ alertLabel(row.alertType) }}</el-tag></template></el-table-column>
			<el-table-column prop="reason" label="说明" min-width="200" show-overflow-tooltip />
		</el-table>

		<el-drawer :title="'逐日模拟推演 - ' + curSku" v-model="drawerVisible" size="55%" v-if="curSku">
			<div class="drawer-tip">按天扣减预测销量、按到货日加入在途；库存转负即为断货日。此推演不写库。</div>
			<div ref="chart" style="width:100%;height:360px"></div>
			<div class="sim-stat" v-if="simResult">
				<el-tag>基准30天需求 {{ num(simResult.baseForecast30) }}</el-tag>
				<el-tag type="danger" v-if="simResult.firstStockoutDay != null">首次断货 第{{ simResult.firstStockoutDay }}天</el-tag>
				<el-tag v-else type="success">模拟期内不断货</el-tag>
				<el-tag type="warning">缺口 {{ num(simResult.gapQty) }}</el-tag>
			</div>
		</el-drawer>
	</div>
</template>

<script>
import api from '@/api/amazon/sales/replenish3Api';
import * as echarts from 'echarts';

export default {
	name: 'Replenish3Center',
	data() {
		return {
			loading: false,
			form: { scenario: '', alertType: '', sku: '', simulationDays: 90 },
			rows: [],
			alertCount: [],
			recalcStat: null,
			drawerVisible: false,
			curSku: '',
			curMarket: '',
			simResult: null,
			chart: null
		};
	},
	mounted() { this.loadRows(); this.loadCount(); },
	beforeDestroy() { if (this.chart) this.chart.dispose(); },
	methods: {
		loadRows() {
			this.loading = true;
			api.queryScenarios({ sku: this.form.sku, scenario: this.form.scenario, alertType: this.form.alertType, limit: 500 })
				.then(res => {
					this.rows = res.data || [];
					if (this.rows.length) this.enrichRowsWithImages(this.rows);
				})
				.finally(() => { this.loading = false; });
		},
		loadCount() { api.countByAlert().then(res => { this.alertCount = res.data || []; }); },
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
			this.curSku = row.sku; this.curMarket = row.marketplaceid; this.simResult = null;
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
		phaseName(p) { return ({ PRE_SEASON: '旺季前准备', IN_SEASON: '旺季中增长', POST_SEASON: '旺季后回落', NORMAL: '常态', NEEDS_DATA: '数据不足' })[p] || p || '--'; }
	}
};
</script>

<style scoped>
.main-sty { padding: 12px; }
.stat-bar { display: flex; align-items: center; gap: 12px; margin-bottom: 10px; }
.stat-bar .title { font-size: 16px; font-weight: bold; }
.insight-bar { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; padding: 8px; background: #f5f7fa; }
.filter-bar { margin-bottom: 8px; }
.tip { color: #909399; font-size: 12px; }
.drawer-tip { color: #909399; font-size: 12px; margin-bottom: 8px; }
.sim-stat { display: flex; gap: 10px; margin-top: 12px; }
</style>
