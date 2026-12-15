<template>
	<div class="ptp">
		<div class="ptp-head">
			<span class="ptp-title">经营标签 · SKU {{ sku }}</span>
			<el-select v-if="sites.length > 1" v-model="activeSiteIdx" size="small" style="width:210px" @change="onSiteChange">
				<el-option v-for="(s, i) in sites" :key="i" :label="siteLabel(s) + (s.sku !== sku ? ' · ' + s.sku : '')" :value="i" />
			</el-select>
			<span v-else class="ptp-site-single">{{ sites.length === 1 ? (siteLabel(sites[0]) + (sites[0].sku !== sku ? ' · ' + sites[0].sku : '')) : '无在售站点' }}</span>
			<span v-if="currentSite && currentSite.asin" class="ptp-asin">ASIN {{ currentSite.asin }}</span>
		</div>
		<div class="ptp-tip">选择标签后即落库并锁定（人工），系统重算不再覆盖；标签按子SKU + 站点存储并归属 ASIN {{ sku }}，商品策略中心可直接读取。所有写入只落本系统标签表，不写亚马逊。</div>

		<div class="ptp-dims">
			<div v-for="d in dims" :key="d.k" class="ptp-dim-row">
				<span class="ptp-dim-label">{{ d.l }}</span>
				<el-select :model-value="rowTag['tag_' + d.k]" size="small" clearable placeholder="未打标" style="width:190px"
					@change="v => setTag(d.k, v)">
					<el-option v-for="o in options[d.k]" :key="o.v" :label="o.l" :value="o.v" />
				</el-select>
				<el-tag v-if="isManual(d.k)" type="warning" size="small" effect="plain">人工锁定</el-tag>
				<span v-if="d.k === 'D' && weightHint" class="ptp-weight" :title="weightHint">{{ weightHint }}</span>
			</div>
		</div>

		<el-divider content-position="left">经营目标主档（F 维来源 / 清仓约束）</el-divider>
		<el-form :model="profile" label-width="92px" size="small">
			<el-form-item label="经营目标">
				<el-select v-model="profile.goal" clearable placeholder="未配置" style="width:230px">
					<el-option v-for="o in goalOpts" :key="o.v" :label="o.l" :value="o.v" />
				</el-select>
			</el-form-item>
			<el-form-item label="负责人"><el-input v-model="profile.owner" style="width:230px" /></el-form-item>
			<el-form-item label="最低利润"><el-input v-model="profile.minProfit" placeholder="负数允许亏损清仓" style="width:230px" /></el-form-item>
			<el-form-item label="截止日"><el-date-picker v-model="profile.deadline" type="date" value-format="yyyy-MM-dd" placeholder="清仓截止日" style="width:230px" /></el-form-item>
			<el-form-item label="备注"><el-input v-model="profile.notes" type="textarea" :rows="2" style="width:230px" /></el-form-item>
			<el-form-item>
				<el-button type="primary" @click="saveProfile">保存经营目标</el-button>
			</el-form-item>
		</el-form>

		<el-divider content-position="left">批量导入与重算</el-divider>
		<div class="ptp-actions">
			<el-button size="small" plain @click="openImport">批量导入标签</el-button>
			<el-button size="small" @click="downloadTemplate">下载导入模板</el-button>
			<el-button size="small" @click="dryRun">重算预演(不写库)</el-button>
			<el-button size="small" type="warning" @click="writeRecalc">正式重算(写库)</el-button>
		</div>

		<!-- 批量导入标签 -->
		<el-dialog v-model="importVisible" title="批量导入经营标签" width="860px" :close-on-click-modal="false" append-to-body>
			<div class="imp-steps">
				<el-button plain size="small" @click="downloadTemplate">1. 下载导入模板</el-button>
				<span class="imp-arrow">→</span>
				<el-upload :auto-upload="false" :show-file-list="false" accept=".xlsx,.xls" :on-change="onImportFile" :limit="1">
					<el-button type="primary" size="small">2. 选择填写好的 Excel</el-button>
				</el-upload>
				<span class="imp-hint">列：sku / asin / marketplaceid / dimension / tagCode / reason；dimension 填 A/B/C/D/F。非法行标红，不影响其它行。</span>
			</div>
			<div v-if="importPreview && importPreview.length" class="imp-preview">
				<div class="imp-preview-tip">已解析 {{ importPreview.length }} 行，确认后逐行落库并锁定。</div>
				<el-table :data="importPreview" border stripe size="small" height="300">
					<el-table-column prop="row" label="行" width="50" />
					<el-table-column prop="sku" label="SKU" width="140" />
					<el-table-column label="站点" width="120" prop="marketplaceid"><template #default="s">{{ siteLabel(s.row) }}</template></el-table-column>
					<el-table-column prop="dimension" label="维度" width="70" align="center" />
					<el-table-column prop="tagCode" label="标签代码" width="150" />
					<el-table-column prop="reason" label="备注" min-width="140" show-overflow-tooltip />
				</el-table>
			</div>
			<div v-if="importResult" class="imp-result">
				<el-alert :title="`导入完成：共 ${importResult.total} 行，成功 ${importResult.success} 行，失败 ${importResult.failed} 行`"
					:type="importResult.failed > 0 ? 'warning' : 'success'" :closable="false" show-icon />
				<el-table v-if="failRows.length" :data="failRows" border size="small" height="180" style="margin-top:8px">
					<el-table-column prop="row" label="行" width="50" />
					<el-table-column prop="sku" label="SKU" width="140" />
					<el-table-column prop="dimension" label="维度" width="70" />
					<el-table-column prop="tagCode" label="标签代码" width="150" />
					<el-table-column prop="reason" label="失败原因" min-width="200" />
				</el-table>
			</div>
			<template #footer>
				<el-button @click="importVisible = false">关闭</el-button>
				<el-button type="primary" :disabled="!importRows.length" :loading="importing" @click="doImport">
					3. 确认导入 {{ importRows.length }} 行
				</el-button>
			</template>
		</el-dialog>
	</div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import * as XLSX from 'xlsx';
