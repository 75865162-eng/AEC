<template>
	<div class="main-sty">
		<div class="stat-bar">
			<span class="title">季节预测中心 · P1</span>
			<span class="tip">权重取值 10~100（100=中性不放大）；缺失月份留空=NEEDS_DATA，不伪造预销量。权重变更留版本，不自动触发预算/采购。</span>
			<el-button size="small" @click="dryRunForecast">预测预演(不写库)</el-button>
			<el-button size="small" type="primary" @click="writeForecast">正式重算写库</el-button>
		</div>

		<el-form :inline="true" class="filter-bar" size="small">
			<el-form-item label="模式">
				<el-select v-model="form.mode" style="width:200px">
					<el-option label="基准月对比 BASE_MONTH" value="BASE_MONTH" />
					<el-option label="全年标准化 YEAR_NORMALIZED" value="YEAR_NORMALIZED" />
				</el-select>
			</el-form-item>
			<el-form-item label="目标月">
				<el-select v-model="form.targetMonth" style="width:110px">
					<el-option v-for="m in 12" :key="m" :label="m + '月'" :value="m" />
				</el-select>
			</el-form-item>
			<el-form-item label="置信度">
				<el-select v-model="form.confidence" clearable placeholder="全部" style="width:130px">
					<el-option label="HIGH" value="HIGH" />
					<el-option label="MEDIUM" value="MEDIUM" />
					<el-option label="LOW" value="LOW" />
				</el-select>
			</el-form-item>
			<el-form-item label="国家">
				<Market ref="marketRef" @change="onMarketChange" />
			</el-form-item>
			<el-form-item label="SKU"><el-input v-model="form.sku" clearable placeholder="SKU" style="width:150px" /></el-form-item>
			<el-form-item><el-button @click="loadForecasts">查询预测</el-button></el-form-item>
		</el-form>

		<div class="insight-bar" v-if="recalcStat">
			<el-tag>扫描 {{ recalcStat.scanned }}</el-tag>
			<el-tag type="warning">低基数风险 {{ recalcStat.lowBaseRisk }}</el-tag>
			<el-tag type="danger">数据不足 {{ recalcStat.needsData }}</el-tag>
			<el-tag type="info">{{ recalcStat.mode }} / 目标月{{ recalcStat.targetMonth }}</el-tag>
			<span class="tip">低基数商品禁止按权重放大，须人工确认——杜绝误备货。</span>
		</div>

		<el-table :data="rows" border stripe size="small" v-loading="loading" height="calc(100vh - 360px)">
			<el-table-column label="SKU" width="180" fixed prop="sku" sortable>
				<template #default="{ row }">
					<div class="sku-cell">
						<img v-if="row.image" :src="row.image" class="sku-thumb" />
						<img v-else :src="$require('empty/noimage40.png')" class="sku-thumb" />
						<span :title="row.sku">{{ row.sku }}</span>
					</div>
				</template>
			</el-table-column>
			<el-table-column label="站点" width="120" prop="marketplaceid" sortable>
				<template #default="{ row }">{{ siteLabel(row) }}</template>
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
			<el-table-column label="30天预测" width="110" align="right" prop="forecast30" sortable>
				<template #default="{ row }">{{ num(row.forecast30) }}</template>
			</el-table-column>
			<el-table-column label="90天预测" width="110" align="right" prop="forecast90" sortable>
				<template #default="{ row }">{{ num(row.forecast90) }}</template>
			</el-table-column>
			<el-table-column label="自然需求" width="110" align="right" prop="naturalForecast" sortable>
				<template #default="{ row }">{{ num(row.naturalForecast) }}</template>
			</el-table-column>
			<el-table-column label="广告增量" width="110" align="right" prop="adIncremental" sortable>
				<template #default="{ row }">{{ num(row.adIncremental) }}</template>
			</el-table-column>
			<el-table-column label="置信度" width="130" prop="confidence" sortable>
				<template #default="{ row }">
					<el-tag :type="confType(row.confidence)" size="small">{{ row.confidence }}</el-tag>
					<el-tooltip :content="confidenceSource(row)" placement="top" effect="light">
						<span class="conf-help">?</span>
					</el-tooltip>
				</template>
			</el-table-column>
			<el-table-column label="趋势" width="80" prop="trend" sortable>
				<template #default="{ row }">{{ trendIcon(row.trend) }}</template>
			</el-table-column>
			<el-table-column label="低基数风险" width="100" prop="lowBaseRisk" sortable>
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
	</div>
