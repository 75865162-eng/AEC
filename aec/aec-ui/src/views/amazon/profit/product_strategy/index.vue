<template>
	<div class="main-sty">
		<el-form :inline="true" :model="form" size="small" class="filter-bar">
			<el-form-item label="国家">
				<Market ref="marketRef" @change="onMarketChange" />
			</el-form-item>
			<el-form-item label="SKU"><el-input v-model="form.sku" placeholder="SKU" clearable style="width:160px" /></el-form-item>
			<el-form-item label="库存状态">
				<el-select v-model="form.status" placeholder="全部" clearable style="width:140px">
					<el-option v-for="s in statuses" :key="s" :label="s" :value="s" />
				</el-select>
			</el-form-item>
			<el-form-item label="标签维度">
				<el-select v-model="form.dimension" placeholder="全部" clearable style="width:130px">
					<el-option v-for="d in dims" :key="d.k" :label="d.l" :value="d.k" />
				</el-select>
			</el-form-item>
			<el-form-item>
				<el-button type="primary" @click="loadData">查询</el-button>
				<el-button @click="dryRun">重算预演(不写库)</el-button>
				<el-button type="warning" @click="writeRecalc">正式重算(写库)</el-button>
			</el-form-item>
		</el-form>
		<el-form :inline="true" size="small" class="filter-bar">
			<el-form-item>
				<el-button type="success" plain @click="openImport">批量导入标签</el-button>
				<el-button plain @click="downloadTemplate">下载导入模板</el-button>
				<span class="imp-hint">按模板填写 A/B/C/D/F 标签后上传，逐行校验落库并锁定，不写亚马逊。</span>
			</el-form-item>
		</el-form>

		<div class="stat-bar">
			<span>共 <b>{{ total }}</b> 条</span>
			<span class="tip">可对每个 SKU 人工选择 A/B/C/D/F 标签并锁定（防重算覆盖）；标签自动进入 P2 广告决策与 P4 影子决策。NEEDS_DATA=数据不足不强行判断。</span>
		</div>

		<el-table :data="pagedRows" border stripe size="small" v-loading="loading" height="calc(100vh - 250px)" @sort-change="onSortChange">
			<el-table-column label="SKU" width="180" fixed sortable="custom" prop="sku">
				<template #default="{ row }">
					<div class="sku-cell">
						<img v-if="row.image" :src="row.image" class="sku-thumb" />
						<img v-else :src="$require('empty/noimage40.png')" class="sku-thumb" />
						<span :title="row.sku">{{ row.sku }}</span>
					</div>
				</template>
			</el-table-column>
			<el-table-column prop="asin" label="ASIN" width="130" sortable="custom" />
			<el-table-column label="站点" width="120" prop="marketplaceid" sortable="custom">
				<template #default="{ row }">{{ siteLabel(row) }}</template>
			</el-table-column>
			<el-table-column label="库存状态" width="150" sortable="custom" prop="healthStatus">
				<template #default="{ row }">
					<span :class="statusClass(row.healthStatus)">{{ row.healthStatus || '--' }}</span>
					<div class="stock-detail">
						<span>在库 {{ row.fbaAvailable ?? '--' }}</span>
						<span>当月销量 {{ row.salesMonth ?? '--' }}</span>
					</div>
				</template>
			</el-table-column>
			<el-table-column label="风险" width="70" align="center" sortable="custom" prop="riskLevel">
				<template #default="{ row }">
					<el-tag v-if="row.riskLevel" :type="riskType(row.riskLevel)" size="small">P{{ row.riskLevel }}</el-tag>
					<span v-else>--</span>
				</template>
			</el-table-column>
			<el-table-column v-for="d in dims" :key="d.k" :label="d.l + '标签'" :width="d.k === 'D' ? 200 : 140" sortable="custom" :prop="'tag_' + d.k">
				<template #default="{ row }">
					<!-- C维经营策略：点击单元格直接下拉选择 -->
					<el-select v-if="d.k === 'C'" v-model="row['tag_C']" size="small" placeholder="点击选择"
						style="width:120px" @change="quickSetTag(row, 'C', $event)">
						<el-option v-for="o in options[d.k]" :key="o.v" :label="o.l" :value="o.v" />
					</el-select>
					<span v-else :class="tagClass(row['tag_'+d.k])" @click="openEdit(row, d.k)" class="tag-cell">
						{{ tagLabel(d.k, row['tag_'+d.k]) }}
						<el-tag v-if="isManual(row, d.k)" type="warning" size="mini" effect="plain">人工</el-tag>
						<!-- D维季节标签：展示12月权重依据（旺季月份数/最高权重） -->
						<span v-if="d.k === 'D' && row.weightHint" class="weight-hint" :title="row.weightHint">{{ row.weightHint }}</span>
					</span>
				</template>
			</el-table-column>
			<el-table-column label="操作" width="100" fixed="right">
				<template #default="{ row }">
					<el-button size="mini" type="text" @click="openEdit(row)">标签选择</el-button>
				</template>
			</el-table-column>
		</el-table>
		<div class="pager">
			<el-pagination background layout="total, prev, pager, next" :total="total" :page-size="pageSize" v-model:current-page="page" />
		</div>

		<!-- 标签选择抽屉：可人工选择并锁定 A/B/C/D/F 五维 + 经营目标主档 -->
		<el-drawer v-model="editVisible" size="560px" title="商品经营标签选择">
			<div v-if="editRow" class="drawer-body">
				<div class="d-summary">
					<b>{{ editRow.sku }}</b>
					<span>{{ editRow.asin }} · {{ editRow.marketplaceid }}</span>
					<span :class="statusClass(editRow.healthStatus)">{{ editRow.healthStatus || '--' }}</span>
				</div>
				<div class="d-tip">选择标签后点「保存」即落库并锁定，系统重算不再覆盖。标签将自动进入广告策略决策与影子决策。</div>

				<el-divider content-position="left">经营标签（A/B/C/D/F）</el-divider>
				<div v-for="d in dims" :key="d.k" class="tag-edit-row">
					<span class="tag-edit-label">{{ d.l }}</span>
					<el-select v-model="editTags[d.k]" :placeholder="'选择' + d.l + '标签'" clearable size="small" style="width:280px">
						<el-option v-for="o in options[d.k]" :key="o.v" :label="o.l" :value="o.v" />
					</el-select>
					<el-button size="mini" :disabled="!editTags[d.k]" @click="saveOneTag(d.k)">保存{{ d.l }}</el-button>
					<span v-if="isManual(editRow, d.k)" class="locked-tip">已人工锁定</span>
				</div>

				<el-divider content-position="left">经营目标主档（F 维来源 / 清仓约束）</el-divider>
				<el-form :model="profile" label-width="110px" size="small">
					<el-form-item label="经营目标">
						<el-select v-model="profile.goal" clearable placeholder="未配置" style="width:280px">
							<el-option v-for="o in goalOpts" :key="o.v" :label="o.l" :value="o.v" />
						</el-select>
					</el-form-item>
					<el-form-item label="负责人"><el-input v-model="profile.owner" style="width:280px" /></el-form-item>
					<el-form-item label="最低利润"><el-input v-model="profile.minProfit" placeholder="负数允许亏损清仓" style="width:280px" /></el-form-item>
					<el-form-item label="截止日"><el-date-picker v-model="profile.deadline" type="date" value-format="yyyy-MM-dd" placeholder="清仓截止日" style="width:280px" /></el-form-item>
					<el-form-item label="备注"><el-input v-model="profile.notes" type="textarea" :rows="2" style="width:280px" /></el-form-item>
					<el-form-item>
						<el-button type="primary" @click="saveProfile">保存经营目标</el-button>
					</el-form-item>
				</el-form>
				<div class="d-note">人工标签 locked=1，系统重算只更新未锁定项；如需恢复系统自动判定可联系管理员解锁。所有写入只落本系统标签/主档，不写亚马逊、不下单。</div>
			</div>
		</el-drawer>

		<!-- 批量导入标签：下载模板 → 上传 → 解析预览 → 确认导入 → 逐行结果 -->
		<el-dialog v-model="importVisible" title="批量导入经营标签" width="900px" :close-on-click-modal="false">
			<div class="imp-steps">
				<el-button plain size="small" @click="downloadTemplate">1. 下载导入模板</el-button>
				<span class="imp-arrow">→</span>
				<el-upload :auto-upload="false" :show-file-list="false" accept=".xlsx,.xls"
					:on-change="onImportFile" :limit="1">
					<el-button type="primary" size="small">2. 选择填写好的 Excel</el-button>
				</el-upload>
				<span class="imp-hint">列：sku / asin / marketplaceid / dimension / tagCode / reason；dimension 填 A/B/C/D/F，tagCode 按模板说明。非法行会在结果里标红，不影响其它行。</span>
			</div>
			<div v-if="importPreview && importPreview.length" class="imp-preview">
				<div class="imp-preview-tip">已解析 {{ importPreview.length }} 行，确认后将逐行落库并锁定（人工标签不被重算覆盖）。</div>
				<el-table :data="importPreview" border stripe size="small" height="320">
					<el-table-column prop="row" label="行" width="50" />
					<el-table-column prop="sku" label="SKU" width="140" />
					<el-table-column label="站点" width="120" prop="marketplaceid"><template #default="s">{{ formatSiteLabel(s.row) }}</template></el-table-column>
					<el-table-column prop="dimension" label="维度" width="70" align="center" />
					<el-table-column prop="tagCode" label="标签代码" width="150" />
					<el-table-column prop="reason" label="备注" min-width="140" show-overflow-tooltip />
				</el-table>
			</div>
			<div v-if="importResult" class="imp-result">
				<el-alert :title="`导入完成：共 ${importResult.total} 行，成功 ${importResult.success} 行，失败 ${importResult.failed} 行${importResult.received > importResult.total ? '（超出5000行上限已截断）' : ''}`"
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