import { saveAs } from 'file-saver';
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';
import p1ForecastApi from '@/api/amazon/profit/p1ForecastApi';
import { getCountryCode } from '@/utils/index';

const props = defineProps({
	sku: { type: String, required: true },
	asin: { type: String, default: '' },
	marketplaceid: { type: String, default: '' }
});

const dims = [
	{ k: 'A', l: '生命周期' }, { k: 'B', l: '库存健康' }, { k: 'C', l: '经营策略' },
	{ k: 'D', l: '季节' }, { k: 'F', l: '经营目标' }
];
const options = {
	A: [{l:'新品期',v:'A_NEW'},{l:'成长期',v:'A_GROWTH'},{l:'成熟期',v:'A_MATURE'},{l:'衰退期',v:'A_DECLINE'},{l:'NEEDS_DATA',v:'NEEDS_DATA'}],
	B: [{l:'马上断货',v:'B_OUT_OF_STOCK'},{l:'库存不足',v:'B_LOW'},{l:'库存合适',v:'B_HEALTHY'},{l:'库存冗余',v:'B_OVERSTOCK'},{l:'NEEDS_DATA',v:'NEEDS_DATA'}],
	C: [{l:'新品保护',v:'C_NEW_PROTECT'},{l:'新品加速',v:'C_NEW_ACCELERATE'},{l:'新品测试',v:'C_NEW_TEST'},{l:'衰退复盘',v:'C_DECLINE_REVIEW'},{l:'控量',v:'C_CONTROL'},{l:'防守',v:'C_DEFEND'},{l:'清仓',v:'C_CLEAR'},{l:'平衡',v:'C_BALANCE'},{l:'NEEDS_DATA',v:'NEEDS_DATA'}],
	D: [{l:'旺季',v:'D_PEAK'},{l:'平季',v:'D_NORMAL'},{l:'淡季',v:'D_LOW'},{l:'NEEDS_DATA',v:'NEEDS_DATA'}],
	F: [{l:'增长',v:'F_GROWTH'},{l:'利润',v:'F_PROFIT'},{l:'清库存',v:'F_CLEARANCE'},{l:'维持',v:'F_HOLD'},{l:'NEEDS_DATA',v:'NEEDS_DATA'}]
};
const goalOpts = [
	{l:'增长',v:'F_GROWTH'},{l:'利润',v:'F_PROFIT'},{l:'清库存',v:'F_CLEARANCE'},{l:'维持',v:'F_HOLD'}
];

