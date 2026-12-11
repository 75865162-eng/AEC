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
			<el-form-item>
				<el-button type="primary" @click="loadData">查询</el-button>
				<el-button @click="resetFilter">重置</el-button>
			</el-form-item>
		</el-form>

		<div class="stat-bar">
			<span>共 <b>{{ total }}</b> 条</span>
			<span class="tip">口径：毛利润与毛利率同一次计算产出；数据不完整的行以黄色标注，毛利率 "--" 表示收入为0不参与计算。</span>
			<el-button size="small" @click="dryRun">重算预演(不写库)</el-button>
		</div>

		<el-table :data="rows" border stripe size="small" v-loading="loading" height="calc(100vh - 250px)">
			<el-table-column prop="sku" label="SKU" width="140" fixed />
			<el-table-column prop="marketplace" label="站点" width="120" />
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
import { ref, reactive, onMounted } from 'vue';
import { ElMessage } from 'element-plus';
import profitV2Api from '@/api/amazon/profit/profitV2Api';

const form = reactive({ sku: '', marketplace: '', periodRange: [] });
const rows = ref([]);
const total = ref(0);
const loading = ref(false);
const marketplaces = ref(['Amazon.com', 'Amazon.ca', 'Amazon.com.mx']);

function formatDate(v) {
	if (!v) return '--';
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
	const params = {
		sku: form.sku || undefined,
		marketplace: form.marketplace || undefined,
		periodStart: form.periodRange && form.periodRange[0] ? form.periodRange[0] : undefined,
		periodEnd: form.periodRange && form.periodRange[1] ? form.periodRange[1] : undefined,
		limit: 500
	};
	profitV2Api.query(params).then(res => {
		rows.value = res.data || [];
		total.value = rows.value.length;
	}).catch(e => {
		ElMessage.error('查询失败：' + (e.message || '未知错误'));
	}).finally(() => {
		loading.value = false;
	});
}
function resetFilter() {
	form.sku = '';
	form.marketplace = '';
	form.periodRange = [];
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
</style>