<script>
export default { name: "商品策略中心" };
</script>
<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import * as XLSX from 'xlsx';
import { saveAs } from 'file-saver';
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';
import p1ForecastApi from '@/api/amazon/profit/p1ForecastApi';
import { getCountryCode } from '@/utils/index';
import Market from '@/components/header/market.vue';

const marketRef = ref();
const form = reactive({ sku: '', status: '', dimension: '', marketplaceid: '' });
function onMarketChange(val) {
  form.marketplaceid = typeof val === 'string' ? val : (val && val.marketplaceid) || '';
  loadData();
}
const rows = ref([]);
const total = ref(0);
const loading = ref(false);
const page = ref(1);
const pageSize = 50;
const statuses = ['马上断货', '库存不足', '库存合适', '库存冗余', 'NEEDS_DATA'];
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
const labelMap = {
	A_NEW:'新品期',A_GROWTH:'成长期',A_MATURE:'成熟期',A_DECLINE:'衰退期',
	B_OUT_OF_STOCK:'马上断货',B_LOW:'库存不足',B_HEALTHY:'库存合适',B_OVERSTOCK:'库存冗余',
	C_NEW_PROTECT:'新品保护',C_NEW_ACCELERATE:'新品加速',C_NEW_TEST:'新品测试',C_DECLINE_REVIEW:'衰退复盘',
	C_CONTROL:'控量',C_DEFEND:'防守',C_CLEAR:'清仓',C_BALANCE:'平衡',
	D_PEAK:'旺季',D_NORMAL:'平季',D_LOW:'淡季',
	F_GROWTH:'增长',F_PROFIT:'利润',F_CLEARANCE:'清库存',F_HOLD:'维持',NEEDS_DATA:'NEEDS_DATA'
};

