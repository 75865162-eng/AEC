<template>
	<el-dialog v-model="visible" :title="'修改预览 - '+(task.taskName||'')" width="92%" top="3vh" destroy-on-close>
		<el-alert type="warning" :closable="false" style="margin-bottom:10px"
			title="确认后系统将通过 Amazon Ads API 执行修改并回读核验。异常行不可勾选；有效数据可部分提交。" />
		<!-- 6类筛选 -->
		<el-row :gutter="8" style="margin-bottom:10px">
			<el-col :span="4"><el-input size="small" v-model="filters.campaignName" placeholder="按广告活动筛选" clearable @change="load" /></el-col>
			<el-col :span="3"><el-select v-model="filters.entityType" placeholder="修改类型" clearable @change="load">
				<el-option label="广告活动" value="CAMPAIGN" /><el-option label="广告组" value="ADGROUP" /><el-option label="关键词" value="KEYWORD" />
			</el-select></el-col>
			<el-col :span="3"><el-select v-model="filters.fileName" placeholder="按文件筛选" clearable @change="load">
				<el-option v-for="f in fileOptions" :key="f" :label="f" :value="f" />
			</el-select></el-col>
			<el-col :span="3"><el-select v-model="filters.errorType" placeholder="异常类型" clearable @change="load">
				<el-option label="未找到对象" value="NOT_FOUND" /><el-option label="重名歧义" value="AMBIGUOUS" />
				<el-option label="字段非法" value="INVALID_FIELD" /><el-option label="值非法" value="INVALID_VALUE" />
			</el-select></el-col>
			<el-col :span="3"><el-select v-model="filters.validStatus" placeholder="校验状态" clearable @change="load">
				<el-option label="有效" value="VALID" /><el-option label="异常" value="INVALID" />
			</el-select></el-col>
			<el-col :span="8">
				<el-space>
					<el-button link type="primary" @click="selectAllValid">全选有效行</el-button>
					<el-button link @click="clearSelection">清空勾选</el-button>
					<el-button link @click="exportReport('all')">导出预览</el-button>
				</el-space>
			</el-col>
		</el-row>

		<el-table :data="rows" v-loading="loading" border size="small" height="52vh" ref="tableRef">
			<el-table-column width="46">
				<template #default="s">
					<el-checkbox v-model="s.row.selected" :disabled="!canSelect(s.row)" @change="onCheck(s.row)" />
				</template>
			</el-table-column>
			<el-table-column label="文件/Sheet/行" width="150" show-overflow-tooltip>
				<template #default="s">{{ s.row.fileName }} / {{ s.row.sheetName }} / {{ s.row.rowNo }}</template>
			</el-table-column>
			<el-table-column prop="profileid" label="广告账户" width="110" />
			<el-table-column prop="campaignName" label="广告活动" width="140" show-overflow-tooltip />
			<el-table-column prop="adgroupName" label="广告组" width="130" show-overflow-tooltip />
			<el-table-column prop="keywordText" label="关键词/投放" width="130" show-overflow-tooltip />
			<el-table-column prop="entityType" label="对象类型" width="90" />
			<el-table-column label="当前状态→目标" width="110">
				<template #default="s">{{ s.row.stateBefore||'-' }} → {{ s.row.stateTarget||'-' }}</template>
			</el-table-column>
			<el-table-column label="当前竞价→目标" width="120">
				<template #default="s">{{ s.row.bidBefore??'-' }} → {{ s.row.bidTarget??'-' }}</template>
			</el-table-column>
			<el-table-column label="当前预算→目标" width="120">
				<template #default="s">{{ s.row.budgetBefore??'-' }} → {{ s.row.budgetTarget??'-' }}</template>
			</el-table-column>
			<el-table-column label="默认竞价→目标" width="120">
				<template #default="s">{{ s.row.defaultbidBefore??'-' }} → {{ s.row.defaultbidTarget??'-' }}</template>
			</el-table-column>
			<el-table-column label="匹配" width="90">
				<template #default="s"><el-tag size="small" :type="matchTag(s.row.matchStatus)">{{ s.row.matchStatus }}</el-tag></template>
			</el-table-column>
			<el-table-column label="校验" width="90">
				<template #default="s"><el-tag size="small" :type="s.row.validStatus==='VALID'?'success':'danger'">{{ s.row.validStatus }}</el-tag></template>
			</el-table-column>
			<el-table-column label="修改内容" width="100">
				<template #default="s">
					<el-button v-if="s.row.validStatus==='INVALID'" link type="warning" @click="openRevalidate(s.row)">改值重校</el-button>
					<span v-else>{{ s.row.targetField }}</span>
				</template>
			</el-table-column>
			<el-table-column label="执行/核验" width="120">
				<template #default="s">{{ s.row.execStatus||'-' }} / {{ s.row.verifyStatus||'-' }}</template>
			</el-table-column>
			<el-table-column label="原因" min-width="160" show-overflow-tooltip>
				<template #default="s">{{ s.row.execMsg }}</template>
			</el-table-column>
		</el-table>

		<template #footer>
			<span class="font-extraSmall" style="float:left">已勾选 {{ selectedCount }} 条（异常行自动排除）</span>
			<el-button @click="visible=false">关闭</el-button>
			<el-button type="primary" :loading="executing" @click="doConfirm">确认执行</el-button>
		</template>

		<!-- 改值重校验弹窗 -->
		<el-dialog v-model="revalVisible" title="修改目标值并重新校验" width="420px" append-to-body destroy-on-close>
			<el-form label-width="100px">
				<el-form-item label="字段">
					<el-select v-model="reval.field" style="width:100%">
						<el-option label="状态(启用/暂停)" value="state" />
						<el-option label="竞价" value="bid" />
						<el-option label="预算" value="budget" />
						<el-option label="默认竞价" value="defaultbid" />
					</el-select>
				</el-form-item>
				<el-form-item label="目标值"><el-input v-model="reval.value" /></el-form-item>
			</el-form>
			<template #footer>
				<el-button @click="revalVisible=false">取消</el-button>
				<el-button type="primary" @click="submitRevalidate">重新校验</el-button>
			</template>
		</el-dialog>
	</el-dialog>
