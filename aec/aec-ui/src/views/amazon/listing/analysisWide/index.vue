<template>
	<div class="main-sty">
		<!-- 顶部筛选栏：沿用 analysis 页的 Group + 搜索 -->
		<div class="gird-line-head el-white-bg">
			<div class="flex-center">
				<el-space>
					<Group @change="groupChange" ref="groupRef" :init="true" />
					<el-radio-group v-model="queryParams.groupBy" @change="onGroupByChange" class="dim-switch">
						<el-radio-button label="sku" title="按子SKU逐行查看">SKU</el-radio-button>
						<el-radio-button label="parentsku" title="按父SKU(本地SKU)聚合查看，可加指标求和、率值重算">父SKU</el-radio-button>
					</el-radio-group>
					<el-divider direction="vertical" />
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
			<Helper name="销售利润" />
		</div>

		<!-- 时间段 + 对比 + 列组：合并为单行，整体两行布局 -->
		<div class="period-bar el-white-bg">
			<el-select v-model="periodPreset" @change="onPeriodPreset" style="width:100px">
				<el-option label="近7天" value="7" />
				<el-option label="近15天" value="15" />
				<el-option label="近30天" value="30" />
				<el-option label="自定义" value="custom" />
			</el-select>
			<el-date-picker v-model="dateRange" type="daterange" value-format="YYYY-MM-DD"
				range-separator="~" start-placeholder="开始日期" end-placeholder="结束日期"
				:disabled-date="d => d.getTime() > Date.now()" :clearable="false" @change="onDateChange"
				style="width:215px" />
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
					<div class="compare-actions">
						<el-button size="small" @click="comparePop = false">取消</el-button>
						<el-button size="small" type="primary" @click="applyCompare">确定</el-button>
					</div>
				</div>
			</el-popover>
			<el-tag v-if="compareMode !== 'none'" size="small" closable @close="clearCompare"
				class="cmp-tag">{{ compareLabel }}</el-tag>
			<el-button class="ic-btn" title="重置" @click="resetPeriod">重置</el-button>
			<span class="bar-sep"></span>
			<el-radio-group v-model="colGroup" size="small" class="group-switch">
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
		</div>

		<div class="table-wrap el-white-bg">
			<el-table ref="tableRef" :data="tableData.records" border stripe v-loading="loading"
				:summary-method="getSummaries" show-summary height="calc(100vh - 250px)"
				:default-sort="{ prop: 'sales7', order: 'descending' }"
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
						<template #header>
							<span class="col-header">
								<span>{{ dynamicLabel(col) }}</span>
								<el-tooltip v-if="FORMULA[col.prop]" effect="dark" placement="top">
									<template #content><div class="formula-tip">{{ FORMULA[col.prop] }}</div></template>
									<el-icon class="formula-icon"><QuestionFilled /></el-icon>
								</el-tooltip>
							</span>
						</template>
						<template #default="{ row }">
							<div class="cell-main">{{ col.fmt ? col.fmt(row, { property: col.prop }, row[col.prop]) : row[col.prop] }}</div>
							<!-- 仅当该行该列存在真实对比变化率时才展示；无数据不渲染，绝不编造 -->
							<div v-if="hasCmp(row, col.prop)" class="cell-cmp">
								<span class="cmp-label">{{ compareLabel }}</span>
								<span :class="cmpClass(row, col.prop)">{{ cmpText(row, col.prop) }}</span>
							</div>
						</template>
					</el-table-column>
					<!-- [利润诊断] 最终利润/利润率两列：值为空时显示可点击缺口标签，展开看缺什么+引导补录 -->
				<el-table-column v-else-if="['finalProfit','finalMargin'].includes(col.prop)"
						:fixed="col.fixedLeft ? 'left' : false" :prop="col.prop"
						:label="col.title" :width="col.width" :sortable="col.sortable">
						<template #header>
							<span class="col-header">
								<span>{{ col.title }}</span>
								<el-tooltip v-if="FORMULA[col.prop]" effect="dark" placement="top">
									<template #content><div class="formula-tip">{{ FORMULA[col.prop] }}</div></template>
									<el-icon class="formula-icon"><QuestionFilled /></el-icon>
								</el-tooltip>
							</span>
						</template>
						<template #default="{ row }">
							<span v-if="row[col.prop] !== null && row[col.prop] !== undefined && row[col.prop] !== ''"
								class="cell-main">{{ col.fmt ? col.fmt(row, { property: col.prop }, row[col.prop]) : row[col.prop] }}</span>
							<el-popover v-else placement="top" :width="280" trigger="click">
								<template #reference>
									<span class="profit-gap-tag" :title="diagnosisText(row)">- <el-icon><QuestionFilled /></el-icon></span>
								</template>
							<div class="profit-diagnosis">
								<div class="pd-title">最终利润未算出 · {{ row.sku || row.msku || '' }}</div>
								<div class="pd-reason">{{ diagnosisText(row) }}</div>
								<div class="pd-detail" v-if="row.profitMissingItems">
									缺失/估算项：<b>{{ row.profitMissingItems }}</b><br/>
									采购参考价：<b>{{ row.localCost != null ? row.localCost : '未填' }}</b>
								</div>
								<div class="pd-hint" v-if="row.profitDiagnosis === 'missing_settlement'">最终利润取结算真实财务数据并按赛狐口径扣除全部可分摊费用；未结算到的 SKU 不补零、不估算（可在结算报表拉取后刷新）。</div>
								<div class="pd-actions">
									<el-button size="small" @click="handleQuery">刷新</el-button>
									<el-button size="small" v-if="row.profitDiagnosis !== 'missing_settlement'" type="primary" @click="gotoMaterial(row)">去补录成本</el-button>
								</div>
							</div>
							</el-popover>
						</template>
					</el-table-column>
					<el-table-column v-else :fixed="col.fixedLeft ? 'left' : false" :prop="col.prop"
						:label="col.title" :width="col.width" :sortable="col.sortable" :formatter="col.fmt" show-overflow-tooltip>
						<template #header>
							<span class="col-header">
								<span>{{ col.title }}</span>
								<el-tooltip v-if="FORMULA[col.prop]" effect="dark" placement="top">
									<template #content><div class="formula-tip">{{ FORMULA[col.prop] }}</div></template>
									<el-icon class="formula-icon"><QuestionFilled /></el-icon>
								</el-tooltip>
							</span>
						</template>
					</el-table-column>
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
export default { name: "销售利润" };
</script>
<script setup>
import { Search, EditPen, QuestionFilled } from '@element-plus/icons-vue';
import { ElMessage } from 'element-plus';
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
// 是否存在真实对比变化率：后端仅在对比期有数据且非0时给出 delta；无数据一律不展示
function hasCmp(row, prop) {
	if (compareMode.value === 'none' || !cmpFields[prop]) return false;
	const delta = row[cmpFields[prop]];
	return delta !== null && delta !== undefined && delta !== '' && !isNaN(Number(delta));
}
// 对比值文案与颜色(中国习惯：涨红跌绿)；仅在 hasCmp 为真时调用，展示真实变化率
function cmpText(row, prop) {
	const v = Number(row[cmpFields[prop]]);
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
	name:{title:'商品名称',width:'200',group:'base',fixedLeft:true,sortable:true},
	sku:{title:'SKU',width:'130',group:'base',fixedLeft:true,sortable:true},
	asin:{title:'ASIN',width:'130',group:'base',sortable:true},
	msku:{title:'本地SKU',width:'130',group:'base',sortable:true},
	groupname:{title:'店铺',width:'120',group:'base',sortable:true},
	marketplacename:{title:'站点',width:'110',group:'base',sortable:true},
	brand:{title:'品牌',width:'110',group:'base',sortable:true},
	opendate:{title:'上架日期',width:'110',group:'base',sortable:true},
	price:{title:'售价',width:'100',group:'base',fmt:'money',sortable:true},
	sales7:{title:'7日销量',width:'100',group:'sale',sortable:true,fmt:'int'},
	sales15:{title:'15日销量',width:'100',group:'sale',sortable:true,fmt:'int'},
	sales30:{title:'30日销量',width:'100',group:'sale',sortable:true,fmt:'int'},
	order7:{title:'7日订单量',width:'100',group:'sale',sortable:true,fmt:'int'},
	order30:{title:'30日订单量',width:'100',group:'sale',sortable:true,fmt:'int'},
	avgSalesDay:{title:'日均销量',width:'100',group:'sale',sortable:true,fmt:'num'},
	sessions:{title:'Sessions(7日)',width:'120',group:'sale',sortable:true,fmt:'int'},
	pv:{title:'页面浏览量PV(7日)',width:'140',group:'sale',sortable:true,fmt:'int'},
	conversionRate:{title:'转化率',width:'100',group:'sale',sortable:true,fmt:'pct'},
	buybox:{title:'BuyBox占比',width:'110',group:'sale',sortable:true,fmt:'pct'},
	unitsOrdered:{title:'订单商品数',width:'110',group:'sale',sortable:true,fmt:'int'},
	adImpressions:{title:'广告曝光',width:'110',group:'ad',sortable:true,fmt:'int'},
	adClicks:{title:'广告点击',width:'100',group:'ad',sortable:true,fmt:'int'},
	adCtr:{title:'点击率',width:'100',group:'ad',sortable:true,fmt:'ratio'},
	adSpend:{title:'广告花费',width:'110',group:'ad',sortable:true,fmt:'money'},
	adCpc:{title:'CPC',width:'90',group:'ad',sortable:true,fmt:'money'},
	adSales:{title:'广告销售额',width:'120',group:'ad',sortable:true,fmt:'money'},
	adAcos:{title:'ACoS',width:'100',group:'ad',sortable:true,fmt:'ratio'},
	finalProfit:{title:'最终利润',width:'120',group:'profit',sortable:true,fmt:'money'},
	finalMargin:{title:'利润率',width:'100',group:'profit',sortable:true,fmt:'marginPct'},
	fbaFulfillable:{title:'FBA可售',width:'100',group:'stock',sortable:true},
	fbaAvailable:{title:'FBA可用',width:'100',group:'stock',sortable:true},
	fbaInbound:{title:'FBA在途',width:'100',group:'stock',sortable:true},
	reservedTransfers:{title:'预留转运',width:'100',group:'stock',sortable:true},
	reservedProcessing:{title:'预留处理中',width:'110',group:'stock',sortable:true},
	reservedCustomerOrders:{title:'预留订单',width:'100',group:'stock',sortable:true},
	inboundWorking:{title:'入库处理中',width:'110',group:'stock',sortable:true},
	inboundShipped:{title:'入库已发货',width:'110',group:'stock',sortable:true},
	inboundReceiving:{title:'入库正在接收',width:'120',group:'stock',sortable:true},
	fbaUnsellable:{title:'FBA不可售',width:'110',group:'stock',sortable:true},
	researching:{title:'调查中',width:'90',group:'stock',sortable:true},
	daysOfSupplyFba:{title:'FBA可售天数',width:'110',group:'stock',sortable:true,fmt:'num'},
	suggestedReplenish:{title:'建议补货量',width:'110',group:'stock',sortable:true},
	age0to90:{title:'0-90天',width:'100',group:'stock',sortable:true},
	age91to180:{title:'91-180天',width:'110',group:'stock',sortable:true},
	age181to270:{title:'181-270天',width:'115',group:'stock',sortable:true},
	age271to365:{title:'271-365天',width:'115',group:'stock',sortable:true},
	age365plus:{title:'365+天',width:'100',group:'stock',sortable:true},
	majorNegativeTopic:{title:'主要负面话题',width:'140',group:'score',sortable:true},
	negativeMentions:{title:'负面提及人数',width:'110',group:'score',sortable:true,fmt:'int'},
	negativeStarImpact:{title:'负面星级影响',width:'110',group:'score',sortable:true,fmt:'num'},
	returnCount:{title:'30日退货',width:'100',group:'score',sortable:true,fmt:'int'},
};