const editVisible = ref(false);
const editRow = ref(null);
const editTags = reactive({ A:'', B:'', C:'', D:'', F:'' });
const profile = reactive({ goal:'', owner:'', minProfit:'', deadline:'', notes:'' });

// 前端全量排序（对 rows 整体排序后再分页），不依赖后端 custom 排序
const sortState = ref({ prop: '', order: '' });
const sortedRows = computed(() => {
	const { prop, order } = sortState.value;
	if (!prop || !order) return rows.value;
	const dir = order === 'ascending' ? 1 : -1;
	return [...rows.value].sort((a, b) => {
		const av = a[prop], bv = b[prop];
		if (av == null && bv == null) return 0;
		if (av == null) return 1;   // 空值恒排末尾
		if (bv == null) return -1;
		const an = Number(av), bn = Number(bv);
		if (!isNaN(an) && !isNaN(bn)) return (an - bn) * dir;
		return String(av).localeCompare(String(bv), 'zh-CN') * dir;
	});
});
const pagedRows = computed(() => sortedRows.value.slice((page.value - 1) * pageSize, page.value * pageSize));
function onSortChange({ prop, order }) { sortState.value = { prop, order }; page.value = 1; }

function tagLabel(k, v) { return v ? (labelMap[v] || v) : '--'; }
function tagClass(v) { return v === 'NEEDS_DATA' ? 'st-need' : (v ? 'st-tag' : ''); }
function isManual(row, k) { return row && row['src_' + k] === 'MANUAL'; }
function statusClass(s) {
	if (s === '马上断货') return 'st-out';
	if (s === '库存不足') return 'st-low';
	if (s === '库存冗余') return 'st-high';
	if (s === 'NEEDS_DATA') return 'st-need';
	return '';
}
function riskType(r) { return r <= 1 ? 'danger' : (r === 2 ? 'warning' : 'info'); }

