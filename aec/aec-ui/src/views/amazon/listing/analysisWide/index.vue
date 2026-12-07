<template>
	<div class="main-sty">
		<!-- 顶部筛选栏：沿用 analysis 页的 Group + 搜索 -->
		<div class="gird-line-head el-white-bg">
			<div class="flex-center">
				<el-space>
					<Group @change="groupChange" ref="groupRef" :init="true" />
					<el-radio-group v-model="queryParams.ftype" @change="handleQuery">
						<el-radio-button label="sku">SKU</el-radio-button>
						<el-radio-button label="asin">ASIN</el-radio-button>
						<el-radio-button label="msku">本地SKU</el-radio-button>
						<el-radio-button label="parentasin">父ASIN</el-radio-button>
					</el-radio-group>
					<el-input v-model="queryParams.search" clearable @clear="handleQuery"
						v-debounce-input="handleQuery" placeholder="请输入" class="input-with-select">
						<template #append>
							<el-button @click="handleQuery">
								<el-icon class="font-base ic-cen"><search /></el-icon>
							</el-button>
						</template>
					</el-input>
				</el-space>
			</div>
			<Helper name="产品分析" />
		</div>

		<!-- 时间段 + 对比（参考竞品：顶部日期范围 + 右上角对比选择器） -->
		<div class="period-bar el-white-bg">
			<el-select v-model="periodPreset" @change="onPeriodPreset" style="width:110px">
				<el-option label="近7天" value="7" />
				<el-option label="近15天" value="15" />
				<el-option label="近30天" value="30" />
				<el-option label="自定义" value="custom" />
			</el-select>
			<el-date-picker v-model="dateRange" type="daterange" value-format="YYYY-MM-DD"
				range-separator="~" start-placeholder="开始日期" end-placeholder="结束日期"
				:disabled-date="d => d.getTime() > Date.now()" :clearable="false" @change="onDateChange"
				style="width:250px" />
			<el-popover v-model:visible="comparePop" placement="bottom-start" :width="250" trigger="click">
				<template #reference>
					<el-button class="ic-btn">
						<span>对比</span>
						<el-icon><edit-pen /></el-icon>
					</el-button>
				</template>
				<div class="compare-pop">
					<div class="compare-title">对比方式</div>
					<el-radio-group v-model="cmpDraft" class="compare-opts">
						<el-radio value="yoy">同比</el-radio>
						<el-radio value="mom">环比</el-radio>
						<el-radio value="custom">自定义对比</el-radio>
					</el-radio-group>
					<div v-if="cmpDraft === 'custom'" class="cmp-range">
						<el-date-picker v-model="cmpRange" type="daterange" value-format="YYYY-MM-DD"
							range-separator="~" start-placeholder="对比开始" end-placeholder="对比结束"
							:disabled-date="d => d.getTime() > Date.now()" style="width:100%" />
					</div>
					<div v-if="cmpDraft === 'yoy'" class="cmp-hint">生产库无去年同期数据，同比值将显示 `-`</div>
					<div class="compare-actions">
						<el-button size="small" @click="comparePop = false">取消</el-button>
						<el-button size="small" type="primary" @click="applyCompare">确定</el-button>
					</div>
				</div>
			</el-popover>
			<el-tag v-if="compareMode !== 'none'" size="small" closable @close="clearCompare"
				class="cmp-tag">{{ compareLabel }}</el-tag>
			<el-button class="ic-btn" title="重置" @click="resetPeriod">重置</el-button>
		</div>

		<!-- 列组快捷定位 -->
		<div class="group-nav el-white-bg">
			<el-radio-group v-model="colGroup" size="small">
				<el-radio-button label="all">全部列</el-radio-button>
				<el-radio-button label="base">基础信息</el-radio-button>
				<el-radio-button label="sale">销售流量</el-radio-button>
				<el-radio-button label="ad">广告</el-radio-button>
				<el-radio-button label="profit">利润</el-radio-button>
				<el-radio-button label="stock">库存</el-radio-button>
			</el-radio-group>
			<el-button class="ic-btn" title="自定义列" @click="openColumnSet">
				<setting-two theme="outline" size="16" :strokeWidth="3" />
				<span>自定义列</span>
			</el-button>
			<span class="tip">共 {{ tableData.total }} 条 · 销售类随所选区间真实聚合（t_orders_summary），广告/利润/库存为最新快照；负面话题来自亚马逊官方Customer Feedback，仅7站点，话题级数据非商品星级</span>
		</div>

		<div class="table-wrap el-white-bg">
			<el-table ref="tableRef" :data="tableData.records" border stripe v-loading="loading"
				:summary-method="getSummaries" show-summary height="calc(100vh - 250px)"
				:default-sort="{ prop: 'suggestedReplenish', order: 'descending' }"
				@sort-change="handleSortChange">
				<!-- 动态列：由后端字段配置(显隐/顺序) + 列组快捷筛选 共同驱动 -->
				<template v-for="col in displayColumns" :key="col.prop">
					<el-table-column v-if="col.prop === 'image'" fixed="left" :label="col.title" :width="col.width">
						<template #default="{ row }">
							<el-image v-if="row.image" :src="row.image" style="width:40px;height:40px"
								:preview-src-list="[row.image]" fit="cover" />
						</template>
					</el-table-column>
					<!-- 支持对比的列：主值 + 对比变化率(红涨绿跌) -->
					<el-table-column v-else-if="cmpFields[col.prop]" :fixed="col.fixedLeft ? 'left' : false"
						:prop="col.prop" :label="dynamicLabel(col)"
						:width="Number(col.width) + (compareMode !== 'none' ? 40 : 0)"
						:sortable="col.sortable">
						<template #default="{ row }">
							<div class="cell-main">{{ col.fmt ? col.fmt(row, { property: col.prop }, row[col.prop]) : row[col.prop] }}</div>
							<div v-if="compareMode !== 'none'" class="cell-cmp">
								<span class="cmp-label">{{ compareLabel }}</span>
								<span :class="cmpClass(row, col.prop)">{{ cmpText(row, col.prop) }}</span>
							</div>
						</template>
					</el-table-column>
					<el-table-column v-else :fixed="col.fixedLeft ? 'left' : false" :prop="col.prop"
						:label="col.title" :width="col.width" :sortable="col.sortable"
						:formatter="col.fmt" show-overflow-tooltip />
				</template>
			</el-table>
			<div class="pagination-wrap">
				<el-pagination background layout="total,sizes,prev,pager,next,jumper"
					:total="tableData.total" v-model:current-page="queryParams.currentpage"
					v-model:page-size="queryParams.pagesize" :page-sizes="[20,50,100,200]"
					@size-change="handleQuery" @current-change="handleQuery" />
			</div>
		</div>
		<columnSet ref="columnSetRef" @change="loadFields" />
	</div>