// 涉及公式计算的列 -> 表头问号悬停展示的口径说明(与后端SQL口径保持一致)
const FORMULA = {
	sales7:'7日销量：近7天（today-9 ~ today-2）订单商品数之和，取自销售汇总快照 t_product_in_order',
	sales15:'15日销量：近15天订单商品数之和，取自销售汇总快照 t_product_in_order',
	sales30:'30日销量：近30天订单商品数之和，取自销售汇总快照 t_product_in_order',
	order7:'7日订单量：近7天订单数之和，取自销售汇总快照 t_product_in_order',
	order30:'30日订单量：近30天订单数之和，取自销售汇总快照 t_product_in_order',
	avgSalesDay:'日均销量：商品主档维护的日均销量（可自定义公式），非本页实时计算',
	sessions:'Sessions（访客数）：近7天会话数之和，取自亚马逊「销售和流量」报表；注意亚马逊对流量数据有结算延迟，未结算日期为 0',
	pv:'页面浏览量PV：近7天 Page Views 之和，取自亚马逊「销售和流量」报表；与 Sessions 同口径同时间窗，未结算日期为 0',
	conversionRate:'转化率 = 近7天订单商品数(Units Ordered) ÷ 近7天 Sessions × 100%',
	buybox:'BuyBox占比 = 近7天 Featured Offer(Buy Box) 百分比的均值',
	unitsOrdered:'订单商品数：近7天 Units Ordered 之和，取自亚马逊「销售和流量」报表',
	adCtr:'点击率 = 广告点击量 ÷ 广告曝光量 × 100%（近7天广告快照）',
	adCpc:'CPC（单次点击成本）= 广告花费 ÷ 广告点击量（近7天广告快照）',
	adAcos:'ACoS = 广告花费 ÷ 广告销售额 × 100%（近7天广告快照）',
	finalProfit:'最终利润 = 统一销售利润引擎的「运营贡献利润」(赛狐口径)：结算净收入(已含佣金/FBA/退款/促销/税) − 采购成本(FIFO优先) − 头程 − 广告(分摊优先) − 优惠券 − 仓储服务 − 清算/预留分摊 − 其他本地费 − VAT；所有能分摊到SKU的费用全部扣除，店铺级费用不分摊故不扣。缺采购成本显示缺口，不补零。',
	finalMargin:'利润率 = 最终利润 ÷ 净销售收入 × 100%（与最终利润同源同币种）；净收入≤0 或无结算数据显示 --',
	fbaAvailable:'FBA可用 = FBA可售(afn_fulfillable_quantity) + 预留转运 + 预留处理中',
	fbaInbound:'FBA在途 = 入库处理中 + 入库已发货 + 入库正在接收',
	daysOfSupplyFba:'FBA可售天数 = FBA可用库存 ÷ 加权日均销量；加权日均 = 30日销量×0.2/30 + 7日销量×0.5/7 + 15日销量×0.3/15（EU站点取同SKU EU均值）',
	suggestedReplenish:'建议补货量 = 补货结果表 t_replenish_result 的 final_qty（与补货页口径一致，已计入淡旺季影响因子）',
	age0to90:'库龄0-90天：FBA库存计划报告 inv_age_0_to_90_days',
	age91to180:'库龄91-180天：FBA库存计划报告 inv_age_91_to_180_days',
	age181to270:'库龄181-270天：FBA库存计划报告 inv_age_181_to_270_days',
	age271to365:'库龄271-365天：FBA库存计划报告 inv_age_271_to_365_days',
	age365plus:'库龄365+天：FBA库存计划报告 inv_age_365_plus_days',
	negativeStarImpact:'负面星级影响：亚马逊官方 Customer Feedback 话题级数据（仅7站点，非商品星级）',
	returnCount:'30日退货数：近30天退货数量，取自销售汇总快照 t_product_in_order',
};

