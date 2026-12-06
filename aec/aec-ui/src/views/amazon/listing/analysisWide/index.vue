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
			<span class="tip">共 {{ tableData.total }} 条 · 指标口径复用生产商品分析（销售/流量/广告为7日窗口，库存/评分为最新快照）</span>
		</div>

		<div class="table-wrap el-white-bg">
			<el-table :data="tableData.records" border stripe v-loading="loading"
				:summary-method="getSummaries" show-summary height="calc(100vh - 250px)"
				:default-sort="{ prop: 'suggestedReplenish', order: 'descending' }">
				<!-- 基础信息（固定左侧） -->
				<el-table-column v-if="showGroup('base')" fixed="left" label="图片" width="70">
					<template #default="{ row }">
						<el-image v-if="row.image" :src="row.image" style="width:40px;height:40px"
							:preview-src-list="[row.image]" fit="cover" />
					</template>
				</el-table-column>
				<el-table-column v-if="showGroup('base')" fixed="left" prop="name" label="商品名称" width="200" show-overflow-tooltip />
				<el-table-column v-if="showGroup('base')" fixed="left" prop="sku" label="SKU" width="130" />
				<el-table-column v-if="showGroup('base')" prop="asin" label="ASIN" width="130" />
				<el-table-column v-if="showGroup('base')" prop="msku" label="本地SKU" width="130" />
				<el-table-column v-if="showGroup('base')" prop="groupname" label="店铺" width="120" />
				<el-table-column v-if="showGroup('base')" prop="marketplacename" label="站点" width="110" />
				<el-table-column v-if="showGroup('base')" prop="brand" label="品牌" width="110" />
				<el-table-column v-if="showGroup('base')" prop="opendate" label="上架日期" width="110" />
				<el-table-column v-if="showGroup('base')" prop="price" label="售价" width="100" :formatter="fmtMoney" />

				<!-- 销售 -->
				<el-table-column v-if="showGroup('sale')" label="销售/流量" align="center">
					<el-table-column prop="sales7" label="7日销量" width="100" sortable />
					<el-table-column prop="sales15" label="15日销量" width="100" sortable />
					<el-table-column prop="sales30" label="30日销量" width="100" sortable />
					<el-table-column prop="order7" label="7日订单量" width="100" sortable />
					<el-table-column prop="order30" label="30日订单量" width="100" sortable />
					<el-table-column prop="avgSalesDay" label="日均销量" width="100" :formatter="fmtNum" />
					<el-table-column prop="sessions" label="Sessions(7日)" width="120" sortable />
					<el-table-column prop="pv" label="页面浏览量PV(7日)" width="140" :formatter="fmtNum" sortable />
					<el-table-column prop="conversionRate" label="转化率" width="100" :formatter="fmtPct" />
					<el-table-column prop="buybox" label="BuyBox占比" width="110" :formatter="fmtPct" />
					<el-table-column prop="unitsOrdered" label="订单商品数" width="110" />
				</el-table-column>

				<!-- 广告 -->
				<el-table-column v-if="showGroup('ad')" label="广告" align="center">
					<el-table-column prop="adImpressions" label="广告曝光" width="110" :formatter="fmtNum" />
					<el-table-column prop="adClicks" label="广告点击" width="100" :formatter="fmtNum" />
					<el-table-column prop="adCtr" label="点击率" width="100" :formatter="fmtPct" />
					<el-table-column prop="adSpend" label="广告花费" width="110" :formatter="fmtMoney" />
					<el-table-column prop="adCpc" label="CPC" width="90" :formatter="fmtMoney" />
					<el-table-column prop="adSales" label="广告销售额" width="120" :formatter="fmtMoney" />
					<el-table-column prop="adAcos" label="ACoS" width="100" :formatter="fmtPct" />
				</el-table-column>

				<!-- 利润 -->
				<el-table-column v-if="showGroup('profit')" label="利润" align="center">
					<el-table-column prop="grossProfit" label="毛利润" width="110" :formatter="fmtMoney" sortable />
					<el-table-column prop="grossMargin" label="毛利率" width="100" :formatter="fmtPct" />
					<el-table-column prop="avgGrossProfit" label="平均毛利润" width="120" :formatter="fmtMoney" />
				</el-table-column>

				<!-- 库存 -->
				<el-table-column v-if="showGroup('stock')" label="库存" align="center">
					<el-table-column prop="fbaFulfillable" label="FBA可售" width="100" />
					<el-table-column prop="fbaAvailable" label="FBA可用" width="100" />
					<el-table-column prop="fbaInbound" label="FBA在途" width="100" />
					<el-table-column prop="reservedTransfers" label="预留转运" width="100" />
					<el-table-column prop="reservedProcessing" label="预留处理中" width="110" />
					<el-table-column prop="reservedCustomerOrders" label="预留订单" width="100" />
					<el-table-column prop="inboundWorking" label="入库处理中" width="110" />
					<el-table-column prop="inboundShipped" label="入库已发货" width="110" />
					<el-table-column prop="inboundReceiving" label="入库正在接收" width="120" />
					<el-table-column prop="fbaUnsellable" label="FBA不可售" width="110" />
					<el-table-column prop="researching" label="调查中" width="90" />
					<el-table-column prop="daysOfSupplyFba" label="FBA可售天数" width="110" :formatter="fmtNum" />
					<el-table-column prop="suggestedReplenish" label="建议补货量" width="110" />
					<el-table-column label="库龄(0-90)" width="110">
						<el-table-column prop="age0to90" label="0-90天" width="100" />
					</el-table-column>
					<el-table-column prop="age91to180" label="91-180天" width="110" />
					<el-table-column prop="age181to270" label="181-270天" width="115" />
					<el-table-column prop="age271to365" label="271-365天" width="115" />
					<el-table-column prop="age365plus" label="365+天" width="100" />
				</el-table-column>

				<!-- 评分/退货 -->
				<el-table-column v-if="showGroup('all')" label="评分/退货" align="center">
					<el-table-column prop="rating" label="评分" width="90" />
					<el-table-column prop="reviewCount" label="Review数" width="100" />
					<el-table-column prop="returnCount" label="30日退货" width="100" />
				</el-table-column>
			</el-table>
			<div class="pagination-wrap">
				<el-pagination background layout="total,sizes,prev,pager,next,jumper"
					:total="tableData.total" v-model:current-page="queryParams.currentpage"
					v-model:page-size="queryParams.pagesize" :page-sizes="[20,50,100,200]"
					@size-change="handleQuery" @current-change="handleQuery" />
			</div>
		</div>
	</div>
