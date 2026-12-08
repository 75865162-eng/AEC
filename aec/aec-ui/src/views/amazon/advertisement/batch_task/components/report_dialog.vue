<template>
	<el-dialog v-model="visible" :title="'执行报告 - '+(task.taskName||'')" width="90%" top="4vh" destroy-on-close>
		<el-row :gutter="12" style="margin-bottom:12px">
			<el-col :span="3"><el-statistic title="总修改" :value="report.total||0" /></el-col>
			<el-col :span="3"><el-statistic title="执行成功" :value="report.success||0" /></el-col>
			<el-col :span="3"><el-statistic title="执行失败" :value="report.failed||0" /></el-col>
			<el-col :span="3"><el-statistic title="核验通过" :value="report.verified||0" /></el-col>
			<el-col :span="3"><el-statistic title="值不一致" :value="report.mismatch||0" /></el-col>
			<el-col :span="3"><el-statistic title="待核验" :value="report.pending||0" /></el-col>
			<el-col :span="3"><el-statistic title="活动/组/词" :value="(report.campaigns||0)+'/'+(report.adgroups||0)+'/'+(report.keywords||0)" /></el-col>
		</el-row>
		<el-row style="margin-bottom:10px">
			<el-space>
				<el-button link type="primary" @click="exp('all')">导出全部</el-button>
				<el-button link type="success" @click="exp('success')">导出成功明细</el-button>
				<el-button link type="danger" @click="exp('failed')">导出失败明细</el-button>
				<el-button link type="warning" @click="exp('pending')">导出待核验明细</el-button>
			</el-space>
		</el-row>
		<el-table :data="report.items||[]" border size="small" height="56vh">
			<el-table-column label="文件/Sheet/行" width="150" show-overflow-tooltip>
				<template #default="s">{{ s.row.fileName }} / {{ s.row.sheetName }} / {{ s.row.rowNo }}</template>
			</el-table-column>
			<el-table-column prop="campaignName" label="广告活动" width="140" show-overflow-tooltip />
			<el-table-column prop="adgroupName" label="广告组" width="130" show-overflow-tooltip />
			<el-table-column prop="keywordText" label="关键词" width="130" show-overflow-tooltip />
			<el-table-column prop="entityType" label="对象" width="90" />
			<el-table-column label="修改前→后" min-width="180">
				<template #default="s">
					<template v-if="s.row.targetField==='state'">{{ s.row.stateBefore }} → {{ s.row.stateTarget }}</template>
					<template v-else-if="s.row.targetField==='bid'">{{ s.row.bidBefore }} → {{ s.row.bidTarget }}</template>
					<template v-else-if="s.row.targetField==='budget'">{{ s.row.budgetBefore }} → {{ s.row.budgetTarget }}</template>
					<template v-else-if="s.row.targetField==='defaultbid'">{{ s.row.defaultbidBefore }} → {{ s.row.defaultbidTarget }}</template>
					<template v-else>{{ s.row.targetField }}</template>
				</template>
			</el-table-column>
			<el-table-column prop="execStatus" label="执行" width="90">
				<template #default="s"><el-tag size="small" :type="s.row.execStatus==='SUCCESS'?'success':'danger'">{{ s.row.execStatus }}</el-tag></template>
			</el-table-column>
			<el-table-column prop="verifyStatus" label="核验" width="120">
				<template #default="s"><el-tag size="small" :type="verifyTag(s.row.verifyStatus)">{{ s.row.verifyStatus }}</el-tag></template>
			</el-table-column>
			<el-table-column prop="execMsg" label="API返回/原因" min-width="180" show-overflow-tooltip />
		</el-table>
		<template #footer><el-button @click="visible=false">关闭</el-button></template>
	</el-dialog>
</template>
<script setup>
	import { ref } from 'vue';
	import { saveAs } from 'file-saver';
	import advBatchApi from '@/api/amazon/advertisement/operation/advBatchApi.js';

	const visible = ref(false);
	const task = ref({});
	const report = ref({});

	function show(t) {
		task.value = t || {};
		visible.value = true;
		advBatchApi.report(t.id).then(res => { report.value = res.data || {}; });
	}
	function exp(type) {
		advBatchApi.exportReport(task.value.id, type).then(blob => {
			saveAs(blob, `批量调整报告_${type}.xlsx`);
		});
	}
	function verifyTag(v) {
		return {VERIFIED:'success',FAILED:'danger',VERIFY_MISMATCH:'warning',VERIFY_PENDING:'info',UNKNOWN:'info'}[v] || 'info';
	}
	defineExpose({ show });
</script>