const sites = ref([]);
const activeSiteIdx = ref(0);
const tagMap = reactive({});
const profiles = ref([]);
const weightRows = ref([]);
const currentSite = computed(() => sites.value[activeSiteIdx.value] || null);
const currentKey = computed(() => ((currentSite.value && currentSite.value.sku) || props.sku) + '|' + ((currentSite.value && currentSite.value.marketplaceid) || props.marketplaceid || ''));
const rowTag = computed(() => tagMap[currentKey.value] || {});

function siteLabel(row) {
	if (!row) return '--';
	const country = row.marketplacename || getCountryCode(row.marketplaceid) || row.marketplaceid || '';
	const shop = row.groupname ? String(row.groupname).toUpperCase() : 'AECOB';
	return country && country !== row.marketplaceid ? country + '-' + shop : (row.marketplaceid || '--');
}

function isManual(k) { return rowTag.value['src_' + k] === 'MANUAL'; }

const weightHint = computed(() => {
	const siteSku = (currentSite.value && currentSite.value.sku) || props.sku;
	const w = weightRows.value.find(x => x.sku === siteSku) || weightRows.value.find(x => x.asin === props.sku);
	if (!w) return '';
	const months = [];
	for (let i = 1; i <= 12; i++) {
		const val = w['w' + i];
		if (val != null) months.push({ m: i, v: Number(val) });
	}
	if (!months.length) return '';
	const peak = months.reduce((a, b) => (b.v > a.v ? b : a));
	const peakMonths = months.filter(x => x.v >= 70).map(x => x.m);
	return (peakMonths.length ? '旺季 ' + peakMonths.join(',') + '月' : '无>=70旺季月') + ' · 峰值' + peak.m + '月/' + peak.v;
});

// 本地产品主档 SKU 即 ASIN；商品策略中心/health/标签表用的是子SKU(msku)，通过 asin 关联。
// 故按 asin 桥接：拉全量后前端过滤 asin===props.sku，打标时用 health 行里的真实子SKU 落库，
// 这样商品策略中心按 sku 能读到，且归因到该 ASIN（"匹配过去就是该 ASIN 的属性"）。
function loadData() {
	// 各接口独立容错：站点只依赖 health，标签/主档/权重任一失败不影响展示，避免全量 tags(2.7MB)解析失败拖垮整页。
	Promise.allSettled([
		p1StrategyApi.queryHealth({ limit: 5000 }),
		p1StrategyApi.queryTags({ dimension: 'A', limit: 10000 }),
		p1StrategyApi.queryProfiles({ limit: 5000 }),
		p1ForecastApi.queryWeights()
	]).then(results => {
		const asin = props.sku;
		const val = i => (results[i].status === 'fulfilled' ? (results[i].value.data || []) : []);
		const healthAll = val(0);   // 全部健康行
		const tagsA = val(1);       // A维标签（用于定位该ASIN的子SKU，B/C/D/F 在选择站点时按需补拉）
		const profilesAll = val(2);
		weightRows.value = val(3);

		// 该 ASIN 的站点行（每行含真实子SKU/站点）
		let sitesRows = healthAll.filter(h => h.asin === asin);
		if (!sitesRows.length) sitesRows = healthAll.filter(h => h.sku === asin);
		// 兜底：A维标签里按 asin 也能定位站点
		if (!sitesRows.length) {
			const seen = {};
			for (const t of tagsA) {
				if (t.asin !== asin) continue;
				const k = (t.sku || '') + '|' + (t.marketplaceid || '');
				if (!seen[k]) { seen[k] = 1; sitesRows.push({ sku: t.sku, asin: t.asin, marketplaceid: t.marketplaceid }); }
			}
		}
		sites.value = sitesRows.length ? sitesRows : [{ sku: asin, asin: props.asin || asin, marketplaceid: props.marketplaceid }];
		profiles.value = profilesAll.filter(p => p.asin === asin || p.sku === asin);
		activeSiteIdx.value = 0;
		fillProfile();
		loadTagsForSites();
	});
}