</template>

<script>
export default { name: "产品分析宽表" };
</script>
<script setup>
import { Search } from '@element-plus/icons-vue';
import Group from '@/components/header/group.vue';
import Helper from '@/components/header/helper.vue';
import { ref, reactive, toRefs, onMounted } from 'vue';
import productAnalysisWideApi from '@/api/amazon/product/productAnalysisWideApi.js';

const groupRef = ref();
const loading = ref(false);
const colGroup = ref('all');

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
});
const { queryParams, tableData } = toRefs(state);

// 列组显示控制
function showGroup(g) {
	if (colGroup.value === 'all') return true;
	if (g === 'base') return true; // 基础列常驻
	return colGroup.value === g || (colGroup.value === 'sale' && g === 'sale');
}

onMounted(() => {
	if (groupRef.value) groupRef.value.init(null, null);
	handleQuery();
});

function groupChange(obj) {
	state.queryParams.groupid = obj.groupid || 'all';
	state.queryParams.marketplaceid = obj.marketplaceid || '';
	state.queryParams.currentpage = 1;
	handleQuery();
}

function handleQuery() {
	loading.value = true;
	productAnalysisWideApi.wideList(state.queryParams).then(res => {
		state.tableData.records = (res.data && res.data.records) || [];
		state.tableData.total = (res.data && res.data.total) || 0;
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
	'reviewCount','returnCount'];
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
.group-nav { display: flex; align-items: center; gap: 16px; padding: 8px 16px; margin-top: 8px; }
.group-nav .tip { color: var(--el-text-color-secondary); font-size: 12px; }
.table-wrap { margin-top: 8px; padding: 8px 12px; }
.pagination-wrap { display: flex; justify-content: flex-end; padding: 12px 0; }
</style>