</template>
<script setup>
	import { ref, reactive, computed } from 'vue';
	import { ElMessage, ElMessageBox } from 'element-plus';
	import { saveAs } from 'file-saver';
	import advBatchApi from '@/api/amazon/advertisement/operation/advBatchApi.js';

	const visible = ref(false);
	const loading = ref(false);
	const executing = ref(false);
	const task = ref({});
	const rows = ref([]);
	const filters = reactive({ campaignName:'', entityType:'', fileName:'', errorType:'', validStatus:'' });
	const fileOptions = ref([]);
	const tableRef = ref();
	const revalVisible = ref(false);
	const reval = reactive({ field:'state', value:'', itemId:null });
	const emit = defineEmits(['executed']);

	function show(t) {
		task.value = t || {};
		visible.value = true;
		resetFilters();
		load();
	}
	function resetFilters() {
		filters.campaignName=''; filters.entityType=''; filters.fileName=''; filters.errorType=''; filters.validStatus='';
	}
	function load() {
		loading.value = true;
		advBatchApi.preview(task.value.id, {...filters}).then(res => {
			rows.value = res.data || [];
			fileOptions.value = Array.from(new Set(rows.value.map(r=>r.fileName).filter(Boolean)));
		}).finally(() => loading.value = false);
	}

	function canSelect(row) {
		return row.validStatus === 'VALID' && row.matchStatus === 'MATCHED' && row.execStatus !== 'SUCCESS';
	}
	function onCheck(row) {
		if (!canSelect(row)) row.selected = false;
		advBatchApi.select(task.value.id, [{itemId:row.id, selected:row.selected}]);
	}
	const selectedCount = computed(() => (rows.value||[]).filter(r=>r.selected && canSelect(r)).length);

	function selectAllValid() {
		const sel = [];
		rows.value.forEach(r => { if (canSelect(r)) { r.selected = true; sel.push({itemId:r.id, selected:true}); } });
		if (sel.length) advBatchApi.select(task.value.id, sel);
	}
	function clearSelection() {
		const sel = [];
		rows.value.forEach(r => { r.selected = false; sel.push({itemId:r.id, selected:false}); });
		if (sel.length) advBatchApi.select(task.value.id, sel);
	}

	function openRevalidate(row) {
		reval.itemId = row.id;
		reval.field = row.targetField || 'state';
		reval.value = row.targetValue || '';
		revalVisible.value = true;
	}
	function submitRevalidate() {
		advBatchApi.revalidate(task.value.id, reval.itemId, {targetField:reval.field, targetValue:reval.value}).then(res => {
			ElMessage.success('已重新校验');
			revalVisible.value = false;
			load();
		});
	}

	function doConfirm() {
		if (selectedCount.value === 0) { ElMessage.warning('请先勾选有效行'); return; }
		ElMessageBox.confirm(
			`确认将勾选的 ${selectedCount.value} 条修改提交到 Amazon Ads API？执行后将回读核验。`,
			'二次确认', {type:'warning', confirmButtonText:'确认执行', cancelButtonText:'再想想'}
		).then(() => {
			executing.value = true;
			advBatchApi.confirm(task.value.id).then(res => {
				ElMessage.success(`执行完成：成功 ${res.data.success}，失败 ${res.data.failed}，核验 ${res.data.verifyStatus||''}`);
				load();
				emit('executed');
			}).finally(() => executing.value = false);
		});
	}

	function exportReport(type) {
		advBatchApi.exportReport(task.value.id, type).then(blob => {
			saveAs(blob, `批量调整_${type}.xlsx`);
		});
	}

	function matchTag(s) { return {MATCHED:'success',NOT_FOUND:'danger',AMBIGUOUS:'warning',PENDING:'info'}[s] || 'info'; }

	defineExpose({ show });
</script>