// 按维度分别拉标签（单次响应小，避免 7201 条全量 JSON 在前端解析失败），合并到 tagMap
function loadTagsForSites() {
	const asin = props.sku;
	const siteSkus = new Set(sites.value.map(s => s.sku).filter(Boolean));
	if (!siteSkus.size) return;
	for (const k of Object.keys(tagMap)) delete tagMap[k];
	Promise.allSettled(dims.map(d => p1StrategyApi.queryTags({ dimension: d.k, limit: 5000 }))).then(results => {
		results.forEach(r => {
			if (r.status !== 'fulfilled') return;
			for (const t of (r.value.data || [])) {
				if (t.asin !== asin && !siteSkus.has(t.sku)) continue;
				const key = t.sku + '|' + (t.marketplaceid || '');
				if (!tagMap[key]) tagMap[key] = {};
				tagMap[key]['tag_' + t.dimension] = t.tagCode;
				tagMap[key]['src_' + t.dimension] = t.source;
			}
		});
	});
}

function fillProfile() {
	const site = currentSite.value || {};
	const mp = site.marketplaceid || props.marketplaceid;
	const p = profiles.value.find(x => x.sku === site.sku && (!mp || x.marketplaceid === mp))
		|| profiles.value.find(x => !mp || x.marketplaceid === mp) || null;
	profile.goal = p ? (p.goal || '') : '';
	profile.owner = p ? (p.owner || '') : '';
	profile.minProfit = p && p.minProfit != null ? String(p.minProfit) : '';
	profile.deadline = p ? (p.deadline || '') : '';
	profile.notes = p ? (p.notes || '') : '';
}
function onSiteChange() { fillProfile(); }

function setTag(k, code) {
	if (!code) return;
	const site = currentSite.value || {};
	p1StrategyApi.saveTag({
		sku: site.sku || props.sku, asin: site.asin || props.asin || props.sku, marketplaceid: site.marketplaceid || props.marketplaceid || '',
		dimension: k, tagCode: code, reason: '本地产品SKU打标(按ASIN匹配)'
	}).then(res => {
		const d = res.data || {};
		if (!d.ok) { ElMessage.error('保存失败：' + (d.reason || '未知错误')); return; }
		const key = currentKey.value;
		if (!tagMap[key]) tagMap[key] = {};
		tagMap[key]['tag_' + k] = d.tagCode || code;
		tagMap[key]['src_' + k] = 'MANUAL';
		ElMessage.success(k + '维标签已保存并锁定');
	}).catch(e => ElMessage.error('保存失败：' + (e.message || '未知错误')));
}

const profile = reactive({ goal:'', owner:'', minProfit:'', deadline:'', notes:'' });
function saveProfile() {
	const site = currentSite.value || {};
	p1StrategyApi.saveProfile({
		sku: site.sku || props.sku, asin: site.asin || props.asin || props.sku, marketplaceid: site.marketplaceid || props.marketplaceid || '',
		goal: profile.goal || null, owner: profile.owner || null,
		minProfit: profile.minProfit || null, deadline: profile.deadline || null, notes: profile.notes || null
	}).then(res => {
		const d = res.data || {};
		if (d && d.ok === false) { ElMessage.error('保存失败：' + (d.reason || '未知错误')); return; }
		ElMessage.success('经营目标已保存；重算后 F 维标签将同步更新');
	}).catch(e => ElMessage.error('保存失败：' + (e.message || '未知错误')));
}

