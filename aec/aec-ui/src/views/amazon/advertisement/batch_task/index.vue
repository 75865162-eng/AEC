<template>
	<div class="main-sty">
		<div class="con-header">
			<el-row>
				<el-space>
					<el-button type="primary" @click="openCreate">
						<el-icon><Plus /></el-icon>新建批量调整任务
					</el-button>
					<el-select v-model="query.status" clearable placeholder="任务状态" style="width:150px" @change="loadData">
						<el-option label="预览中" value="PREVIEW" />
						<el-option label="执行中" value="RUNNING" />
						<el-option label="已完成" value="DONE" />
						<el-option label="部分成功" value="PARTIAL" />
						<el-option label="已取消" value="CANCELLED" />
					</el-select>
					<el-button @click="loadData">刷新</el-button>
					<el-button link type="primary" @click="downloadTemplate">下载Excel模板</el-button>
				</el-space>
			</el-row>
		</div>
		<el-row>
			<el-table :data="tableData" v-loading="loading" border style="width:100%" size="small">
				<el-table-column prop="taskName" label="任务名称" min-width="140" show-overflow-tooltip />
				<el-table-column prop="uploader" label="上传人" width="100" />
				<el-table-column prop="uploadTime" label="上传时间" width="150">
					<template #default="s">{{ fmtTime(s.row.uploadTime) }}</template>
				</el-table-column>
				<el-table-column prop="fileCount" label="文件数" width="70" />
				<el-table-column prop="totalRows" label="总行" width="70" />
				<el-table-column prop="validRows" label="有效" width="70" />
				<el-table-column prop="errorRows" label="异常" width="70">
					<template #default="s"><span :class="s.row.errorRows>0?'text-red':''">{{ s.row.errorRows }}</span></template>
				</el-table-column>
				<el-table-column prop="successRows" label="成功" width="70" />
				<el-table-column prop="failedRows" label="失败" width="70" />
				<el-table-column prop="verifyStatus" label="核验" width="120">
					<template #default="s"><el-tag size="small" :type="verifyTag(s.row.verifyStatus)">{{ verifyLabel(s.row.verifyStatus) }}</el-tag></template>
				</el-table-column>
				<el-table-column prop="taskStatus" label="任务状态" width="100">
					<template #default="s"><el-tag size="small">{{ statusLabel(s.row.taskStatus) }}</el-tag></template>
				</el-table-column>
				<el-table-column label="操作" width="300" fixed="right">
					<template #default="s">
						<el-button link type="primary" @click="openPreview(s.row)">预览/执行</el-button>
						<el-button link type="primary" @click="openReport(s.row)">报告</el-button>
						<el-button link type="warning" v-if="s.row.failedRows>0" @click="retry(s.row)">重跑失败</el-button>
						<el-button link type="danger" v-if="['PREVIEW','PARTIAL'].includes(s.row.taskStatus)" @click="cancelTask(s.row)">取消</el-button>
					</template>
				</el-table-column>
			</el-table>
		</el-row>

		<!-- 新建任务弹窗 -->
		<el-dialog v-model="createVisible" title="新建批量调整任务" width="640px" destroy-on-close>
			<el-alert type="info" :closable="false" style="margin-bottom:12px"
				title="上传 Excel(xlsx/xls/csv) 或 ZIP；可多选、可上传整个文件夹；上传后仅解析预览，不会写入亚马逊。" />
			<el-form label-width="90px">
				<el-form-item label="任务名称"><el-input v-model="form.taskName" placeholder="如：12月批量暂停" /></el-form-item>
				<el-form-item label="广告账户"><el-input v-model="form.profileid" placeholder="ProfileID（表内未填时兜底）" /></el-form-item>
				<el-form-item label="站点"><el-input v-model="form.marketplace" placeholder="如 US / UK（可选）" /></el-form-item>
				<el-form-item label="广告类型"><el-select v-model="form.campaignType" style="width:160px"><el-option label="Sponsored Products (SP)" value="sp" /></el-select></el-form-item>
				<el-form-item label="文件">
					<input type="file" ref="fileInput" multiple webkitdirectory directory
						v-show="false" @change="onFolderPick" />
					<input type="file" ref="filePlain" multiple accept=".xlsx,.xls,.csv,.zip"
						v-show="false" @change="onFilePick" />
					<el-space>
						<el-button @click="$refs.filePlain.click()">选择文件</el-button>
						<el-button @click="$refs.fileInput.click()">选择文件夹</el-button>
					</el-space>
					<div v-if="pickedFiles.length" class="font-extraSmall" style="margin-top:6px">
						已选 {{ pickedFiles.length }} 个文件：{{ pickedFiles.slice(0,5).map(f=>f.name).join('、') }}{{ pickedFiles.length>5?' …':'' }}
					</div>
				</el-form-item>
			</el-form>
			<template #footer>
				<el-button @click="createVisible=false">取消</el-button>
				<el-button type="primary" :loading="creating" @click="submitCreate">上传并解析</el-button>
			</template>
		</el-dialog>

		<preview-dialog ref="previewRef" @executed="loadData" />
		<report-dialog ref="reportRef" />
	</div>
