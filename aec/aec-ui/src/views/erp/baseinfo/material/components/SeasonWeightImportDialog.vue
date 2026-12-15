<template>
	<el-dialog v-model="visible" title="淡旺季权重导入（AI 提案 / Excel）" width="960px"
		:close-on-click-modal="false" append-to-body destroy-on-close>
		<div class="swi">
			<el-alert type="info" :closable="false" show-icon style="margin-bottom:10px">
				<template #title>
					淡旺季权重是补货计划的唯一事实源（product_seasonality_weights）。AI 生成的提案可直接粘贴 JSON，
					或上传 Excel。逐行校验 10~100（留空=NEEDS_DATA 不臆造），幂等导入并留变化历史。
					人工保存（MANUAL）的行默认跳过，不被 AI 覆盖。
				</template>
			</el-alert>

			<el-tabs v-model="tab" class="swi-tabs">
				<el-tab-pane label="粘贴 AI 提案 JSON" name="json">
					<div class="swi-row">
						<el-input v-model="jsonText" type="textarea" :rows="9"
							placeholder='支持数组或 {"rows":[...]}。每行: {"sku":"B0XXXXXXX","asin":"...","marketplaceid":"ATVPDKIKX0DER","w1":100,...,"w12":40,"reason":"旺季推理","confidence":"HIGH","source":"AGENT_PROPOSAL"}'
							style="font-family:monospace;font-size:12px" />
					</div>
					<div class="swi-row swi-actions">
						<el-button size="small" @click="fillDemo">填入示例</el-button>
						<el-button size="small" type="primary" :disabled="!jsonText.trim()" @click="parseJson">解析为预览</el-button>
						<span class="swi-hint">SKU 即 ASIN，与本地产品/补货口径一致；marketplaceid 留空按空串幂等。</span>
					</div>
				</el-tab-pane>
				<el-tab-pane label="上传 Excel" name="excel">
					<div class="swi-row swi-actions">
						<el-upload :auto-upload="false" :show-file-list="false" accept=".xlsx,.xls,.csv" :on-change="onExcel">
							<el-button size="small" type="primary">选择 Excel/CSV</el-button>
						</el-upload>
						<el-button size="small" @click="downloadTemplate">下载导入模板</el-button>
						<span class="swi-hint">列：sku / asin / marketplaceid / w1..w12 / reason / confidence / source。空单元格=NEEDS_DATA。</span>
					</div>
				</el-tab-pane>
				<el-tab-pane label="权重历史" name="history">
					<div class="swi-row swi-actions">
						<el-input v-model="historySku" size="small" placeholder="按 SKU 过滤（可选）" style="width:220px" clearable />
						<el-button size="small" @click="loadHistory">查询历史</el-button>
						<span class="swi-hint">审计每次变更的旧值/新值/来源/原因；最近 50 条。</span>
					</div>
					<el-table :data="historyRows" border stripe size="small" height="320" style="margin-top:8px" v-loading="histLoading">
						<el-table-column prop="sku" label="SKU" width="140" />
						<el-table-column prop="marketplaceid" label="站点" width="130" />
						<el-table-column label="旧→新（1~12月）" min-width="220">
							<template #default="s">{{ fmtWeights(s.row.old_weights) }} → {{ fmtWeights(s.row.new_weights) }}</template>
						</el-table-column>
						<el-table-column label="来源" width="150">
							<template #default="s">{{ s.row.old_source }} → {{ s.row.new_source }}</template>
						</el-table-column>
						<el-table-column prop="change_reason" label="原因" min-width="160" show-overflow-tooltip />
						<el-table-column prop="change_time" label="时间" width="160" />
						<el-table-column label="操作" width="80" fixed="right">
							<template #default="s">
								<el-button size="mini" type="text" :disabled="!s.row.old_weights || s.row.old_weights==='null'"
									@click="doRestore(s.row)">回滚</el-button>
							</template>
						</el-table-column>
					</el-table>
				</el-tab-pane>
			</el-tabs>

			<div v-if="preview.length" class="swi-preview">
				<div class="swi-preview-head">
					<span>已解析 {{ preview.length }} 行，确认后逐行落库。</span>
					<el-checkbox v-model="skipLocked" size="small">跳过人工锁定行（MANUAL 不覆盖）</el-checkbox>
				</div>
				<el-table :data="preview" border stripe size="small" height="300">
					<el-table-column prop="row" label="行" width="48" />
					<el-table-column prop="sku" label="SKU" width="140" />
					<el-table-column prop="marketplaceid" label="站点" width="120" />
					<el-table-column v-for="m in 12" :key="m" :label="m + '月'" width="56" align="center">
						<template #default="s">{{ s.row['w' + m] == null ? '—' : s.row['w' + m] }}</template>
					</el-table-column>
					<el-table-column prop="confidence" label="置信" width="70" align="center" />
					<el-table-column prop="reason" label="推理依据" min-width="140" show-overflow-tooltip />
					<el-table-column label="校验" width="150" fixed="right">
						<template #default="s"><span :class="s.row._valid ? 'ok' : 'bad'">{{ s.row._valid ? '通过' : s.row._err }}</span></template>
					</el-table-column>
				</el-table>
			</div>

			<div v-if="result" class="swi-result">
				<el-alert :title="`导入完成：共 ${result.total} 行，成功 ${result.success}，失败 ${result.failed}，跳过(人工锁定) ${result.skipped || 0}`"
					:type="result.failed > 0 ? 'warning' : 'success'" :closable="false" show-icon />
				<el-table v-if="failRows.length" :data="failRows" border size="small" height="160" style="margin-top:8px">
					<el-table-column prop="row" label="行" width="50" />
					<el-table-column prop="sku" label="SKU" width="140" />
					<el-table-column prop="reason" label="失败原因" min-width="260" />
				</el-table>
			</div>
		</div>

		<template #footer>
			<el-button @click="visible = false">关闭</el-button>
			<el-button type="primary" :disabled="!validCount" :loading="importing" @click="doImport">
				确认导入 {{ validCount }} 行
			</el-button>
			<el-button type="warning" :disabled="!result || !result.success" :loading="recalculating" @click="doRecalc">
				触发补货重算
			</el-button>
		</template>
	</el-dialog>
