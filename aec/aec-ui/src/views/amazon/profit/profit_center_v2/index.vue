<template>
	<div class="main-sty">
		<el-form :inline="true" :model="form" class="filter-bar" size="small">
			<el-form-item label="SKU">
				<el-input v-model="form.sku" placeholder="SKU" clearable style="width:160px" />
			</el-form-item>
			<el-form-item label="站点">
				<el-select v-model="form.marketplace" placeholder="全部" clearable style="width:150px">
					<el-option v-for="m in marketplaces" :key="m" :label="m" :value="m" />
				</el-select>
			</el-form-item>
			<el-form-item label="周期">
				<el-date-picker v-model="form.periodRange" type="daterange" value-format="YYYY-MM-DD"
					range-separator="至" start-placeholder="开始" end-placeholder="结束" style="width:230px" />
			</el-form-item>
			<el-form-item label="计算版本">
				<el-select v-model="selectedVersion" placeholder="全部版本" clearable style="width:190px">
					<el-option v-for="v in versions" :key="v" :label="v" :value="v" />
				</el-select>
			</el-form-item>
			<el-form-item>
				<el-button type="primary" @click="loadData">查询</el-button>
				<el-button @click="resetFilter">重置</el-button>
			</el-form-item>
		</el-form>

		<div class="stat-bar">
			<span>共 <b>{{ total }}</b> 条<span v-if="selectedVersion">（版本 {{ selectedVersion }}）</span></span>
			<span class="tip">口径：毛利润与毛利率同源；任一成本缺失则毛利为 NEEDS_DATA（显示"--"，不按0估算），缺失项见黄色标注与悬停提示；收入为0时毛利率亦为"--"。默认仅展示可信口径（v2.0.0-p0-needsdata，成本缺失返回 NEEDS_DATA）；历史 v2.0.0-p0-backfill、v2.0.0-p0-recalc 版本因缺采购成本/头程/广告费用却按0估算产出虚假毛利，已从查询结果隔离，不用于经营决策。</span>
			<el-button size="small" @click="dryRun">重算预演(不写库)</el-button>
		</div>

		<!-- D2+D3 加权合计毛利率：SUM(毛利)/SUM(收入)，按站点+币种分组，剔除NEEDS_DATA -->
		<div class="aggregate-bar" v-if="aggregates.length">
			<span class="agg-title">合计毛利率（加权 · 按站点/币种）：</span>
			<el-tag v-for="(a, i) in aggregates" :key="i" size="small" type="info" class="agg-tag">
				{{ a.marketplace || '未知站点' }} · {{ a.currency || '—' }}：
				<b :class="profitClass(a.aggregateMargin)">{{ a.aggregateMargin === null ? '--' : Number(a.aggregateMargin).toFixed(2) + '%' }}</b>
				<span class="agg-meta">（有效 {{ a.validRows }}/{{ a.totalRows }}，覆盖 {{ a.coverage }}%，NEEDS_DATA {{ a.needsDataRows }}）</span>
			</el-tag>
			<span v-if="!aggregates.length" class="tip">无有效数据可合计</span>
		</div>

		<el-table :data="filteredRows" border stripe size="small" v-loading="loading" height="calc(100vh - 250px)">
			<el-table-column label="SKU" width="180" fixed="left" prop="sku" sortable>
				<template #default="{ row }"><SkuImageCell :row="row" /></template>
			</el-table-column>
			<el-table-column label="站点" width="120" prop="marketplace" sortable>
				<template #default="{ row }">{{ formatSiteLabel(row) }}</template>
			</el-table-column>
			<el-table-column prop="period" label="周期" width="110">
				<template #default="{ row }">{{ formatDate(row.period) }}</template>
			</el-table-column>
			<el-table-column prop="currency" label="币种" width="70" />
			<el-table-column label="销售收入" width="110" align="right">
				<template #default="{ row }">{{ money(row.salesIncome) }}</template>
			</el-table-column>
			<el-table-column label="平台费" width="100" align="right">
				<template #default="{ row }">{{ money(row.platformFee) }}</template>
			</el-table-column>
			<el-table-column label="广告费" width="100" align="right">
				<template #default="{ row }">{{ money(row.adFee) }}</template>
			</el-table-column>
			<el-table-column label="仓储服务费" width="110" align="right">
				<template #default="{ row }">{{ money(row.storageFee) }}</template>
			</el-table-column>
			<el-table-column label="采购成本" width="100" align="right">
				<template #default="{ row }">{{ money(row.purchaseCost) }}</template>
			</el-table-column>
			<el-table-column label="毛利润" width="110" align="right">
				<template #default="{ row }">
					<span :class="profitClass(row.grossProfit)">{{ money(row.grossProfit) }}</span>
				</template>
			</el-table-column>
			<el-table-column label="毛利率" width="90" align="right">
				<template #default="{ row }">
					<span :class="profitClass(row.grossMargin)">{{ percent(row.grossMargin) }}</span>
				</template>
			</el-table-column>
			<el-table-column label="完整率" width="140">
				<template #default="{ row }">
					<el-tooltip :content="row.missingItems || '数据完整'" placement="top" v-if="isIncomplete(row)">
						<span class="incomplete-tag">{{ row.dataCompleteness }}%</span>
					</el-tooltip>
					<span v-else>{{ row.dataCompleteness }}%</span>
				</template>
			</el-table-column>
			<el-table-column prop="calcVersion" label="计算版本" width="150" />
		</el-table>
	</div>
</template>

<script>
export default { name: "统一利润数据中心v2" };
</script>
<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import { ElMessage } from 'element-plus';
import profitV2Api from '@/api/amazon/profit/profitV2Api';
import { formatSiteLabel } from '@/utils/index';
import { enrichRowsWithImages } from '@/utils/strategyDisplay';