// 站点显示：国家-店铺名（如 US-AECOB）；后端补 marketplacename/groupname，缺失时前端兜底用 getCountryCode
function siteLabel(row) {
	const country = row.marketplacename || getCountryCode(row.marketplaceid) || row.marketplaceid || '';
	const shop = row.groupname ? String(row.groupname).toUpperCase() : 'AECOB';
	return country && country !== row.marketplaceid ? country + '-' + shop : (row.marketplaceid || '--');
}

// 季节标签权重依据：从12个月权重(10-100)算旺季月份数与峰值，不自动改标签，仅提示
function weightHint(w) {
	if (!w) return '';
	const months = [];
	for (let i = 1; i <= 12; i++) {
		const val = w['w' + i];
		if (val != null) months.push({ m: i, v: Number(val) });
	}
	if (!months.length) return '';
	const peak = months.reduce((a, b) => (b.v > a.v ? b : a));
	const peakMonths = months.filter(x => x.v >= 70).map(x => x.m);
	const part = peakMonths.length ? '旺季 ' + peakMonths.join(',') + '月' : '无>=70旺季月';
	return part + ' · 峰值' + peak.m + '月/' + peak.v;
}

// C维经营策略标签：单元格内直接下拉选择并落库锁定（复用 saveTag）
function quickSetTag(row, dim, code) {
	if (!code || code === row['src_original_C']) return;
	const prev = row['tag_C'];
	p1StrategyApi.saveTag({
		sku: row.sku, asin: row.asin, marketplaceid: row.marketplaceid,
		dimension: dim, tagCode: code, reason: '商品策略中心单元格直接选择'
	}).then(res => {
		const d = res.data || {};
		if (!d.ok) { row['tag_C'] = prev; ElMessage.error('保存失败：' + (d.reason || '未知错误')); return; }
		row['src_C'] = 'MANUAL';
		ElMessage.success('经营策略标签已保存并锁定');
	}).catch(e => { row['tag_C'] = prev; ElMessage.error('保存失败：' + (e.message || '未知错误')); });
}