</template>

<script>
export default { name: "产品分析宽表" };
</script>
<script setup>
import { Search, EditPen } from '@element-plus/icons-vue';
import { SettingTwo } from '@icon-park/vue-next';
import Group from '@/components/header/group.vue';
import Helper from '@/components/header/helper.vue';
import columnSet from '@/components/Table/column_set.vue';
import queryFieldApi from '@/api/sys/tool/queryFieldApi.js';
import { ref, reactive, toRefs, onMounted, computed, nextTick } from 'vue';
import productAnalysisWideApi from '@/api/amazon/product/productAnalysisWideApi.js';

const groupRef = ref();
const tableRef = ref();
const loading = ref(false);
const colGroup = ref('all');
const columnSetRef = ref();

// ===== 时间段 + 对比 =====
function fmtDate(d) {
	const y = d.getFullYear(), m = String(d.getMonth() + 1).padStart(2, '0'), day = String(d.getDate()).padStart(2, '0');
	return `${y}-${m}-${day}`;
}
function dateBefore(days) {
	const d = new Date(); d.setTime(d.getTime() - 3600 * 1000 * 24 * days); return d;
}
const periodPreset = ref('30');
const dateRange = ref([fmtDate(dateBefore(30)), fmtDate(dateBefore(1))]);
const comparePop = ref(false);
const cmpDraft = ref('none');       // 弹窗草稿：none/yoy/mom/custom
const compareMode = ref('none');    // 已生效：none/yoy/mom/custom
const cmpRange = ref([fmtDate(dateBefore(60)), fmtDate(dateBefore(31))]);
// 支持对比的列 -> 后端对比变化率字段
const cmpFields = {
	sales7: 'salesDelta',
	order7: 'orderDelta',
	salesAmount7: 'salesAmountDelta',
};
const compareLabel = computed(() => ({
	yoy: '同比', mom: '环比', custom: '自定义对比', none: ''
}[compareMode.value] || ''));
// 切换时间段预设
function onPeriodPreset(val) {
	if (val !== 'custom') {
		const n = Number(val);
		dateRange.value = [fmtDate(dateBefore(n)), fmtDate(dateBefore(1))];
	}
	handleQuery();
}
function onDateChange() { periodPreset.value = 'custom'; handleQuery(); }
function applyCompare() {
	if (cmpDraft.value === 'custom' && (!cmpRange.value || cmpRange.value.length !== 2)) return;
	compareMode.value = cmpDraft.value;
	comparePop.value = false;
	handleQuery();
}
function clearCompare() { compareMode.value = 'none'; cmpDraft.value = 'none'; handleQuery(); }
function resetPeriod() {
	periodPreset.value = '30';
	dateRange.value = [fmtDate(dateBefore(30)), fmtDate(dateBefore(1))];
	compareMode.value = 'none'; cmpDraft.value = 'none';
	handleQuery();
}
// 列标题：选时间段后销售类改为"区间"口径，避免"7日"误导
function dynamicLabel(col) {
	if (compareMode.value !== 'none' && cmpFields[col.prop] && periodPreset.value === 'custom') {
		return col.title.replace(/7日|15日|30日/, '区间');
	}
	return col.title;
}
// 对比值文案与颜色(中国习惯：涨红跌绿)；无数据显示 '-'
function cmpText(row, prop) {
	const delta = row[cmpFields[prop]];
	if (delta === null || delta === undefined || delta === '') return '-';
	const v = Number(delta);
	return (v > 0 ? '+' : '') + v.toFixed(2) + '%';
}
function cmpClass(row, prop) {
	const delta = row[cmpFields[prop]];
	if (delta === null || delta === undefined || delta === '') return 'cmp-flat';
	const v = Number(delta);
	return v > 0 ? 'cmp-up' : (v < 0 ? 'cmp-down' : 'cmp-flat');
}
// 字段配置的 queryname：含 "adv" 使后端走"更新同一版本"分支，保证多次保存后显隐/顺序稳定；长度<=20(char)
const FIELD_QUERY = 'advanalysiswide';

