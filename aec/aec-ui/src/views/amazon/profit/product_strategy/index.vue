<template>
	<div class="main-sty">
		<el-form :inline="true" :model="form" size="small" class="filter-bar">
			<el-form-item label="SKU"><el-input v-model="form.sku" placeholder="SKU" clearable style="width:150px" /></el-form-item>
			<el-form-item label="库存状态">
				<el-select v-model="form.status" placeholder="全部" clearable style="width:140px">
					<el-option v-for="s in statuses" :key="s" :label="s" :value="s" />
				</el-select>
			</el-form-item>
			<el-form-item>
				<el-button type="primary" @click="loadData">查询</el-button>
				<el-button @click="dryRun">重算预演(不写库)</el-button>
			</el-form-item>
		</el-form>

		<div class="stat-bar">
			<span>共 <b>{{ total }}</b> 条</span>
			<span class="tip">库存健康按风险优先分档；NEEDS_DATA 表示数据不足不强行判断；严重积压为独立标记。</span>
		</div>

		<el-table :data="rows" border stripe size="small" v-loading="loading" height="calc(100vh - 240px)">
			<el-table-column prop="sku" label="SKU" width="140" fixed />
			<el-table-column prop="asin" label="ASIN" width="130" />
			<el-table-column prop="marketplaceid" label="站点" width="120" />
			<el-table-column prop="salesMonth" label="月销量" width="90" align="right" />
			<el-table-column prop="fbaAvailable" label="FBA可售" width="90" align="right" />
			<el-table-column prop="inboundConfirmed" label="确认在途" width="95" align="right" />
			<el-table-column label="覆盖月数" width="95" align="right">
				<template #default="{ row }">{{ num(row.coverMonths) }}</template>
			</el-table-column>
			<el-table-column label="供给月数" width="95" align="right">
				<template #default="{ row }">{{ num(row.supplyMonths) }}</template>
			</el-table-column>
			<el-table-column label="库存状态" width="110">
				<template #default="{ row }">
					<span :class="statusClass(row.healthStatus)">{{ row.healthStatus || '--' }}</span>
				</template>
			</el-table-column>
			<el-table-column label="风险" width="80" align="center">
				<template #default="{ row }">
					<el-tag v-if="row.riskLevel" :type="riskType(row.riskLevel)" size="small">P{{ row.riskLevel }}</el-tag>
					<span v-else>--</span>
				</template>
			</el-table-column>
			<el-table-column label="积压" width="70" align="center">
				<template #default="{ row }"><span v-if="row.overstockFlag" class="overstock">⚠</span><span v-else>--</span></template>
			</el-table-column>
			<el-table-column prop="calcVersion" label="版本" width="120" />
		</el-table>
	</div>
</template>

<script>
export default { name: "商品策略中心" };
</script>
<script setup>
import { ref, reactive, onMounted } from 'vue';
import { ElMessage } from 'element-plus';
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';

const form = reactive({ sku: '', status: '' });
const rows = ref([]);
const total = ref(0);
const loading = ref(false);
const statuses = ['马上断货', '库存不足', '库存合适', '库存冗余', 'NEEDS_DATA'];

function num(v) { return v === null || v === undefined ? '--' : Number(v).toFixed(2); }
function statusClass(s) {
	if (s === '马上断货') return 'st-out';
	if (s === '库存不足') return 'st-low';
	if (s === '库存冗余') return 'st-high';
	if (s === 'NEEDS_DATA') return 'st-need';
	return '';
}
function riskType(r) { return r <= 1 ? 'danger' : (r === 2 ? 'warning' : 'info'); }

function loadData() {
	loading.value = true;
	p1StrategyApi.queryHealth({ sku: form.sku || undefined, status: form.status || undefined, limit: 500 })
		.then(res => { rows.value = res.data || []; total.value = rows.value.length; })
		.catch(e => ElMessage.error('查询失败：' + (e.message || '未知错误')))
		.finally(() => { loading.value = false; });
}
function dryRun() {
	p1StrategyApi.recalculate(true).then(res => {
		const d = res.data || {};
		ElMessage.success(`预演完成：扫描 ${d.scanned} 行，需补数据 ${d.needsData}，严重积压 ${d.overstock}（未写库）`);
		loadData();
	}).catch(e => ElMessage.error('预演失败：' + (e.message || '未知错误')));
}
onMounted(() => { loadData(); });
</script>

<style scoped>
.main-sty { padding: 12px; }
.filter-bar { margin-bottom: 8px; }
.stat-bar { display: flex; align-items: center; gap: 16px; margin-bottom: 8px; font-size: 13px; }
.stat-bar .tip { color: #909399; flex: 1; }
.st-out { color: #f56c6c; font-weight: 600; }
.st-low { color: #e6a23c; font-weight: 600; }
.st-high { color: #409eff; }
.st-need { color: #909399; }
.overstock { color: #f56c6c; font-size: 16px; }
</style>