function loadData() {
	loading.value = true;
	const tagDim = form.dimension || undefined;
	Promise.all([
		p1StrategyApi.queryHealth({ sku: form.sku || undefined, status: form.status || undefined, marketplaceid: form.marketplaceid || undefined, limit: 1000 }),
		p1StrategyApi.queryTags({ dimension: tagDim, limit: 10000 }),
		p1ForecastApi.queryWeights()
	]).then(([hres, tres, wres]) => {
		const health = hres.data || [];
		const tags = tres.data || [];
		const weights = wres.data || [];
		const idx = {};
		for (const t of tags) {
			const key = t.sku + '|' + (t.marketplaceid || '');
			if (!idx[key]) idx[key] = {};
			idx[key]['tag_' + t.dimension] = t.tagCode;
			idx[key]['src_' + t.dimension] = t.source;
		}
		// 季节权重索引：按 sku 取（12个月权重10-100），用于 D 维旺淡季依据展示
		const wIdx = {};
		for (const w of weights) {
			if (!wIdx[w.sku]) wIdx[w.sku] = w;
		}
		rows.value = health.map(h => {
			const key = h.sku + '|' + (h.marketplaceid || '');
			const merged = Object.assign({}, h, idx[key] || {});
			merged.weightHint = weightHint(wIdx[h.sku]);
			return merged;
		});
		if (tagDim) rows.value = rows.value.filter(r => r['tag_' + tagDim]);
		total.value = rows.value.length;
		page.value = 1;
	}).catch(e => ElMessage.error('查询失败：' + (e.message || '未知错误')))
		.finally(() => { loading.value = false; });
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

function openEdit(row, dim) {
	editRow.value = row;
	for (const d of dims) {
		editTags[d.k] = row['tag_' + d.k] || '';
	}
	profile.goal = ''; profile.owner = ''; profile.minProfit = ''; profile.deadline = ''; profile.notes = '';
	p1StrategyApi.queryProfiles({ sku: row.sku, limit: 10 }).then(res => {
		const list = res.data || [];
		const p = list.find(x => !row.marketplaceid || x.marketplaceid === row.marketplaceid) || list[0];
		if (p) {
			profile.goal = p.goal || ''; profile.owner = p.owner || '';
			profile.minProfit = p.minProfit == null ? '' : String(p.minProfit);
			profile.deadline = p.deadline || ''; profile.notes = p.notes || '';
		}
	}).catch(() => {});
	editVisible.value = true;
}

function saveOneTag(k) {
	const code = editTags[k];
	if (!code) return;
	p1StrategyApi.saveTag({
		sku: editRow.value.sku, asin: editRow.value.asin, marketplaceid: editRow.value.marketplaceid,
		dimension: k, tagCode: code, reason: '人工在商品策略中心选择'
	}).then(res => {
		const d = res.data || {};
		if (!d.ok) { ElMessage.error('保存失败：' + (d.reason || '未知错误')); return; }
		ElMessage.success(`${k}维标签已保存并锁定${d.changed ? '（' + d.oldCode + '→' + d.tagCode + '）' : ''}`);
		editRow.value['tag_' + k] = d.tagCode;
		editRow.value['src_' + k] = 'MANUAL';
		loadData();
	}).catch(e => ElMessage.error('保存失败：' + (e.message || '未知错误')));
}

function saveProfile() {
	p1StrategyApi.saveProfile({
		sku: editRow.value.sku, asin: editRow.value.asin, marketplaceid: editRow.value.marketplaceid,
		goal: profile.goal || null, owner: profile.owner || null,
		minProfit: profile.minProfit || null, deadline: profile.deadline || null, notes: profile.notes || null
	}).then(res => {
		const d = res.data || {};
		if (!d.ok) { ElMessage.error('保存失败：' + (d.reason || '未知错误')); return; }
		ElMessage.success('经营目标已保存；重算后 F 维标签将同步更新');
	}).catch(e => ElMessage.error('保存失败：' + (e.message || '未知错误')));
}

// ===== 批量导入标签 =====
const importVisible = ref(false);
const importRows = ref([]);       // 解析出的合法结构行（发给后端）
const importPreview = ref([]);    // 预览展示行
const importResult = ref(null);
const importing = ref(false);
const failRows = computed(() => (importResult.value?.details || []).filter(d => !d.ok));

// 模板列：表头(中) → 字段名；白名单与后端 VALID_TAGS 严格一致
const tplColumns = [
	{ key: 'sku', label: 'SKU' },
	{ key: 'asin', label: 'ASIN' },
	{ key: 'marketplaceid', label: '站点ID' },
	{ key: 'dimension', label: '维度(A/B/C/D/F)' },
	{ key: 'tagCode', label: '标签代码' },
	{ key: 'reason', label: '备注' }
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
	importRows.value = [];
	importPreview.value = [];
	importResult.value = null;
}

function downloadTemplate() {
	// Sheet1 导入数据（表头 + 示例）；Sheet2 字段与合法值说明
	const dataRows = [tplColumns.map(c => c.label)];
	for (const ex of tplExamples) dataRows.push(tplColumns.map(c => ex[c.key] || ''));
	const ws1 = XLSX.utils.aoa_to_sheet(dataRows);
	ws1['!cols'] = [{ wch: 18 }, { wch: 14 }, { wch: 18 }, { wch: 18 }, { wch: 20 }, { wch: 24 }];
	const guide = [
		['商品经营标签导入模板'],
		[''],
		['填写说明'],
		['1. sku 必填；asin / marketplaceid / reason 可选。'],
		['2. dimension 只能填 A / B / C / D / F 单个字母（大小写均可）。'],
		['3. tagCode 必须与 dimension 对应；非法行会导入失败但不影响其它行。'],
		['4. 每次最多 5000 行；导入后标签 locked=1，系统重算不会覆盖。'],
		['5. 本操作只写本系统标签表，不写亚马逊、不下单。'],
		[''],
		['维度', '合法标签代码']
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
			const rows = [];
			const preview = [];
			arr.forEach((r, i) => {
				const sku = strVal(r['SKU'] ?? r['sku']);
				if (!sku) return; // 跳过空行/SKU为空，不臆造
				const row = {
					sku,
					asin: strVal(r['ASIN'] ?? r['asin']),
					marketplaceid: strVal(r['站点ID'] ?? r['marketplaceid']),
					dimension: strVal(r['维度(A/B/C/D/F)'] ?? r['dimension']),
					tagCode: strVal(r['标签代码'] || r['tagCode']),
					reason: strVal(r['备注'] || r['reason'])
				};
				rows.push(row);
				preview.push(Object.assign({ row: i + 2 }, row));
			});
			importRows.value = rows;
			importPreview.value = preview;
			if (!rows.length) ElMessage.warning('未解析到有效数据行（SKU 不能为空）');
			else ElMessage.success(`已解析 ${rows.length} 行，请确认导入`);
		} catch (err) {
			ElMessage.error('文件解析失败：' + (err.message || '未知错误'));
		}
	};
	reader.readAsArrayBuffer(raw);
}
function strVal(v) { return v == null ? '' : String(v).trim(); }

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