// 列元数据事实源：group 用于列组快捷筛选，fmt 用于格式化，fixedLeft 固定左侧
const COL_DEF = {
	image:{title:'图片',width:'70',group:'base',fixedLeft:true},
	name:{title:'商品名称',width:'200',group:'base',fixedLeft:true},
	sku:{title:'SKU',width:'130',group:'base',fixedLeft:true},
	asin:{title:'ASIN',width:'130',group:'base'},
	msku:{title:'本地SKU',width:'130',group:'base'},
	groupname:{title:'店铺',width:'120',group:'base'},
	marketplacename:{title:'站点',width:'110',group:'base'},
	brand:{title:'品牌',width:'110',group:'base'},
	opendate:{title:'上架日期',width:'110',group:'base'},
	price:{title:'售价',width:'100',group:'base',fmt:'money'},
	sales7:{title:'7日销量',width:'100',group:'sale',sortable:true,fmt:'int'},
	sales15:{title:'15日销量',width:'100',group:'sale',sortable:true,fmt:'int'},
	sales30:{title:'30日销量',width:'100',group:'sale',sortable:true,fmt:'int'},
	order7:{title:'7日订单量',width:'100',group:'sale',sortable:true,fmt:'int'},
	order30:{title:'30日订单量',width:'100',group:'sale',sortable:true,fmt:'int'},
	avgSalesDay:{title:'日均销量',width:'100',group:'sale',fmt:'num'},
	sessions:{title:'Sessions(7日)',width:'120',group:'sale',sortable:true,fmt:'int'},
	pv:{title:'页面浏览量PV(7日)',width:'140',group:'sale',sortable:true,fmt:'int'},
	conversionRate:{title:'转化率',width:'100',group:'sale',fmt:'pct'},
	buybox:{title:'BuyBox占比',width:'110',group:'sale',fmt:'pct'},
	unitsOrdered:{title:'订单商品数',width:'110',group:'sale',fmt:'int'},
	adImpressions:{title:'广告曝光',width:'110',group:'ad',fmt:'int'},
	adClicks:{title:'广告点击',width:'100',group:'ad',fmt:'int'},
	adCtr:{title:'点击率',width:'100',group:'ad',fmt:'pct'},
	adSpend:{title:'广告花费',width:'110',group:'ad',fmt:'money'},
	adCpc:{title:'CPC',width:'90',group:'ad',fmt:'money'},
	adSales:{title:'广告销售额',width:'120',group:'ad',fmt:'money'},
	adAcos:{title:'ACoS',width:'100',group:'ad',fmt:'pct'},
	grossProfit:{title:'毛利润',width:'110',group:'profit',sortable:true,fmt:'money'},
	grossMargin:{title:'毛利率',width:'100',group:'profit',fmt:'pct'},
	avgGrossProfit:{title:'平均毛利润',width:'120',group:'profit',fmt:'money'},
	fbaFulfillable:{title:'FBA可售',width:'100',group:'stock'},
	fbaAvailable:{title:'FBA可用',width:'100',group:'stock'},
	fbaInbound:{title:'FBA在途',width:'100',group:'stock'},
	reservedTransfers:{title:'预留转运',width:'100',group:'stock'},
	reservedProcessing:{title:'预留处理中',width:'110',group:'stock'},
	reservedCustomerOrders:{title:'预留订单',width:'100',group:'stock'},
	inboundWorking:{title:'入库处理中',width:'110',group:'stock'},
	inboundShipped:{title:'入库已发货',width:'110',group:'stock'},
	inboundReceiving:{title:'入库正在接收',width:'120',group:'stock'},
	fbaUnsellable:{title:'FBA不可售',width:'110',group:'stock'},
	researching:{title:'调查中',width:'90',group:'stock'},
	daysOfSupplyFba:{title:'FBA可售天数',width:'110',group:'stock',fmt:'num'},
	suggestedReplenish:{title:'建议补货量',width:'110',group:'stock',sortable:true},
	age0to90:{title:'0-90天',width:'100',group:'stock'},
	age91to180:{title:'91-180天',width:'110',group:'stock'},
	age181to270:{title:'181-270天',width:'115',group:'stock'},
	age271to365:{title:'271-365天',width:'115',group:'stock'},
	age365plus:{title:'365+天',width:'100',group:'stock'},
	majorNegativeTopic:{title:'主要负面话题',width:'140',group:'score'},
	negativeMentions:{title:'负面提及人数',width:'110',group:'score',fmt:'int'},
	negativeStarImpact:{title:'负面星级影响',width:'110',group:'score',fmt:'num'},
	returnCount:{title:'30日退货',width:'100',group:'score',fmt:'int'},
};