</template>

<script>
import api from '@/api/amazon/profit/p1ForecastApi';
import { getCountryCode } from '@/utils/index';
import Market from '@/components/header/market.vue';

export default {
	name: 'SeasonalityCenter',
	components: { Market },
	data() {
		return {
			loading: false,
			form: { mode: 'BASE_MONTH', targetMonth: new Date().getMonth() + 1, confidence: '', sku: '', marketplaceid: '' },
			rows: [],
			recalcStat: null
		};
	},
	mounted() {
		if (this.$refs.marketRef) this.$refs.marketRef.show(null, true);
		this.loadForecasts();
	},
	methods: {
		onMarketChange(val) {
			this.form.marketplaceid = typeof val === 'string' ? val : (val && val.marketplaceid) || '';
			this.loadForecasts();
		},
		loadForecasts() {
			this.loading = true;
			api.queryForecasts({ sku: this.form.sku, confidence: this.form.confidence, marketplaceid: this.form.marketplaceid || undefined, limit: 300 })
				.then(res => { this.rows = res.data || []; })
				.finally(() => { this.loading = false; });
		},
		runForecast(dryRun) {
			this.loading = true;
			api.recalcForecast({ mode: this.form.mode, targetMonth: this.form.targetMonth, dryRun })
				.then(res => {
					this.recalcStat = res.data;
					this.$message.success(dryRun ? '预演完成（未写库）' : '重算写库完成');
					if (!dryRun) this.loadForecasts();
				})
				.finally(() => { this.loading = false; });
		},
		dryRunForecast() { this.runForecast(true); },
		writeForecast() {
			this.$confirm('正式重算将写入需求预测表，是否继续？', '确认', { type: 'warning' })
				.then(() => this.runForecast(false)).catch(() => {});
		},
		num(v) { return (v === null || v === undefined) ? '--' : Number(v).toFixed(1); },
		confType(c) { return c === 'HIGH' ? 'success' : c === 'MEDIUM' ? 'warning' : 'danger'; },
		trendIcon(t) { return t === 'UP' ? '↑ 上升' : t === 'DOWN' ? '↓ 下降' : t === 'FLAT' ? '→ 平稳' : '--'; },
		// 站点显示：国家-店铺名（后端补 marketplacename，缺失时前端兜底 getCountryCode）
		siteLabel(row) {
			const country = row.marketplacename || getCountryCode(row.marketplaceid) || row.marketplaceid || '';
			return country && country !== row.marketplaceid ? country + '-AECOB' : (row.marketplaceid || '--');
		},
		// 置信度来源：说明该置信度由哪些真实信息判定，便于运营据此补数据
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
		}
	}
};
</script>

<style scoped>
.main-sty { padding: 12px; }
.stat-bar { display: flex; align-items: center; gap: 12px; margin-bottom: 10px; }
.stat-bar .title { font-size: 16px; font-weight: bold; }
.insight-bar { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; padding: 8px; background: #f5f7fa; }
.tip { color: #909399; font-size: 12px; }
.reason-cell { display: inline-block; max-width: 180px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sku-cell { display: flex; align-items: center; gap: 6px; }
.sku-thumb { width: 34px; height: 34px; object-fit: cover; border-radius: 3px; flex-shrink: 0; }
.conf-help { display: inline-flex; align-items: center; justify-content: center; width: 15px; height: 15px; margin-left: 4px; border-radius: 50%; background: #e4e7ed; color: #909399; font-size: 11px; cursor: help; vertical-align: middle; }
.conf-help:hover { background: #409eff; color: #fff; }
</style>