</template>

<script setup>
import { ref, computed } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import * as XLSX from 'xlsx';
import { saveAs } from 'file-saver';
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';

// 由页面通过 ref 调用 open() 打开；useTemplateRef 兼容性用 defineExpose
const visible = ref(false);
const tab = ref('json');
const jsonText = ref('');
const preview = ref([]);
const result = ref(null);
const importing = ref(false);
const recalculating = ref(false);
const skipLocked = ref(true);
const historySku = ref('');
const historyRows = ref([]);
const histLoading = ref(false);

const validCount = computed(() => preview.value.filter(r => r._valid).length);
const failRows = computed(() => (result.value?.details || []).filter(d => !d.ok));

const MONTHS = Array.from({ length: 12 }, (_, i) => 'w' + (i + 1));

function open() {
	visible.value = true;
	preview.value = []; result.value = null;
}
function close() { visible.value = false; }
defineExpose({ open, close });

function validWeight(v) {
	if (v == null || v === '') return true; // 空=NEEDS_DATA
	const n = Number(v);
	return Number.isInteger(n) && n >= 10 && n <= 100;
}
function normalizeRow(raw, idx) {
	const r = { row: idx + 1, sku: raw.sku || raw.asin || '', asin: raw.asin || raw.sku || '',
		marketplaceid: raw.marketplaceid == null ? '' : String(raw.marketplaceid),
		reason: raw.reason || '', confidence: raw.confidence || '', source: raw.source || 'AGENT_PROPOSAL' };
	let err = '';
	if (!r.sku) err = 'SKU 为空';
	for (const m of MONTHS) {
		let v = raw[m];
		if (v === '' || v == null) { r[m] = null; continue; }
		v = Number(v);
		r[m] = Number.isNaN(v) ? v : v;
		if (!validWeight(v)) err = err || (m + ' 非10~100整数');
	}
	r._valid = !err;
	r._err = err;
	return r;
}

function parseJson() {
	result.value = null;
	let data;
	try { data = JSON.parse(jsonText.value); }
	catch (e) { ElMessage.error('JSON 解析失败：' + e.message); return; }
	let rows = Array.isArray(data) ? data : (data && Array.isArray(data.rows) ? data.rows : null);
	if (!rows) { ElMessage.error('需为数组或 {"rows":[...]}'); return; }
	preview.value = rows.slice(0, 5000).map((r, i) => normalizeRow(r || {}, i));
	ElMessage.success(`解析 ${preview.value.length} 行，其中 ${validCount.value} 行通过校验`);
}

function onExcel(file) {
	result.value = null;
	const raw = file && file.raw ? file.raw : file;
	if (!raw) return;
	const reader = new FileReader();
	reader.onload = e => {
		try {
			const wb = XLSX.read(new Uint8Array(e.target.result), { type: 'array' });
			const sheet = wb.Sheets[wb.SheetNames[0]];
			const arr = XLSX.utils.sheet_to_json(sheet, { defval: '' });
			preview.value = arr.slice(0, 5000).map((r, i) => normalizeRow(r, i));
			ElMessage.success(`解析 ${preview.value.length} 行，其中 ${validCount.value} 行通过校验`);
		} catch (err) { ElMessage.error('Excel 解析失败：' + err.message); }
	};
	reader.readAsArrayBuffer(raw);
}