const state = reactive({
	queryParams: {
		currentpage: 1,
		pagesize: 50,
		ftype: 'sku',
		search: '',
		groupid: 'all',
		marketplaceid: '',
		// 默认按建议补货量降序展示 SKU（补货量越高越靠前）
		sort: 'suggestedReplenish',
		order: 'desc',
	},
	tableData: { records: [], total: 0 },
	fieldCols: [], // 后端字段配置(已按 findex 排序、isShow 过滤)
});
const { queryParams, tableData } = toRefs(state);

// 最终展示列 = 字段配置 ∩ 列组快捷筛选
const displayColumns = computed(() => {
	return state.fieldCols.filter(col => {
		if (colGroup.value === 'all') return true;
		if (col.group === 'base') return true; // 基础列常驻
		return col.group === colGroup.value;
	});
});

// 打开自定义列弹窗（复用项目 column_set.vue：卡片网格 + 显示开关 + 拖拽排序 + 保存）
function openColumnSet() {
	if (columnSetRef.value) columnSetRef.value.show(FIELD_QUERY);
}

// 加载后端字段配置：无勾选时显示全部(与 GlobalTable 一致的安全默认)
function loadFields() {
	queryFieldApi.getVersionFieldByUserQueryName({ queryname: FIELD_QUERY }).then(res => {
		let list = res.data || [];
		list.sort((a, b) => (a.findex || 0) - (b.findex || 0));
		const anyShown = list.some(f => f.isShow);
		const cols = [];
		list.forEach(f => {
			const def = COL_DEF[f.ffield];
			if (!def) return;
			if (anyShown && !f.isShow) return;
			cols.push({
				prop: f.ffield,
				title: def.title,
				width: f.width || def.width,
				group: def.group,
				fixedLeft: !!def.fixedLeft,
				sortable: !!def.sortable,
				fmt: fmtFor(def.fmt),
			});
		});
		state.fieldCols = cols;
		// 动态列异步加载：default-sort 在表格首次渲染时列尚未就绪，需列就绪后手动同步默认降序箭头
		nextTick(() => {
			if (tableRef.value && state.fieldCols.some(c => c.prop === 'suggestedReplenish')) {
				tableRef.value.sort('suggestedReplenish', 'descending');
			}
		});
	});
}
function fmtFor(type) {
	if (type === 'money') return fmtMoney;
	if (type === 'num') return fmtNum;
	if (type === 'int') return fmtInt;
	if (type === 'pct') return fmtPct;
	return undefined;
}