const state = reactive({
	queryParams: {
		currentpage: 1,
		pagesize: 50,
		ftype: 'sku',
		groupBy: 'sku',
		search: '',
		groupid: 'all',
		marketplaceid: '',
		// 默认按 7 日销量降序展示（建议补货量源数据稀疏，不适合做默认排序）
		sort: 'sales7',
		order: 'desc',
	},
	tableData: { records: [], total: 0 },
	fieldCols: [], // 后端字段配置(已按 findex 排序、isShow 过滤)
});
const { queryParams, tableData } = toRefs(state);

// 最终展示列 = 字段配置 ∩ 列组快捷筛选；父SKU模式下 SKU 列标题改为"父SKU"
const displayColumns = computed(() => {
	const parentSku = state.queryParams.groupBy === 'parentsku';
	return state.fieldCols.filter(col => {
		if (colGroup.value === 'all') return true;
		if (col.group === 'base') return true; // 基础列常驻
		return col.group === colGroup.value;
	}).map(col => (parentSku && col.prop === 'sku')
		? Object.assign({}, col, { title: '父SKU' }) : col);
});

// 切换 SKU / 父SKU 聚合维度：重置到第一页并重查
function onGroupByChange() {
	state.queryParams.currentpage = 1;
	handleQuery();
}