</template>
<script setup>
	import { ref, reactive, onMounted } from 'vue';
	import { Plus } from '@element-plus/icons-vue';
	import { ElMessage, ElMessageBox } from 'element-plus';
	import { saveAs } from 'file-saver';
	import advBatchApi from '@/api/amazon/advertisement/operation/advBatchApi.js';
	import PreviewDialog from './components/preview_dialog.vue';
	import ReportDialog from './components/report_dialog.vue';

	const loading = ref(false);
	const tableData = ref([]);
	const query = reactive({ status: '' });
	const createVisible = ref(false);
	const creating = ref(false);
	const form = reactive({ taskName: '', profileid: '', marketplace: '', campaignType: 'sp' });
	const pickedFiles = ref([]);
	const previewRef = ref();
	const reportRef = ref();

	onMounted(loadData);

	function loadData() {
		loading.value = true;
		advBatchApi.listTasks({ status: query.status }).then(res => {
			tableData.value = res.data || [];
		}).finally(() => loading.value = false);
	}

	function openCreate() {
		form.taskName = ''; form.profileid = ''; form.marketplace = ''; form.campaignType = 'sp';
		pickedFiles.value = [];
		createVisible.value = true;
	}
	function onFilePick(e) { pickedFiles.value = Array.from(e.target.files || []); }
	function onFolderPick(e) { pickedFiles.value = Array.from(e.target.files || []); }

	function submitCreate() {
		if (!pickedFiles.value.length) { ElMessage.warning('请先选择文件'); return; }
		const fd = new FormData();
		fd.append('taskName', form.taskName || '批量调整任务');
		fd.append('profileid', form.profileid || '');
		fd.append('marketplace', form.marketplace || '');
		fd.append('campaignType', form.campaignType);
		pickedFiles.value.forEach(f => fd.append('files', f));
		creating.value = true;
		advBatchApi.createTask(fd).then(res => {
			ElMessage.success(`已解析 ${res.data.totalRows} 行，有效 ${res.data.validRows}，异常 ${res.data.errorRows}`);
			createVisible.value = false;
			loadData();
			openPreview(res.data);
		}).finally(() => creating.value = false);
	}

	function openPreview(row) { previewRef.value.show(row); }
	function openReport(row) { reportRef.value.show(row); }

	function retry(row) {
		ElMessageBox.confirm('将重置失败项供重新执行，确认？', '提示', {type:'warning'}).then(() => {
			advBatchApi.retry(row.id).then(res => {
				ElMessage.success(`已重置 ${res.data.reset} 条失败项`);
				loadData();
			});
		});
	}
	function cancelTask(row) {
		ElMessageBox.confirm('确认取消该任务？', '提示', {type:'warning'}).then(() => {
			advBatchApi.cancel(row.id).then(() => { ElMessage.success('已取消'); loadData(); });
		});
	}

	function downloadTemplate() {
		advBatchApi.downloadTemplate().then(blob => {
			saveAs(blob, '广告批量调整模板.xlsx');
		});
	}

	function fmtTime(t) { return t ? String(t).replace('T',' ').substring(0,19) : ''; }
	function statusLabel(s) { return {PREVIEW:'预览中',RUNNING:'执行中',DONE:'已完成',PARTIAL:'部分成功',CANCELLED:'已取消'}[s] || s; }
	function verifyLabel(v) { return {VERIFIED:'核验通过',FAILED:'执行失败',VERIFY_PENDING:'待核验',VERIFY_MISMATCH:'值不一致',UNKNOWN:'未知'}[v] || v; }
	function verifyTag(v) { return {VERIFIED:'success',FAILED:'danger',VERIFY_MISMATCH:'warning',VERIFY_PENDING:'info'}[v] || 'info'; }
</script>
<style scoped>
.text-red { color: #f56c6c; }
</style>