onMounted(() => {
	if (groupRef.value) groupRef.value.init(null, null);
	loadFields();
	handleQuery();
});

function groupChange(obj) {
	state.queryParams.groupid = obj.groupid || 'all';
	state.queryParams.marketplaceid = obj.marketplaceid || '';
	state.queryParams.currentpage = 1;
	handleQuery();
}

// 表头排序：Element Plus(ascending/descending/null) -> 后端 sort/order -> 重新全局查询
function handleSortChange({ prop, order }) {
	if (!prop) return;
	state.queryParams.sort = prop;
	state.queryParams.order = order === 'ascending' ? 'asc' : 'desc';
	state.queryParams.currentpage = 1;
	handleQuery();
}

function handleQuery() {
	loading.value = true;
	const params = Object.assign({}, state.queryParams);
	// 销量列复用补货建议同源的 t_product_in_order 快照口径：
	// 不对比时走 wideList —— 显示值与 ORDER BY 同源，排序全局生效；
	// 仅启用对比时才走 wideListByPeriod（区间聚合会覆盖销量，用于对比展示）。
	const usePeriod = compareMode.value !== 'none';
	if (usePeriod) {
		if (dateRange.value && dateRange.value.length === 2) {
			params.beginDate = dateRange.value[0];
			params.endDate = dateRange.value[1];
		}
		params.compareMode = compareMode.value;
		if (compareMode.value === 'custom' && cmpRange.value && cmpRange.value.length === 2) {
			params.compareBegin = cmpRange.value[0];
			params.compareEnd = cmpRange.value[1];
		}
	}
	const apiCall = usePeriod
		? productAnalysisWideApi.wideListByPeriod(params)
		: productAnalysisWideApi.wideList(params);
	apiCall.then(res => {
		state.tableData.records = (res.data && res.data.records) || [];
		state.tableData.total = (res.data && res.data.total) || 0;
	}).catch(() => {
		// 回退快照接口，保证页面可用
		return productAnalysisWideApi.wideList(params).then(res => {
			state.tableData.records = (res.data && res.data.records) || [];
			state.tableData.total = (res.data && res.data.total) || 0;
		});
	}).finally(() => { loading.value = false; });
}

// ===== 格式化 =====
function fmtMoney(row, col, val) {
	const v = val ?? row[col.property];
	return (v === null || v === undefined || v === '') ? '-' : Number(v).toFixed(2);
}
function fmtNum(row, col, val) {
	const v = val ?? row[col.property];
	return (v === null || v === undefined || v === '') ? '-' : Number(v).toFixed(1);
}
// 整数计数指标（销量/订单量/曝光/点击等）：后端为整数，不显示 .0
function fmtInt(row, col, val) {
	const v = val ?? row[col.property];
	return (v === null || v === undefined || v === '') ? '-' : Math.round(Number(v)).toLocaleString('zh-CN');
}
function fmtPct(row, col, val) {
	const v = val ?? row[col.property];
	return (v === null || v === undefined || v === '') ? '-' : Number(v).toFixed(2) + '%';
}

