<template>
	<div v-loading="loading">
		<div style="margin-bottom:10px">
			<el-select v-model="statusFilter" clearable placeholder="计划状态" style="width:160px" @change="loadPlans">
				<el-option v-for="s in statuses" :key="s" :label="s" :value="s" />
			</el-select>
		</div>
		<el-table :data="plans" border size="small" v-if="!currentPlan">
			<el-table-column prop="plan_no" label="计划单号" width="160" />
			<el-table-column prop="status" label="状态" width="110">
				<template #default="s"><el-tag size="small">{{ s.row.status }}</el-tag></template>
			</el-table-column>
			<el-table-column prop="total_suggest_qty" label="建议总量" width="90" align="right" />
			<el-table-column prop="total_plan_qty" label="计划总量" width="90" align="right" />
			<el-table-column prop="purchase_form_id" label="采购单ID" width="100" />
			<el-table-column prop="creator" label="创建人" width="90" />
			<el-table-column prop="createdate" label="创建时间" width="150" />
			<el-table-column label="操作" width="150" fixed="right">
				<template #default="s">
					<el-button link type="primary" @click="openPlan(s.row)">详情</el-button>
					<el-button link type="danger" @click="cancel(s.row)" v-if="!['已完成','已取消'].includes(s.row.status)">取消</el-button>
				</template>
			</el-table-column>
		</el-table>

		<template v-if="currentPlan">
			<el-button link @click="currentPlan = null">← 返回列表</el-button>
			<el-descriptions :column="3" border size="small" style="margin-top:10px">
				<el-descriptions-item label="计划单号">{{ currentPlan.plan_no }}</el-descriptions-item>
				<el-descriptions-item label="状态">{{ currentPlan.status }}</el-descriptions-item>
				<el-descriptions-item label="采购单ID">{{ currentPlan.purchase_form_id || '未关联' }}</el-descriptions-item>
			</el-descriptions>
			<el-table :data="currentPlan.items || []" border size="small" style="margin-top:10px">
<!-- aec-sku-imgcol -->
				<el-table-column label="图片" width="60" align="center">
				  <template #default="scope"><SkuThumb :row="scope.row" /></template>
				</el-table-column>
				<el-table-column prop="msku" label="SKU" width="120" />
				<el-table-column prop="suggest_qty" label="建议量" width="80" align="right" />
				<el-table-column label="计划量" width="110" align="right">
					<template #default="s">
						<el-input-number v-model="s.row.plan_qty" :min="0" size="small" @change="markDirty(s.row)" />
					</template>
				</el-table-column>
				<el-table-column label="渠道" width="130">
					<template #default="s">
						<el-select v-model="s.row.route_type" size="small" @change="markDirty(s.row)">
							<el-option label="国内直发FBA" :value="1" /><el-option label="海外仓中转" :value="2" />
						</el-select>
					</template>
				</el-table-column>
				<el-table-column prop="plan_ship_date" label="发货日" width="120" />
				<el-table-column prop="plan_arrive_date" label="到货日" width="120" />
				<el-table-column prop="status" label="状态" width="90" />
				<el-table-column label="操作" width="90" fixed="right">
					<template #default="s"><el-button link type="primary" @click="saveItem(s.row)">保存</el-button></template>
				</el-table-column>
			</el-table>
			<div style="margin-top:12px; display:flex; gap:8px">
				<el-input v-model="purchaseFormId" placeholder="ERP采购单ID(在ERP建单后填入)" style="width:240px" />
				<el-button type="primary" @click="linkPurchase">关联采购单</el-button>
			</div>
			<el-alert :closable="false" type="info" style="margin-top:10px"
				title="对接说明：补货计划不含供应商/采购价，请在现有ERP采购流程中补全并生成采购单后，回填采购单ID。" />
		</template>

		<el-divider content-position="left">操作日志</el-divider>
		<el-table :data="logs" border size="small">
			<el-table-column prop="opttime" label="时间" width="150" />
			<el-table-column prop="action" label="操作" width="150" />
<!-- aec-sku-imgcol -->
			<el-table-column label="图片" width="60" align="center">
			  <template #default="scope"><SkuThumb :row="scope.row" /></template>
			</el-table-column>
			<el-table-column prop="msku" label="SKU" width="120" />
			<el-table-column prop="after_value" label="变更后" />
			<el-table-column prop="reason" label="原因" />
			<el-table-column prop="operator_name" label="操作人" width="100" />
		</el-table>
	</div>
</template>

<script setup>
	import { ref, reactive, onMounted } from 'vue';
	import { ElMessage, ElMessageBox } from 'element-plus';
	import replenishApi from '@/api/amazon/sales/replenishApi.js';

	const loading = ref(false);
	const plans = ref([]);
	const currentPlan = ref(null);
	const statusFilter = ref('');
	const purchaseFormId = ref('');
	const logs = ref([]);
	const statuses = ['待处理','已加入计划','待采购','采购中','待发货','运输中','部分到货','已完成','已取消'];
	const dirtyMap = reactive({});

	function loadPlans() {
		loading.value = true;
		replenishApi.planList(statusFilter.value || undefined).then(res => { plans.value = res.data || []; }).finally(() => loading.value = false);
	}
	function loadLogs() { replenishApi.logs().then(res => { logs.value = res.data || []; }); }
	function openPlan(row) {
		replenishApi.planDetail(row.id).then(res => { currentPlan.value = res.data || {}; });
	}
	function markDirty(row) { dirtyMap[row.id] = row.adjust_reason || ''; }
	function saveItem(row) {
		ElMessageBox.prompt('调整原因(可选)', '保存调整', { inputPlaceholder: '如：按供应商最小包装调整' })
			.then(({ value }) => replenishApi.planAdjust({
				itemId: row.id, planQty: row.plan_qty, routeType: row.route_type,
				channel: row.channel, shipDate: row.plan_ship_date, arriveDate: row.plan_arrive_date, reason: value || '',
			})).then(() => { ElMessage.success('已保存'); openPlan(currentPlan.value); loadLogs(); })
			.catch(() => {});
	}
	function linkPurchase() {
		if (!purchaseFormId.value) { ElMessage.warning('请填写采购单ID'); return; }
		replenishApi.linkPurchase(currentPlan.value.id, purchaseFormId.value).then(() => {
			ElMessage.success('已关联采购单'); openPlan(currentPlan.value); loadPlans(); loadLogs();
		});
	}
	function cancel(row) {
		ElMessageBox.confirm('确认取消该补货计划？取消后建议将恢复为待处理。', '提示', { type: 'warning' })
			.then(() => replenishApi.cancelPlan(row.id)).then(() => { ElMessage.success('已取消'); loadPlans(); loadLogs(); })
			.catch(() => {});
	}
	onMounted(() => { loadPlans(); loadLogs(); });
</script>

<style scoped>
</style>