function dryRun() {
	p1StrategyApi.recalculate(true).then(res => {
		const d = res.data || {};
		ElMessage.success(`预演完成：扫描 ${d.scanned} 行，需补数据 ${d.needsData}，严重积压 ${d.overstock}（未写库）`);
	}).catch(e => ElMessage.error('预演失败：' + (e.message || '未知错误')));
}
function writeRecalc() {
	ElMessageBox.confirm('正式重算将刷新未锁定的系统标签，人工锁定标签保持不变，是否继续？', '确认', { type: 'warning' })
		.then(() => p1StrategyApi.recalculate(false)).then(res => {
			const d = (res && res.data) || {};
			ElMessage.success(`重算写库完成：写入 ${d.written} 行（人工锁定标签未被覆盖）`);
			loadData();
		}).catch(() => {});
}

// ===== 批量导入（与商品策略中心一致） =====
const importVisible = ref(false);
const importRows = ref([]);
const importPreview = ref([]);
const importResult = ref(null);
const importing = ref(false);
const failRows = computed(() => (importResult.value?.details || []).filter(d => !d.ok));
const tplColumns = [
	{ key: 'sku', label: 'SKU' }, { key: 'asin', label: 'ASIN' }, { key: 'marketplaceid', label: '站点ID' },
	{ key: 'dimension', label: '维度(A/B/C/D/F)' }, { key: 'tagCode', label: '标签代码' }, { key: 'reason', label: '备注' }
];
const tplExamples = [
	{ sku: 'SKU示例1', asin: 'B0XXXXXXX', marketplaceid: 'ATVPDKIKX0DER', dimension: 'A', tagCode: 'A_MATURE', reason: '示例：成熟期' },
	{ sku: 'SKU示例2', asin: 'B0YYYYYYY', marketplaceid: 'ATVPDKIKX0DER', dimension: 'D', tagCode: 'D_PEAK', reason: '示例：旺季' }
];
const tplValid = {
	A: 'A_NEW / A_GROWTH / A_MATURE / A_DECLINE / NEEDS_DATA',
	B: 'B_OUT_OF_STOCK / B_LOW / B_HEALTHY / B_OVERSTOCK / NEEDS_DATA',
	C: 'C_NEW_PROTECT / C_NEW_ACCELERATE / C_NEW_TEST / C_DECLINE_REVIEW / C_CONTROL / C_DEFEND / C_CLEAR / C_BALANCE / NEEDS_DATA',
	D: 'D_PEAK / D_NORMAL / D_LOW / NEEDS_DATA',
	F: 'F_GROWTH / F_PROFIT / F_CLEARANCE / F_HOLD / NEEDS_DATA'
};
function openImport() {
	importVisible.value = true;
	importRows.value = []; importPreview.value = []; importResult.value = null;
}
function downloadTemplate() {
	const dataRows = [tplColumns.map(c => c.label)];
	for (const ex of tplExamples) dataRows.push(tplColumns.map(c => ex[c.key] || ''));
	const ws1 = XLSX.utils.aoa_to_sheet(dataRows);
	ws1['!cols'] = [{ wch: 18 }, { wch: 14 }, { wch: 18 }, { wch: 18 }, { wch: 20 }, { wch: 24 }];
	const guide = [
		['商品经营标签导入模板'], [''], ['填写说明'],
		['1. sku 必填；asin / marketplaceid / reason 可选。'],
		['2. dimension 只能填 A / B / C / D / F 单个字母（大小写均可）。'],
		['3. tagCode 必须与 dimension 对应；非法行会导入失败但不影响其它行。'],
		['4. 每次最多 5000 行；导入后标签 locked=1，系统重算不会覆盖。'],
		['5. 本操作只写本系统标签表，不写亚马逊、不下单。'], [''], ['维度', '合法标签代码']
	];
	for (const k of ['A', 'B', 'C', 'D', 'F']) guide.push([k, tplValid[k]]);
	const ws2 = XLSX.utils.aoa_to_sheet(guide);
	ws2['!cols'] = [{ wch: 14 }, { wch: 100 }];
	const wb = XLSX.utils.book_new();
	XLSX.utils.book_append_sheet(wb, ws1, '标签导入');
	XLSX.utils.book_append_sheet(wb, ws2, '填写说明');
	const buf = XLSX.write(wb, { bookType: 'xlsx', type: 'array' });
	saveAs(new Blob([buf], { type: 'application/octet-stream' }), '商品经营标签导入模板.xlsx');
	ElMessage.success('模板已下载');
}
function strVal(v) { return v == null ? '' : String(v).trim(); }
function onImportFile(file) {
	importResult.value = null;
	const raw = file && file.raw ? file.raw : file;
	if (!raw) return;
	const reader = new FileReader();
	reader.onload = e => {
		try {
			const wb = XLSX.read(new Uint8Array(e.target.result), { type: 'array' });
			const sheet = wb.Sheets[wb.SheetNames[0]];
			const arr = XLSX.utils.sheet_to_json(sheet, { defval: '' });
			const rs = [], pv = [];
			arr.forEach((r, i) => {
				const sku = strVal(r['SKU'] ?? r['sku']);
				if (!sku) return;
				const row = {
					sku,
					asin: strVal(r['ASIN'] ?? r['asin']),
					marketplaceid: strVal(r['站点ID'] ?? r['marketplaceid']),
					dimension: strVal(r['维度(A/B/C/D/F)'] ?? r['dimension']),
					tagCode: strVal(r['标签代码'] || r['tagCode']),
					reason: strVal(r['备注'] || r['reason'])
				};
				rs.push(row); pv.push(Object.assign({ row: i + 2 }, row));
			});
			importRows.value = rs; importPreview.value = pv;
			if (!rs.length) ElMessage.warning('未解析到有效数据行（SKU 不能为空）');
			else ElMessage.success(`已解析 ${rs.length} 行，请确认导入`);
		} catch (err) { ElMessage.error('文件解析失败：' + (err.message || '未知错误')); }
	};
	reader.readAsArrayBuffer(raw);
}
function doImport() {
	if (!importRows.value.length) return;
	importing.value = true;
	p1StrategyApi.batchImportTags(importRows.value).then(res => {
		const d = res.data || {};
		importResult.value = d;
		ElMessage.success(`导入完成：成功 ${d.success} / ${d.total} 行`);
		loadData();
	}).catch(e => ElMessage.error('导入失败：' + (e.message || '未知错误')))
		.finally(() => { importing.value = false; });
}

onMounted(() => { loadData(); });
defineExpose({ loadData });
</script>

<style scoped>
.ptp { padding: 4px 2px; }
.ptp-head { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin-bottom: 8px; }
.ptp-title { font-weight: 600; font-size: 14px; }
.ptp-site-single, .ptp-asin { color: #606266; font-size: 12px; }
.ptp-tip { font-size: 12px; color: #909399; line-height: 1.6; margin-bottom: 12px; }
.ptp-dims { display: flex; flex-direction: column; gap: 8px; }
.ptp-dim-row { display: flex; align-items: center; gap: 10px; }
.ptp-dim-label { width: 70px; font-size: 13px; color: #606266; }
.ptp-weight { font-size: 11px; color: #909399; }
.ptp-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.imp-steps { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.imp-arrow { color: #c0c4cc; font-size: 16px; }
.imp-hint { font-size: 12px; color: #909399; }
.imp-preview { margin-top: 14px; }
.imp-preview-tip { font-size: 12px; color: #606266; margin-bottom: 6px; }
.imp-result { margin-top: 14px; }
</style>