// ===== 汇总行：数量列求和；率值列按"先汇总分子分母再相除"重算 =====
const SUM_COLS = ['sales7','sales15','sales30','order7','order30','unitsOrdered','sessions','pv',
	'adImpressions','adClicks','adSpend','adSales','grossProfit','avgGrossProfit',
	'fbaFulfillable','fbaAvailable','fbaInbound','reservedTransfers','reservedProcessing',
	'reservedCustomerOrders','inboundWorking','inboundShipped','inboundReceiving','fbaUnsellable',
	'researching','suggestedReplenish','age0to90','age91to180','age181to270','age271to365','age365plus',
	'returnCount'];
function getSummaries({ columns, data }) {
	const sums = [];
	const sum = {};
	SUM_COLS.forEach(k => sum[k] = 0);
	let salesWeightSum = 0, marginWeightedSum = 0;
	data.forEach(r => {
		SUM_COLS.forEach(k => { const v = Number(r[k]); if (!isNaN(v)) sum[k] += v; });
		// 毛利率按销售额加权平均，与明细 margin_week 同源，避免口径不一致
		const w = Number(r.salesAmount7 || 0);
		const m = Number(r.grossMargin || 0);
		if (!isNaN(w) && !isNaN(m) && w > 0) { salesWeightSum += w; marginWeightedSum += m * w; }
	});
	columns.forEach((col, idx) => {
		const p = col.property;
		if (idx === 0) { sums[idx] = '合计'; return; }
		if (SUM_COLS.includes(p)) { sums[idx] = fmtNumRaw(sum[p]); return; }
		// 率值按"先汇总分子分母再相除"整体重算
		if (p === 'grossMargin') { sums[idx] = salesWeightSum ? (marginWeightedSum / salesWeightSum).toFixed(2) + '%' : '-'; return; }
		if (p === 'adAcos') { sums[idx] = sum.adSales ? (sum.adSpend / sum.adSales * 100).toFixed(2) + '%' : '-'; return; }
		if (p === 'adCtr') { sums[idx] = sum.adImpressions ? (sum.adClicks / sum.adImpressions * 100).toFixed(2) + '%' : '-'; return; }
		if (p === 'adCpc') { sums[idx] = sum.adClicks ? (sum.adSpend / sum.adClicks).toFixed(2) : '-'; return; }
		if (p === 'conversionRate') { sums[idx] = sum.sessions ? (sum.order7 / sum.sessions * 100).toFixed(2) + '%' : '-'; return; }
		sums[idx] = '';
	});
	return sums;
}
function fmtNumRaw(v) { return (v === null || v === undefined || isNaN(v)) ? '' : Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 1 }); }
</script>

<style scoped="scoped">
.main-sty { padding: 0; }
.gird-line-head { display: flex; justify-content: space-between; align-items: center; padding: 12px 16px; }
.period-bar { display: flex; align-items: center; gap: 10px; padding: 8px 16px; margin-top: 8px; flex-wrap: wrap; }
.period-bar .ic-btn { display: inline-flex; align-items: center; gap: 4px; }
.period-bar .cmp-tag { margin-left: 4px; }
.group-nav { display: flex; align-items: center; gap: 16px; padding: 8px 16px; margin-top: 4px; }
.group-nav .tip { color: var(--el-text-color-secondary); font-size: 12px; margin-left: auto; }
.group-nav .ic-btn { display: inline-flex; align-items: center; gap: 4px; }
.table-wrap { margin-top: 8px; padding: 8px 12px; }
.pagination-wrap { display: flex; justify-content: flex-end; padding: 12px 0; }
/* 对比弹窗 */
.compare-pop { padding: 4px; }
.compare-title { font-size: 13px; font-weight: 600; margin-bottom: 10px; }
.compare-opts { display: flex; flex-direction: column; gap: 8px; }
.cmp-range { margin-top: 12px; }
.cmp-hint { margin-top: 10px; font-size: 12px; color: var(--el-color-warning); }
.compare-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 14px; }
/* 单元格对比值：中国习惯 涨红跌绿 */
.cell-main { line-height: 1.3; }
.cell-cmp { font-size: 11px; line-height: 1.3; margin-top: 2px; white-space: nowrap; }
.cmp-label { color: var(--el-text-color-secondary); margin-right: 3px; }
.cmp-up { color: #d9001b; font-weight: 600; }
.cmp-down { color: #16a34a; font-weight: 600; }
.cmp-flat { color: var(--el-text-color-placeholder); }
</style>