// 打开自定义列弹窗（复用项目 column_set.vue：卡片网格 + 显示开关 + 拖拽排序 + 保存）
function openColumnSet() {
	if (columnSetRef.value) columnSetRef.value.show(FIELD_QUERY);
}

// 旧利润列 → 新统一引擎列：保持用户已保存的自定义列顺序/显隐，无需改数据库配置表
const FIELD_ALIAS = { grossProfit: 'finalProfit', grossMargin: 'finalMargin', avgGrossProfit: null };
function makeCol(prop, def, width) {
	return { prop, title: def.title, width: width || def.width, group: def.group,
		fixedLeft: !!def.fixedLeft, sortable: !!def.sortable, fmt: fmtFor(def.fmt) };
}
// 加载后端字段配置：无勾选时显示全部(与 GlobalTable 一致的安全默认)
function loadFields() {
	queryFieldApi.getVersionFieldByUserQueryName({ queryname: FIELD_QUERY }).then(res => {
		let list = res.data || [];
		list.sort((a, b) => (a.findex || 0) - (b.findex || 0));
		const anyShown = list.some(f => f.isShow);
		const cols = [];
		let hasFinalProfit = false;
		list.forEach(f => {
			// 旧 prop 映射：grossProfit→finalProfit，grossMargin→finalMargin，avgGrossProfit 丢弃
			let prop = f.ffield;
			if (Object.prototype.hasOwnProperty.call(FIELD_ALIAS, prop)) {
				prop = FIELD_ALIAS[prop];
				if (prop === null) return; // 平均毛利润列下线
			}
			if (prop === 'finalProfit') hasFinalProfit = true;
			const def = COL_DEF[prop];
			if (!def) return;
			if (anyShown && !f.isShow) return;
			cols.push(makeCol(prop, def, f.width));
		});
		// 兼容兜底：若历史字段配置表完全没有利润列，补一个默认"最终利润+利润率"列组
		if (!hasFinalProfit && !anyShown) {
			cols.push(makeCol('finalProfit', COL_DEF.finalProfit));
			cols.push(makeCol('finalMargin', COL_DEF.finalMargin));
		}
		state.fieldCols = cols;
		// 动态列异步加载：default-sort 在表格首次渲染时列尚未就绪，需列就绪后手动同步默认降序箭头
		nextTick(() => {
			if (tableRef.value && state.fieldCols.some(c => c.prop === 'sales7')) {
				tableRef.value.sort('sales7', 'descending');
			}
		});
	});
}
function fmtFor(type) {
	if (type === 'money') return fmtMoney;
	if (type === 'num') return fmtNum;
	if (type === 'int') return fmtInt;
	if (type === 'pct') return fmtPct;
	if (type === 'ratio') return fmtRatio;
	if (type === 'marginPct') return fmtMarginPct;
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

// ===== 最终利润缺口诊断 =====
// 后端统一引擎已返回 profitMissingItems / profitEstimated / localCost，前端据实展示缺口原因，不臆造数据
const DIAGNOSIS_TEXT = {
	ok: '已按统一引擎赛狐口径算出最终利润',
	missing_settlement: '该 SKU 暂无结算财务数据（结算报表仅覆盖部分站点，且存在结算延迟）；按规范不补零、不估算，故显示 -',
	missing_cost: '缺本地采购成本：ERP 物料未填采购价且无 FIFO 成本，无法计算最终利润',
	other: '最终利润计算所需的采购/头程等成本项不完整，按规范标缺口不补零'
};
function diagnosisText(row) {
	if (row.profitMissingItems) return '缺失/估算项：' + row.profitMissingItems + '；按规范不补零、不臆造。';
	return DIAGNOSIS_TEXT[row.profitDiagnosis] || '最终利润计算数据不足';
}
function gotoMaterial(row) {
	const sku = row.msku || row.sku || '';
	if (navigator.clipboard && sku) {
		navigator.clipboard.writeText(sku).catch(() => {});
	}
	ElMessage.success('已复制本地SKU「' + sku + '」，请到「ERP 产品管理」按此SKU补录采购成本与尺寸');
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
// 小数比例字段（ACOS/CTR 源值如 0.0893=8.93%）：先 ×100 再格式化；不区分 0 与缺失由调用方数据决定
function fmtRatio(row, col, val) {
	const v = val ?? row[col.property];
	return (v === null || v === undefined || v === '') ? '-' : (Number(v) * 100).toFixed(2) + '%';
}
// 利润率（统一引擎口径）：无结算数据或净销售收入<=0 时显示 '--'，符合唯一公式规范
function fmtMarginPct(row, col, val) {
	const v = val ?? row[col.property];
	return (v === null || v === undefined || v === '') ? '--' : Number(v).toFixed(2) + '%';
}

// ===== 汇总行：数量列求和；率值列按"先汇总分子分母再相除"重算 =====
const SUM_COLS = ['sales7','sales15','sales30','order7','order30','unitsOrdered','sessions','pv',
	'adImpressions','adClicks','adSpend','adSales','finalProfit',
	'fbaFulfillable','fbaAvailable','fbaInbound','reservedTransfers','reservedProcessing',
	'reservedCustomerOrders','inboundWorking','inboundShipped','inboundReceiving','fbaUnsellable',
	'researching','suggestedReplenish','age0to90','age91to180','age181to270','age271to365','age365plus',
	'returnCount'];
function getSummaries({ columns, data }) {
	const sums = [];
	const sum = {};
	SUM_COLS.forEach(k => sum[k] = 0);
	data.forEach(r => {
		SUM_COLS.forEach(k => { const v = Number(r[k]); if (!isNaN(v)) sum[k] += v; });
	});
	columns.forEach((col, idx) => {
		const p = col.property;
		if (idx === 0) { sums[idx] = '合计'; return; }
		if (SUM_COLS.includes(p)) { sums[idx] = fmtNumRaw(sum[p]); return; }
		// 利润率为统一引擎口径，前端无 Σ最终利润/Σ净收入 分母，无法按"先汇总分子分母再相除"给出可信合计率。
		// 算术平均会让小销售额 SKU 与大销售额 SKU 等权、误导经营判断，故合计行统一显示 '--'（NEEDS_DATA）。
		if (p === 'finalMargin') { sums[idx] = '--'; return; }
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
.dim-switch { margin-right: 2px; }
.period-bar { display: flex; align-items: center; gap: 10px; padding: 8px 16px; margin-top: 8px; flex-wrap: nowrap; }
.period-bar .ic-btn { display: inline-flex; align-items: center; gap: 4px; flex-shrink: 0; }
.period-bar .cmp-tag { margin-left: 0; }
.period-bar .bar-sep { width: 1px; height: 20px; background: var(--el-border-color); margin: 0 4px; flex-shrink: 0; }
.period-bar .group-switch { flex-shrink: 0; }
.table-wrap { margin-top: 8px; padding: 8px 12px; }
.pagination-wrap { display: flex; justify-content: flex-end; padding: 12px 0; }
/* 对比弹窗 */
.compare-pop { padding: 4px; }
.compare-title { font-size: 13px; font-weight: 600; margin-bottom: 10px; }
.compare-opts { display: flex; flex-direction: column; gap: 8px; }
.cmp-range { margin-top: 12px; }
.cmp-hint { margin-top: 10px; font-size: 12px; color: var(--el-color-warning); }
.compare-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 14px; }
/* 表头公式问号：与截图样式一致，鼠标悬停展示具体计算公式 */
.col-header { display: inline-flex; align-items: center; gap: 4px; }
.formula-icon { color: var(--el-text-color-placeholder); cursor: help; font-size: 13px; }
.formula-icon:hover { color: var(--el-color-primary); }
.formula-tip { max-width: 340px; line-height: 1.6; font-size: 12px; white-space: normal; }
/* 单元格对比值：中国习惯 涨红跌绿 */
.cell-main { line-height: 1.3; }
.cell-cmp { font-size: 11px; line-height: 1.3; margin-top: 2px; white-space: nowrap; }
.cmp-label { color: var(--el-text-color-secondary); margin-right: 3px; }
.cmp-up { color: #d9001b; font-weight: 600; }
.cmp-down { color: #16a34a; font-weight: 600; }
.cmp-flat { color: var(--el-text-color-placeholder); }
/* 毛利缺口诊断：值为空时显示可点击的问号标签 */
.profit-gap-tag { color: var(--el-text-color-placeholder); cursor: pointer; display: inline-flex; align-items: center; gap: 2px; }
.profit-gap-tag:hover { color: var(--el-color-primary); }
.profit-diagnosis { font-size: 13px; line-height: 1.6; }
.profit-diagnosis .pd-title { font-weight: 600; margin-bottom: 6px; }
.profit-diagnosis .pd-reason { color: var(--el-color-warning); margin-bottom: 8px; }
.profit-diagnosis .pd-detail { background: var(--el-fill-color-light); padding: 8px; border-radius: 4px; margin-bottom: 8px; }
.profit-diagnosis .pd-hint { color: var(--el-text-color-secondary); font-size: 12px; margin-bottom: 8px; }
.profit-diagnosis .pd-actions { display: flex; justify-content: flex-end; gap: 8px; }
</style>