onMounted(() => {
	if (marketRef.value) marketRef.value.show(null, true);
	loadData();
});
</script>

<style scoped>
.main-sty { padding: 12px; }
.filter-bar { margin-bottom: 8px; }
.stat-bar { display: flex; align-items: center; gap: 16px; margin-bottom: 8px; font-size: 13px; }
.stat-bar .tip { color: #909399; flex: 1; }
.pager { margin-top: 10px; text-align: right; }
.sku-cell { display: flex; align-items: center; gap: 6px; }
.sku-thumb { width: 34px; height: 34px; object-fit: cover; border-radius: 3px; flex-shrink: 0; }
.stock-detail { font-size: 11px; color: #909399; display: flex; gap: 8px; margin-top: 2px; }
.weight-hint { font-size: 11px; color: #909399; margin-left: 4px; white-space: nowrap; }
.tag-cell { cursor: pointer; padding: 2px 4px; border-radius: 3px; }
.tag-cell:hover { background: #ecf5ff; }
.st-out { color: #f56c6c; font-weight: 600; }
.st-low { color: #e6a23c; font-weight: 600; }
.st-high { color: #409eff; }
.st-need { color: #909399; }
.st-tag { color: #303133; }
.drawer-body { padding: 4px 8px; }
.d-summary { display: flex; align-items: center; gap: 12px; font-size: 14px; margin-bottom: 8px; }
.d-summary span { color: #606266; font-size: 13px; }
.d-tip, .d-note { font-size: 12px; color: #909399; line-height: 1.6; margin-bottom: 10px; }
.d-note { margin-top: 16px; padding: 10px; background: #f4f4f5; border-radius: 4px; }
.tag-edit-row { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; }
.tag-edit-label { width: 70px; font-size: 13px; color: #606266; }
.locked-tip { font-size: 12px; color: #e6a23c; }
.imp-hint { margin-left: 10px; font-size: 12px; color: #909399; }
.imp-steps { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.imp-arrow { color: #c0c4cc; font-size: 16px; }
.imp-preview { margin-top: 14px; }
.imp-preview-tip { font-size: 12px; color: #606266; margin-bottom: 6px; }
.imp-result { margin-top: 14px; }
</style>