const form = reactive({ sku: '', marketplace: '', periodRange: [] });
const rows = ref([]);
const aggregates = ref([]); // D2加权合计（按站点+币种分组）
const total = computed(() => filteredRows.value.length);
const loading = ref(false);
const marketplaces = ref(['Amazon.com', 'Amazon.ca', 'Amazon.com.mx']);
// 多版本并存：按 calcVersion 分组，默认展示最新版本，可切换对比（不重复平铺）
const selectedVersion = ref('');
const versions = computed(() => {
	const arr = Array.from(new Set(rows.value.map(r => r.calcVersion).filter(Boolean)));
	// 新口径 needsdata 版本置顶为默认（语义最新），其余按字母降序；新旧仍可切换对比
	return arr.sort((a, b) => {
		const na = a.includes('needsdata') ? 1 : 0;
		const nb = b.includes('needsdata') ? 1 : 0;
		if (na !== nb) return nb - na;
		return b.localeCompare(a);
	});
});
const filteredRows = computed(() => selectedVersion.value
	? rows.value.filter(r => r.calcVersion === selectedVersion.value)
	: rows.value);

function formatDate(v) {
	if (v === null || v === undefined || v === '') return '--';
	// period 兼容三种形态：毫秒时间戳(13位)/秒时间戳(10位)/日期字符串
	// 后端返回毫秒时间戳(如 1796054400000 = 北京时间 2026-12-01)，按 UTC+8 归一到自然日
	if (typeof v === 'number' || /^\d{10,13}$/.test(String(v))) {
		let n = Number(v);
		if (String(n).length <= 10) n = n * 1000; // 秒 -> 毫秒
		const d = new Date(n + 8 * 60 * 60 * 1000);
		return Number.isNaN(d.getTime()) ? '--' : d.toISOString().substring(0, 10);
	}
	return String(v).substring(0, 10);
}
function money(v) {
	if (v === null || v === undefined) return '--'; // 缺失不补零，展示 --
	return Number(v).toFixed(2);
}
function percent(v) {
	if (v === null || v === undefined) return '--'; // 收入为0：--，不显示 0% 或 Infinity
	return Number(v).toFixed(2) + '%';
}
function profitClass(v) {
	if (v === null || v === undefined) return '';
	return Number(v) >= 0 ? 'profit-pos' : 'profit-neg'; // 中国习惯：涨/正 红，跌/负 绿
}
function isIncomplete(row) {
	return row.dataCompleteness === null || Number(row.dataCompleteness) < 100;
}

function loadData() {
	loading.value = true;
	// 【P0-1】此处不传 calcVersion：后端默认只返回可信版本全集（已排除假的 backfill），
	// 版本下拉由返回数据聚合而成；若按选中版本过滤后端，下拉会只剩当前项、无法切换对比。
	// 版本切换在前端 filteredRows 本地完成。
	const params = {
		sku: form.sku || undefined,
		marketplace: form.marketplace || undefined,
		periodStart: form.periodRange && form.periodRange[0] ? form.periodRange[0] : undefined,
		periodEnd: form.periodRange && form.periodRange[1] ? form.periodRange[1] : undefined,
		limit: 2000
	};
	profitV2Api.query(params).then(res => {
		rows.value = res.data || [];
		// 全站默认规则：SKU 左侧图片（缺失只留占位，不补造）
		if (rows.value.length) enrichRowsWithImages(rows.value);
		// 默认选中最新版本（字典序最大，如 v2.0.0-p0-recalc > v2.0.0-p0-backfill）
		const all = versions.value;
		if (all.length && (!selectedVersion.value || !all.includes(selectedVersion.value))) {
			selectedVersion.value = all[0];
		}
	}).catch(e => {
		ElMessage.error('查询失败：' + (e.message || '未知错误'));
	}).finally(() => {
		loading.value = false;
	});
	// D2加权合计毛利率（权威版本，按站点+币种分组，剔除NEEDS_DATA）
	profitV2Api.aggregateMargin(selectedVersion.value || undefined).then(res => {
		aggregates.value = res.data || [];
	}).catch(() => { aggregates.value = []; });
}
function resetFilter() {
	form.sku = '';
	form.marketplace = '';
	form.periodRange = [];
	selectedVersion.value = '';
	loadData();
}
function dryRun() {
	profitV2Api.recalculate(true).then(res => {
		ElMessage.success('预演完成：扫描 ' + res.data.scanned + ' 行，不完整 ' + res.data.incomplete + ' 行（未写库）');
	}).catch(e => {
		ElMessage.error('预演失败：' + (e.message || '未知错误'));
	});
}
onMounted(() => { loadData(); });
</script>

<style scoped>
.main-sty { padding: 12px; }
.filter-bar { margin-bottom: 8px; }
.stat-bar { display: flex; align-items: center; gap: 16px; margin-bottom: 8px; font-size: 13px; }
.stat-bar .tip { color: #909399; flex: 1; }
.incomplete-tag { color: #e6a23c; background: #fdf6ec; padding: 2px 6px; border-radius: 3px; cursor: help; }
.profit-pos { color: #f56c6c; font-weight: 600; }
.profit-neg { color: #67c23a; font-weight: 600; }
.aggregate-bar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-bottom: 10px; padding: 8px 10px; background: #f4f4f5; border-radius: 4px; font-size: 13px; }
.aggregate-bar .agg-title { font-weight: 600; }
.aggregate-bar .agg-tag { font-size: 12px; }
.aggregate-bar .agg-meta { color: #909399; margin-left: 4px; }
</style>