function downloadTemplate() {
	const header = ['sku', 'asin', 'marketplaceid', ...MONTHS, 'reason', 'confidence', 'source'];
	const demo1 = ['B0XXXXXXX', 'B0XXXXXXX', 'ATVPDKIKX0DER', ...[100,100,100,90,70,40,30,30,40,70,90,100], '历史销量7-8月高峰+类目季节性', 'HIGH', 'AGENT_PROPOSAL'];
	const demo2 = ['B0YYYYYYY', 'B0YYYYYYY', 'ATVPDKIKX0DER', ...MONTHS.map(() => ''), '新品无历史数据，留空由补货按中性处理', 'LOW', 'NEEDS_DATA'];
	const ws = XLSX.utils.aoa_to_sheet([header, demo1, demo2]);
	ws['!cols'] = header.map(() => ({ wch: 14 }));
	const wb = XLSX.utils.book_new();
	XLSX.utils.book_append_sheet(wb, ws, '淡旺季导入');
	const buf = XLSX.write(wb, { bookType: 'xlsx', type: 'array' });
	saveAs(new Blob([buf], { type: 'application/octet-stream' }), '淡旺季权重导入模板.xlsx');
	ElMessage.success('模板已下载');
}

function fillDemo() {
	jsonText.value = JSON.stringify([
		{ sku: 'B0XXXXXXX', asin: 'B0XXXXXXX', marketplaceid: 'ATVPDKIKX0DER',
		  w1:100,w2:100,w3:90,w4:70,w5:40,w6:30,w7:30,w8:40,w9:70,w10:90,w11:100,w12:100,
		  source:'AGENT_PROPOSAL', confidence:'HIGH', reason:'历史7-8月与年末销量高峰+类目季节性' },
		{ sku: 'B0YYYYYYY', asin: 'B0YYYYYYY', marketplaceid: 'ATVPDKIKX0DER',
		  w1:null,w2:null,w3:null,w4:null,w5:null,w6:null,w7:null,w8:null,w9:null,w10:null,w11:null,w12:null,
		  source:'AGENT_PROPOSAL', confidence:'LOW', reason:'新品无历史数据，输出 NEEDS_DATA 不臆造' }
	], null, 2);
}

function doImport() {
	const rows = preview.value.filter(r => r._valid).map(r => ({
		sku: r.sku, asin: r.asin, marketplaceid: r.marketplaceid,
		sellerAccountId: null,
		...Object.fromEntries(MONTHS.map(m => [m, r[m]])),
		reason: r.reason, confidence: r.confidence, source: r.source || 'AGENT_PROPOSAL'
	}));
	if (!rows.length) { ElMessage.warning('没有通过校验的行'); return; }
	ElMessageBox.confirm(`确认导入 ${rows.length} 行淡旺季权重？将写入补货事实源并记录变化历史。`, '确认', { type: 'warning' })
		.then(() => {
			importing.value = true;
			return p1StrategyApi.batchImportWeights(rows, null, skipLocked.value);
		}).then(res => {
			result.value = res.data || {};
			ElMessage.success(`导入完成：成功 ${result.value.success || 0} / 失败 ${result.value.failed || 0} / 跳过 ${result.value.skipped || 0}`);
		}).catch(() => {}).finally(() => { importing.value = false; });
}

function doRecalc() {
	ElMessageBox.confirm('导入后需触发补货重算才能让新权重进入补货建议。确认现在执行重算？', '补货联动', { type: 'warning' })
		.then(() => {
			recalculating.value = true;
			// P3 补货重算：读新权重 → seasonPhase → 三场景补货建议
			return p1StrategyApi.recalcReplenish(false);
		}).then(() => {
			ElMessage.success('补货重算已触发，请到补货计划页查看旺季阶段变化');
		}).catch(e => ElMessage.error('重算失败：' + (e.message || '未知错误')))
		.finally(() => { recalculating.value = false; });
}

function loadHistory() {
	histLoading.value = true;
	p1StrategyApi.queryWeightHistory(historySku.value || null, null, 50)
		.then(res => { historyRows.value = res.data || []; })
		.catch(() => { historyRows.value = []; })
		.finally(() => { histLoading.value = false; });
}
function doRestore(row) {
	ElMessageBox.confirm(`确认回滚 SKU ${row.sku} 的权重到此记录变更前的值？将形成新的审计历史。`, '回滚确认', { type: 'warning' })
		.then(() => p1StrategyApi.restoreWeight(row.id))
		.then(res => {
			const d = res.data || {};
			if (d.ok) { ElMessage.success('已回滚到历史版本'); loadHistory(); }
			else ElMessage.error('回滚失败：' + (d.reason || '未知'));
		}).catch(() => {});
}
function fmtWeights(json) {
	if (!json) return '—';
	try {
		const a = JSON.parse(json);
		return a.map(v => v == null ? '·' : v).join('/');
	} catch (e) { return json; }
}
</script>

<style scoped>
.swi-tabs{margin-top:4px}
.swi-row{margin-bottom:8px}
.swi-actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.swi-hint{color:#909399;font-size:12px}
.swi-preview{margin-top:12px}
.swi-preview-head{display:flex;align-items:center;justify-content:space-between;margin-bottom:6px;font-size:13px}
.swi-result{margin-top:12px}
.ok{color:#18a058}.bad{color:#d03050}
</style>
