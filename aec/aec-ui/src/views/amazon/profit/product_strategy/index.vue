<template>
	<div class="main-sty">
		<el-form :inline="true" :model="form" size="small" class="filter-bar">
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

		<div class="stat-bar">
			<span>共 <b>{{ total }}</b> 条</span>
			<span class="tip">可对每个 SKU 人工选择 A/B/C/D/F 标签并锁定（防重算覆盖）；标签自动进入 P2 广告决策与 P4 影子决策。NEEDS_DATA=数据不足不强行判断。</span>
		</div>

		<el-table :data="pagedRows" border stripe size="small" v-loading="loading" height="calc(100vh - 250px)">
			<el-table-column prop="sku" label="SKU" width="140" fixed />
			<el-table-column prop="asin" label="ASIN" width="130" />
			<el-table-column prop="marketplaceid" label="站点" width="110" />
			<el-table-column label="库存状态" width="110">
				<template #default="{ row }"><span :class="statusClass(row.healthStatus)">{{ row.healthStatus || '--' }}</span></template>
			</el-table-column>
			<el-table-column label="风险" width="70" align="center">
				<template #default="{ row }">
					<el-tag v-if="row.riskLevel" :type="riskType(row.riskLevel)" size="small">P{{ row.riskLevel }}</el-tag>
					<span v-else>--</span>
				</template>
			</el-table-column>
			<el-table-column v-for="d in dims" :key="d.k" :label="d.l + '标签'" width="140">
				<template #default="{ row }">
					<span :class="tagClass(row['tag_'+d.k])" @click="openEdit(row, d.k)" class="tag-cell">
						{{ tagLabel(d.k, row['tag_'+d.k]) }}
						<el-tag v-if="isManual(row, d.k)" type="warning" size="mini" effect="plain">人工</el-tag>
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
	</div>
</template>

<script>
export default { name: "商品策略中心" };
</script>
<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi';

const form = reactive({ sku: '', status: '', dimension: '' });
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

const pagedRows = computed(() => rows.value.slice((page.value - 1) * pageSize, page.value * pageSize));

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

function loadData() {
	loading.value = true;
	const tagDim = form.dimension || undefined;
	Promise.all([
		p1StrategyApi.queryHealth({ sku: form.sku || undefined, status: form.status || undefined, limit: 1000 }),
		p1StrategyApi.queryTags({ dimension: tagDim, limit: 10000 })
	]).then(([hres, tres]) => {
		const health = hres.data || [];
		const tags = tres.data || [];
		const idx = {};
		for (const t of tags) {
			const key = t.sku + '|' + (t.marketplaceid || '');
			if (!idx[key]) idx[key] = {};
			idx[key]['tag_' + t.dimension] = t.tagCode;
			idx[key]['src_' + t.dimension] = t.source;
		}
		rows.value = health.map(h => {
			const key = h.sku + '|' + (h.marketplaceid || '');
			return Object.assign({}, h, idx[key] || {});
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

onMounted(() => { loadData(); });
</script>

<style scoped>
.main-sty { padding: 12px; }
.filter-bar { margin-bottom: 8px; }
.stat-bar { display: flex; align-items: center; gap: 16px; margin-bottom: 8px; font-size: 13px; }
.stat-bar .tip { color: #909399; flex: 1; }
.pager { margin-top: 10px; text-align: right; }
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
</style>
