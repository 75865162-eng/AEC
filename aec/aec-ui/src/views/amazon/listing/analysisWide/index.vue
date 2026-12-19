<template>
	<div class="main-sty">
		<!-- 顶部筛选：分组 + 赛狐统计维度 + 搜索 -->
		<div class="gird-line-head el-white-bg">
			<div class="flex-center">
				<el-space wrap>
					<Group @change="groupChange" ref="groupRef" :init="true" />
					<el-divider direction="vertical" />
					<span class="bar-label">统计维度</span>
					<el-radio-group v-model="queryParams.dim" @change="onDimChange" class="dim-switch">
						<el-radio-button v-for="d in DIMS" :key="d.value" :label="d.value">{{ d.label }}</el-radio-button>
					</el-radio-group>
					<el-input v-model="queryParams.search" clearable @clear="handleQuery" @keyup.enter="handleQuery"
						placeholder="搜索 ASIN / MSKU / SKU / 标题 / 店铺 / 业务员" style="width:300px">
						<template #append>
							<el-button @click="handleQuery"><el-icon><Search /></el-icon></el-button>
						</template>
					</el-input>
				</el-space>
			</div>
			<Helper name="销售利润" />
		</div>

		<!-- 时间段 + 列组 + 对账 -->
		<div class="period-bar el-white-bg">
			<el-select v-model="periodPreset" @change="onPeriodPreset" style="width:100px">
				<el-option label="近7天" value="7" />
				<el-option label="近15天" value="15" />
				<el-option label="近30天" value="30" />
				<el-option label="自定义" value="custom" />
			</el-select>
			<el-date-picker v-model="dateRange" type="daterange" value-format="YYYY-MM-DD"
				range-separator="~" start-placeholder="开始日期" end-placeholder="结束日期"
				:disabled-date="d => d.getTime() > Date.now()" :clearable="false"
				@change="onDateChange" style="width:230px" />
			<el-button class="ic-btn" @click="resetPeriod">重置</el-button>
			<span class="bar-sep"></span>
			<el-radio-group v-model="colGroup" size="small" class="group-switch">
				<el-radio-button label="all">全部字段</el-radio-button>
				<el-radio-button label="core">利润与收入</el-radio-button>
				<el-radio-button label="fee">费用与成本</el-radio-button>
				<el-radio-button label="base">基础信息</el-radio-button>
			</el-radio-group>
			<ColumnSetting :columns="profitColumns" @update:columns="updateProfitColumns" @reset="resetProfitColumns" />
			<el-button class="ic-btn" size="small" @click="openRecon">口径与对账 12 条</el-button>
			<span class="period-hint">口径：{{ queryParams.beginDate }} ~ {{ queryParams.endDate }}（下单日 stat_date）｜{{ formulaVer }}｜订单/退款按发生日，成本按有效订单件数</span>
		</div>

		<div class="table-wrap el-white-bg">
			<el-table ref="tableRef" :data="records" border stripe v-loading="loading"
				:row-key="row => row.rowKey" :tree-props="{ children: 'children' }"
				:row-class-name="rowClassName"
				:summary-method="getSummaries" show-summary height="calc(100vh - 215px)"
				:default-sort="{ prop: 'profit', order: 'descending' }"
				@row-click="onRowClick"
				@sort-change="handleSortChange" class="profit-table">
				<template v-for="col in displayCols" :key="col.prop">
					<el-table-column :prop="col.prop" :label="col.title" :width="col.width"
						:fixed="col.fixed || false" :align="col.align || 'left'"
						:sortable="col.sortable ? 'custom' : false" show-overflow-tooltip>
						<template #header>
							<span class="col-header">
								<span>{{ col.title }}</span>
								<el-tooltip v-if="FORMULA[col.prop]" effect="dark" placement="top" :show-after="0">
									<template #content><div class="formula-tip">{{ FORMULA[col.prop] }}</div></template>
									<el-icon class="formula-icon"><QuestionFilled /></el-icon>
								</el-tooltip>
							</span>
						</template>
						<template #default="{ row }">
							<template v-if="col.prop === 'imageUrl'">
								<el-image v-if="row.imageUrl" :src="row.imageUrl" :preview-src-list="[row.imageUrl]"
									fit="cover" style="width:52px;height:52px" :hide-on-click-modal="true">
									<template #error><span class="cell-null">无图</span></template>
								</el-image>
								<span v-else class="cell-null">-</span>
							</template>
							<template v-else-if="col.prop === 'profit'">
								<span v-if="row.profit !== null && row.profit !== undefined" class="profit-link"
									title="点击查看毛利润构成明细（28 项）" @click.stop="openDetail(row)">{{ fmtMoney(row.profit) }}<el-icon class="profit-detail-arrow"><Right /></el-icon></span>
								<span v-else class="cell-null" title="区间无任何公式项金额，按口径保持空值不补零">-</span>
							</template>
							<template v-else>
								<span :class="cellClass(col, row)">
									{{ fmtCell(col, row[col.prop]) }}
								</span>
							</template>
						</template>
					</el-table-column>
				</template>
			</el-table>
			<div class="pagination-wrap">
				<el-pagination background layout="total,sizes,prev,pager,next,jumper"
					:total="total" v-model:current-page="queryParams.currentpage"
					v-model:page-size="queryParams.pagesize" :page-sizes="[20,50,100,200]"
					@size-change="handleQuery" @current-change="handleQuery" />
			</div>
		</div>

		<!-- 毛利润构成明细（赛狐 28 项公式） -->
		<el-drawer v-model="profitDetailVisible" size="700px" direction="rtl" :with-header="false"
			class="profit-detail-drawer">
			<div class="pdd-wrap" v-if="profitDetailRow">
				<div class="pdd-head">
					<div class="pdd-title">SKU 毛利润构成明细</div>
					<div class="pdd-sub">{{ detailSubTitle }}
						<span v-if="meta.formulaVersion"> · {{ meta.formulaVersion }}</span></div>
					<el-button class="pdd-close" text circle @click="profitDetailVisible = false"><el-icon><EditPen /></el-icon></el-button>
				</div>
				<div class="pdd-section">
					<div class="pdd-hero">
						<div class="pdd-hero-label">毛利润（赛狐口径 · 28 项公式，费用入库为负，公式只做加法）
							<el-tooltip :show-after="0" content="ASIN 行 = G0+G1+G2 可归因费用；店铺级 G3 费用不摊入 ASIN，仅在店铺维度计入"><el-icon><QuestionFilled /></el-icon></el-tooltip>
						</div>
						<div class="pdd-hero-value" :class="Number(profitDetailRow.profit) < 0 ? 'neg' : ''">{{ fmtMoney(profitDetailRow.profit) }}</div>
						<div class="pdd-hero-meta">
							销售额 <b>{{ fmtMoney(profitDetailRow.salePrice) }}</b>
							<span class="pdd-sep">|</span> 毛利率 <b>{{ fmtPct(profitDetailRow.profitRate) }}</b>
							<span class="pdd-sep">|</span> 净销售额 <b>{{ fmtMoney(profitDetailRow.salesPriceNet) }}</b>
							<span class="pdd-sep">|</span> 数据周期 <b>{{ queryParams.beginDate }} ~ {{ queryParams.endDate }}（下单日 stat_date）</b>
							<span class="pdd-sep">|</span> 费用口径 <b>已结算取 SETTLED 实际，未结算/待发货订单按 SKU 预估费率 EST 补足</b>
						</div>
					</div>
					<div class="pdd-table">
						<div class="pdd-row pdd-row-head"><span>28 项公式字段（字段级 26 项，otherPriceAmount 含拒付/A-Z/其他费 3 项）</span><span>金额</span><span>方向</span></div>
						<template v-for="item in handbookProfitRows" :key="item.key">
							<div class="pdd-row" :class="item.sign === '+' ? 'pdd-income' : 'pdd-cost'">
								<span class="pdd-item">{{ item.name }} <span class="pdd-key">{{ item.key }}</span></span>
								<span class="pdd-amt">{{ item.val == null ? '-' : fmtMoney(item.val) }}</span>
								<span class="pdd-note">{{ item.sign === '+' ? '加项' : (item.sign === '±' ? '±金额' : '减项') }}</span>
							</div>
						</template>
					</div>
				</div>
				<div class="pdd-disclaimer">口径：统一下单日 stat_date 区间聚合；有效订单（非取消/非多渠道，含 Pending 待发货）的销售额、税费、促销、礼品包装、买家运费取订单报表；采购/头程按本地产品 SKU 单位成本 × 有效订单件数并按站点币种折算；佣金/配送费已结算取实际、未结算（含 Pending）按 SKU 预估费率 EST 补足；缺失保持 “-”、不补零、不臆造。</div>
			</div>
		</el-drawer>

		<!-- 口径与对账：12 条 + 店铺级 G3 汇总 -->
		<el-drawer v-model="reconVisible" size="860px" direction="rtl" :with-header="false" class="recon-drawer">
			<div class="recon-wrap">
				<div class="pdd-head">
					<div class="pdd-title">口径与对账（{{ queryParams.beginDate }} ~ {{ queryParams.endDate }}）</div>
					<div class="pdd-sub">时间基准：订单报表下单日 stat_date（站点本地时间）｜公式：{{ formulaVer }}（28 项加项）｜对账为全账套口径（不随顶部店铺/站点筛选变化）</div>
					<el-button class="pdd-close" text circle @click="reconVisible = false"><el-icon><EditPen /></el-icon></el-button>
				</div>
				<div class="pdd-section" v-if="shopSummary">
					<div class="pdd-section-title">店铺 vs ASIN 恒等式</div>
					<div class="recon-cards">
						<div class="recon-card"><span>Σ ASIN 毛利润</span><b>{{ fmtPlain(shopSummary.asinProfit) }}</b></div>
						<div class="recon-card"><span>G3 店铺级费用（不摊）</span><b>{{ fmtPlain(shopSummary.g3Profit) }}</b></div>
						<div class="recon-card highlight"><span>店铺经营利润</span><b>{{ fmtPlain(shopSummary.shopProfit) }}</b></div>
						<div class="recon-card"><span>区间销售额 salePrice</span><b>{{ fmtPlain(shopSummary.salePrice) }}</b></div>
					</div>
					<div class="pdd-hint-inline" v-if="shopSummary.noSaleFee != null" style="margin-top:6px">
						口径勾稽：店铺经营利润 = ΣASIN 毛利润 + G3 店铺级费用（G3 不摊 ASIN）；无销售额 ASIN 的费用行已按 28 项公式计入其行毛利润（费用净额 {{ fmtPlain(shopSummary.noSaleFee) }}）。
					</div>
				</div>
				<div class="pdd-section">
					<div class="pdd-section-title">对账验收 12 条 <span class="pdd-hint-inline">（PASS 通过 / FAIL 不通过 / SKIP 未接入或数据不足）</span></div>
					<el-table :data="reconRows" border size="small" v-loading="reconLoading">
						<el-table-column prop="checkCode" label="#" width="46" />
						<el-table-column prop="checkName" label="检查项" width="210" />
						<el-table-column prop="status" label="状态" width="78">
							<template #default="{ row }">
								<el-tag :type="row.status === 'PASS' ? 'success' : (row.status === 'FAIL' ? 'danger' : 'info')" size="small">{{ row.status }}</el-tag>
							</template>
						</el-table-column>
						<el-table-column prop="detail" label="说明" min-width="280" show-overflow-tooltip />
					</el-table>
				</div>
				<div class="pdd-section" v-if="shopSummary">
					<div class="pdd-section-title">G3 店铺级费用明细 <span class="pdd-hint-inline">（仅店铺维度，不摊到 ASIN）</span></div>
					<el-table :data="shopSummary.g3Detail || []" border size="small">
						<el-table-column prop="feeName" label="费用项" min-width="190" />
						<el-table-column prop="formulaField" label="公式字段" width="150" />
						<el-table-column prop="amount" label="金额" width="110">
							<template #default="{ row }">{{ fmtPlain(row.amount) }}</template>
						</el-table-column>
						<el-table-column prop="allocMethod" label="分摊" width="80" />
					</el-table>
				</div>
			</div>
		</el-drawer>
	</div>
</template>

<script>
export default { name: "销售利润" };
</script>
<script setup>
import { Search, EditPen, QuestionFilled, Right } from '@element-plus/icons-vue';
import { ElMessage } from 'element-plus';
import Group from '@/components/header/group.vue';
import Helper from '@/components/header/helper.vue';
import { ref, reactive, toRefs, onMounted, computed } from 'vue';
import productAnalysisWideApi from '@/api/amazon/product/productAnalysisWideApi.js';
import ColumnSetting from '@/components/Table/column_setting.vue';
import { useColumnSetting } from '@/components/Table/useColumnSetting.js';

const groupRef = ref();
const tableRef = ref();
const loading = ref(false);
const colGroup = ref('all');

// ===== 统计维度（对标赛狐销售利润：ASIN / 父ASIN / MSKU / SKU / 店铺 / 业务员 / 开发员）=====
const DIMS = [
	{ value: 'asin', label: 'ASIN' },
	{ value: 'parentasin', label: '父ASIN' },
	{ value: 'msku', label: 'MSKU' },
	{ value: 'sku', label: 'SKU' },
	{ value: 'shop', label: '店铺' },
	{ value: 'salesman', label: '业务员' },
	{ value: 'developer', label: '开发员' },
];

// ===== 时间段 =====
function fmtDate(d) {
	const y = d.getFullYear(), m = String(d.getMonth() + 1).padStart(2, '0'), day = String(d.getDate()).padStart(2, '0');
	return `${y}-${m}-${day}`;
}
function dateBefore(days) { const d = new Date(); d.setTime(d.getTime() - 3600 * 1000 * 24 * days); return d; }
const periodPreset = ref('30');
const dateRange = ref([fmtDate(dateBefore(30)), fmtDate(dateBefore(1))]);
function onPeriodPreset(val) {
	if (val !== 'custom') {
		const n = Number(val);
		dateRange.value = [fmtDate(dateBefore(n)), fmtDate(dateBefore(1))];
	}
	handleQuery();
}
function onDateChange() { periodPreset.value = 'custom'; handleQuery(); }
function resetPeriod() {
	periodPreset.value = '30';
	dateRange.value = [fmtDate(dateBefore(30)), fmtDate(dateBefore(1))];
	state.queryParams.currentpage = 1;
	handleQuery();
}

// ===== 字段定义（赛狐 73 字段口径；kind: money/int/pct/text）=====
// group: base 基础信息 / profit 利润 / income 收入 / order 支出-订单 / refund 退款 / comp 赔偿 / ad 支出-广告 / expense 支出 / cost 商品成本 / custom 自定义费
const COLUMNS = [
	{ prop: 'imageUrl', title: '图片', width: 92, group: 'base', kind: 'image', fixed: true },
	{ prop: 'dimLabel', title: '统计维度值', width: 150, group: 'base', kind: 'text', fixed: true, sortable: true },
	{ prop: 'title', title: '商品名称', width: 220, group: 'base', kind: 'text' },
	{ prop: 'asin', title: 'ASIN', width: 125, group: 'base', kind: 'text', sortable: true },
	{ prop: 'parentAsin', title: '父ASIN', width: 125, group: 'base', kind: 'text' },
	{ prop: 'mskuList', title: 'MSKU', width: 130, group: 'base', kind: 'text' },
	{ prop: 'skuList', title: 'SKU', width: 130, group: 'base', kind: 'text' },
	{ prop: 'shopNameList', title: '店铺/站点', width: 150, group: 'base', kind: 'text' },
	{ prop: 'brands', title: '商品品牌', width: 100, group: 'base', kind: 'text' },
	{ prop: 'userNameList', title: '业务员', width: 100, group: 'base', kind: 'text' },
	{ prop: 'mainDevNameList', title: '开发员/归属人', width: 120, group: 'base', kind: 'text' },
	{ prop: 'labels', title: '产品标签', width: 100, group: 'base', kind: 'text' },
	{ prop: 'categoryName', title: '分类', width: 100, group: 'base', kind: 'text' },
	{ prop: 'available', title: 'FBA可售', width: 95, group: 'base', kind: 'int', align: 'right', sortable: true },

	{ prop: 'profit', title: '毛利润', width: 130, group: 'profit', kind: 'money', align: 'right', sortable: true },
	{ prop: 'profitRate', title: '毛利率', width: 100, group: 'profit', kind: 'pct', align: 'right', sortable: true },
	{ prop: 'profitRateNet', title: '净销售额毛利率', width: 130, group: 'profit', kind: 'pct', align: 'right' },
	{ prop: 'avgProfit', title: '平均毛利润', width: 110, group: 'profit', kind: 'money', align: 'right' },

	{ prop: 'salePrice', title: '销售额', width: 115, group: 'income', kind: 'money', align: 'right', sortable: true },
	{ prop: 'salesPriceNet', title: '净销售额', width: 115, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'salePriceNoTax', title: '不含税销售额', width: 120, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'salePriceAvg', title: '平均售价', width: 105, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'orderNum', title: '订单量', width: 95, group: 'income', kind: 'int', align: 'right', sortable: true },
	{ prop: 'saleNum', title: '销量', width: 90, group: 'income', kind: 'int', align: 'right', sortable: true },
	{ prop: 'channelSaleNum', title: '多渠道销量', width: 105, group: 'income', kind: 'int', align: 'right' },
	{ prop: 'evaluationSaleNum', title: '测评销量', width: 95, group: 'income', kind: 'int', align: 'right' },
	{ prop: 'promotionPrice', title: '促销折扣', width: 105, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'giftWrapAmount', title: '礼品包装费', width: 105, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'shippingChargeAmount', title: '买家运费', width: 100, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'taxPrice', title: '税费', width: 95, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'paymentMethodFeeAmount', title: 'COD', width: 95, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'regulatoryFeeAmount', title: '监管费', width: 95, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'otherPriceIncomeAmount', title: '其他收入', width: 100, group: 'income', kind: 'money', align: 'right' },
	{ prop: 'deferredAmount', title: '延迟中金额', width: 110, group: 'income', kind: 'money', align: 'right' },

	{ prop: 'withheldTaxAmount', title: '商城征税', width: 100, group: 'order', kind: 'money', align: 'right' },
	{ prop: 'shippingPrice', title: '物流配送费', width: 110, group: 'order', kind: 'money', align: 'right' },
	{ prop: 'shippingPercent', title: '物流配送费占比', width: 125, group: 'order', kind: 'pct', align: 'right' },
	{ prop: 'amazonCommissionPrice', title: '销售佣金', width: 105, group: 'order', kind: 'money', align: 'right' },
	{ prop: 'amazonCommissionPercent', title: '销售佣金占比', width: 120, group: 'order', kind: 'pct', align: 'right' },
	{ prop: 'digitalServicesFeeAmount', title: '数字服务费', width: 105, group: 'order', kind: 'money', align: 'right' },
	{ prop: 'shippingChargebackAmount', title: '买家运费扣除', width: 115, group: 'order', kind: 'money', align: 'right' },
	{ prop: 'giftwrapChargebackAmount', title: '礼品包装费扣除', width: 130, group: 'order', kind: 'money', align: 'right' },
	{ prop: 'costOfPointsGrantedAmount', title: '积分', width: 90, group: 'order', kind: 'money', align: 'right' },
	{ prop: 'orderOtherPriceAmount', title: '订单其他费', width: 105, group: 'order', kind: 'money', align: 'right' },

	{ prop: 'refundNum', title: '退款量', width: 90, group: 'refund', kind: 'int', align: 'right' },
	{ prop: 'refundPercent', title: '退款率', width: 95, group: 'refund', kind: 'pct', align: 'right' },
	{ prop: 'refundPrice', title: '退款', width: 105, group: 'refund', kind: 'money', align: 'right' },
	{ prop: 'refundPricePercent', title: '退款占比', width: 100, group: 'refund', kind: 'pct', align: 'right' },
	{ prop: 'purchaseRefundNum', title: '订购时间内退款量', width: 140, group: 'refund', kind: 'int', align: 'right' },
	{ prop: 'purchaseRefundPrice', title: '订购时间内退款金额', width: 150, group: 'refund', kind: 'money', align: 'right' },

	{ prop: 'compensationAmount', title: '赔偿', width: 95, group: 'comp', kind: 'money', align: 'right' },

	{ prop: 'adTotalCost', title: '广告花费', width: 105, group: 'ad', kind: 'money', align: 'right' },
	{ prop: 'adTotalCostPercent', title: '广告花费占比', width: 115, group: 'ad', kind: 'pct', align: 'right' },
	{ prop: 'adTotalSale', title: '广告销售额', width: 110, group: 'ad', kind: 'money', align: 'right' },
	{ prop: 'adTotalOrderNum', title: '广告订单量', width: 105, group: 'ad', kind: 'int', align: 'right' },
	{ prop: 'adTotalOrderNumPercent', title: '广告订单量占比', width: 125, group: 'ad', kind: 'pct', align: 'right' },
	{ prop: 'promotionTotalAmount', title: '推广费', width: 100, group: 'ad', kind: 'money', align: 'right' },
	{ prop: 'promotionAmountPercent', title: '推广费占比', width: 105, group: 'ad', kind: 'pct', align: 'right' },

	{ prop: 'storageFeeAmount', title: '仓储费', width: 95, group: 'expense', kind: 'money', align: 'right' },
	{ prop: 'storageFeeAmountPercent', title: '仓储费占比', width: 110, group: 'expense', kind: 'pct', align: 'right' },
	{ prop: 'serviceFeeAmount', title: '服务费', width: 95, group: 'expense', kind: 'money', align: 'right' },
	{ prop: 'revenueAmount', title: '清算', width: 95, group: 'expense', kind: 'money', align: 'right' },
	{ prop: 'otherPriceAmount', title: '其他费', width: 95, group: 'expense', kind: 'money', align: 'right' },

	{ prop: 'purchaseCost', title: '采购成本', width: 105, group: 'cost', kind: 'money', align: 'right' },
	{ prop: 'avgPurchaseCost', title: '平均采购成本', width: 120, group: 'cost', kind: 'money', align: 'right' },
	{ prop: 'purchaseCostPercent', title: '采购成本占比', width: 115, group: 'cost', kind: 'pct', align: 'right' },
	{ prop: 'headTripPrice', title: '头程费用', width: 105, group: 'cost', kind: 'money', align: 'right' },
	{ prop: 'avgHeadTripPrice', title: '平均头程费用', width: 120, group: 'cost', kind: 'money', align: 'right' },
	{ prop: 'headTripPricePercent', title: '头程费用占比', width: 115, group: 'cost', kind: 'pct', align: 'right' },
	{ prop: 'commodityCost', title: '商品成本', width: 105, group: 'cost', kind: 'money', align: 'right' },
	{ prop: 'commodityCostPercent', title: '商品成本占比', width: 115, group: 'cost', kind: 'pct', align: 'right' },

	{ prop: 'evaluationFee', title: '测评费用', width: 100, group: 'custom', kind: 'money', align: 'right' },
	{ prop: 'customAsinFee', title: '商品自定义费用', width: 125, group: 'custom', kind: 'money', align: 'right' },
	{ prop: 'customShopFee', title: '店铺自定义费用', width: 125, group: 'custom', kind: 'money', align: 'right' },
];

// 自定义列设置：复用本地商品(erp/baseinfo/material)同款组件，按本机浏览器持久化隐藏/排序
const PROFIT_COLUMN_META = COLUMNS.map(c => ({ prop: c.prop, label: c.title, locked: !!c.fixed }));
const {
	columns: profitColumns,
	visibleColumns: visibleProfitColumns,
	updateColumns: updateProfitColumns,
	resetColumns: resetProfitColumns,
} = useColumnSetting('amazon:listing:analysisWide:profit', PROFIT_COLUMN_META);

// 表头口径提示（赛狐手册字段定义；缺失/未接入字段明确标注）
const FORMULA = {
	imageUrl: '商品主图：取自商品主档图片（t_picture），经统一图片服务转为可访问 URL（同全站图片列规则），为当前快照（不参与聚合）。',
	dimLabel: '当前统计维度值：ASIN / 父ASIN / MSKU / SKU / 店铺（分组名 · 站点）/ 业务员 / 开发员。',
	title: '商品名称：商品主档标题（当前快照，DIM 维度）。',
	asin: 'ASIN：订单行/商品主档 ASIN（DIM 维度，不参与数值聚合）。',
	parentAsin: '父ASIN：商品主档 parentAsin，缺失时回退 ASIN（DIM 维度）。',
	mskuList: 'MSKU：本地 SKU（t_product_in_opt.msku，缺失回退平台 SKU）；同维度下多个 MSKU 以逗号拼接（TEXT_AGG）。',
	skuList: 'SKU：平台卖家 SKU（订单行 sku）；同维度下多个 SKU 以逗号拼接（TEXT_AGG）。',
	shopNameList: '店铺/站点：授权店铺分组名 + 站点名（一个店铺 = sellerId + marketplace 组合）。',
	brands: '商品品牌：商品主档 brand（当前快照，DIM 维度）。',
	userNameList: '业务员：商品归属人（t_product_in_opt.owner → 用户账号），未配置显示「未分配」。',
	mainDevNameList: '开发员/业绩归属人：t_product_in_opt.operator → 用户账号，未配置显示「未分配」。',
	labels: '产品标签：站内标签（当前账套未接入标签数据，显示 “-”）。',
	categoryName: '分类：站内分类树（当前账套未配置分类数据，显示 “-”）。',
	available: 'FBA可售：FBA 库存快照 afn_fulfillable_quantity（当前最新快照，半可加字段，不跨期 SUM）。',
	profit: '毛利润 = 28 项公式之和：销售额 + 退款(负) + 促销折扣(负) + 礼品包装费 + 买家运费 + 税费 + 商城征税(负) + 物流配送费(负) + 销售佣金(负) + 买家运费扣除(负) + 礼品包装费扣除(负) + 积分(负) + COD(负) + 订单其他费(负) + 其他费(拒付/A-Z/账户调整，按金额方向) + 赔偿 + 广告花费(负) + 推广费(负) + 仓储费(负) + 服务费(负) + 清算 ± + 采购成本(负) + 头程费用(负) + 测评费用(负) + ASIN自定义费用 ± + 店铺自定义费用(仅店铺维度)。按订单报表下单日 stat_date 聚合（有效订单非取消/非多渠道，含 Pending）；ASIN 行仅含 G0/G1/G2，店铺行叠加 G3；任一公式项有值即按 28 项加总（仅有费用的行毛利润为负，不隐藏）；无任何公式项时保持空值不补零；比率类字段分母 ≤0 时为空。',
	profitRate: '毛利率 = 毛利润 profit ÷ 销售额 salePrice × 100%（Σ分子 ÷ Σ分母重算，区间/多行合计不按行均值平均）。',
	profitRateNet: '净销售额毛利率 = 毛利润 profit ÷ 净销售额 salesPriceNet × 100%。',
	avgProfit: '平均毛利润 = 毛利润 profit ÷ 销量 saleNum（均值重算，不取行均值平均）。',
	salePrice: '销售额 salePrice = Σ 有效订单行 item_price（订单报表；非取消/非多渠道，含 Pending 待发货）。与销量/订单量同源同区间（下单日 stat_date）。',
	salesPriceNet: '净销售额 salesPriceNet = 销售额 − 商品折扣(item-promotion-discount) + FBM 买家运费（仅 FBM/MFN 订单的 shipping-price）；G0 订单行口径。',
	salePriceNoTax: '不含税销售额 salePriceNoTax：含税站点（UK/DE/FR/IT/ES/NL/SE/PL/BE/IN/JP）= 销售额 − 商品税(item-tax)；其余站点 = 销售额。',
	salePriceAvg: '平均售价 salePriceAvg = 净销售额 salesPriceNet ÷ 销量 saleNum（均值重算）。',
	orderNum: '订单量 orderNum：按当前统计维度 COUNT(DISTINCT amazon_order_id)，有效订单（非取消/非多渠道，含 Pending）；订单量不可 SUM 日单量，一单多 ASIN 时 ΣASIN 订单量 > 店铺订单量。',
	saleNum: '销量 saleNum = Σ 有效订单行 quantity（订单报表；非取消/非多渠道，含 Pending）。',
	channelSaleNum: '多渠道销量 channelSaleNum = Non-Amazon 多渠道订单（非取消）件数；多渠道订单/移除不在销售额与利润口径内，此列仅展示。',
	evaluationSaleNum: '测评销量：站内测评订单销量；当前账套未接入测评模块，显示 “-”。',
	promotionPrice: '促销折扣 promotionPrice = −(item-promotion-discount + ship-promotion-discount)（商品折扣 + 运费折扣，费用为负）；有效订单全量计入。',
	giftWrapAmount: '礼品包装费 giftWrapAmount = Σ gift-wrap-price（买家支付的礼品包装费）。',
	shippingChargeAmount: '买家运费 shippingChargeAmount = Σ shipping-price（买家支付的运费，按 FBA/FBM 拆分）。',
	taxPrice: '税费 taxPrice = Σ(item-tax + shipping-tax + gift-wrap-tax)（买家支付的销售税，含税站点商品税在利润中已含在销售额内，不重复计）。',
	paymentMethodFeeAmount: 'COD（货到付款手续费）= Σ CODCharge/CODItemCharge/CODTax（结算金额行）；当前账套无此类流水，显示 “-”。',
	regulatoryFeeAmount: '监管费 regulatoryFeeAmount = Σ RegulatoryFee 金额行；当前账套无此类流水，显示 “-”。',
	otherPriceIncomeAmount: '其他收入 otherPriceIncomeAmount = Σ 18 类正项收入金额行（结算/财务事件）；当前账套无此类流水，显示 “-”。',
	deferredAmount: '延迟中金额 deferredAmount：账户资金口径 DEFERRED 交易金额（无 SKU 维度，仅店铺维度展示，不进毛利润）；当前账套无此类流水，显示 “-”。',
	withheldTaxAmount: '商城征税 withheldTaxAmount = 平台代扣代缴税（MarketplaceFacilitatorTax 等 12 类，费用为负）；与税费同源配比，净税额为 0。',
	shippingPrice: '物流配送费 shippingPrice = FBA 配送费/Pick&Pack（已结算取 SETTLED 实际；未结算含 Pending 按 SKU 预估费率 EST 补足，缺省回退历史结算均值/件，费用为负）。',
	shippingPercent: '物流配送费占比 = 物流配送费 shippingPrice ÷ 销售额 salePrice × 100%。',
	amazonCommissionPrice: '销售佣金 amazonCommissionPrice = 结算 Order/Commission 实际值（未结算含 Pending 按 SKU 预估佣金率 EST 补足，缺省 15%，费用为负）；退款退回佣金计入 refundPrice。',
	amazonCommissionPercent: '销售佣金占比 = 销售佣金 amazonCommissionPrice ÷ 销售额 salePrice × 100%。',
	digitalServicesFeeAmount: '数字服务费 digitalServicesFeeAmount = Σ DigitalServicesFee（DST，费用为负）；当前账套无此类流水，显示 “-”。',
	shippingChargebackAmount: '买家运费扣除 shippingChargebackAmount = Σ 结算 Order/ShippingChargeback（Amazon 收回买家支付的运费，费用为负）。',
	giftwrapChargebackAmount: '礼品包装费扣除 giftwrapChargebackAmount = Σ 结算 Order/GiftwrapChargeback（费用为负）。',
	costOfPointsGrantedAmount: '积分 costOfPointsGrantedAmount = Σ CostOfPointsGranted（日本站积分成本，费用为负）；当前账套无此类流水，显示 “-”。',
	orderOtherPriceAmount: '订单其他费 orderOtherPriceAmount = 结算订单级其他费用（Variable closing fee 等 19 类，费用为负）。',
	refundNum: '退款量 refundNum = 退货报表（t_amz_returns_report）按退货日去重件数；结算 Refund 行 quantity_purchased 为 NULL，暂以退货报表件数计，退款金额以 refundPrice 为准。',
	refundPercent: '退款率 refundPercent = 退款量 refundNum ÷ 销量 saleNum × 100%（分子退款日口径、分母下单日口径，赛狐原样）。',
	refundPrice: '退款 refundPrice = 结算 Refund 交易 9 类金额行之和（Principal/Tax/Shipping/Promotion/Commission/RefundCommission/ShippingChargeback/Other 等，含退回佣金/税冲回与退款管理费），按退款结算日 posted_date 归集；净额为负。',
	refundPricePercent: '退款占比 refundPricePercent = 退款金额 refundPrice ÷ 销售额 salePrice × 100%。',
	purchaseRefundNum: '订购时间内退款量 purchaseRefundNum：退货件数按原订单下单日归集（与退款量 refundNum 互斥，不可相加）。',
	purchaseRefundPrice: '订购时间内退款金额 purchaseRefundPrice = 退款金额按原订单下单日归集（与 refundPrice 互斥，不可相加，不进毛利润）。',
	compensationAmount: '赔偿 compensationAmount = FBA 库存赔偿（丢件/破损，含追回负数），带 SKU 落 ASIN，否则落店铺。',
	adTotalCost: '广告花费 adTotalCost = SP 广告商品日表 cost 按广告日 bydate 归因（已归因落 SKU，未归因落 G3 店铺维度）；当前仅接入 SP。',
	adTotalCostPercent: '广告花费占比 adTotalCostPercent = 广告花费 adTotalCost ÷ 销售额 salePrice × 100%。',
	adTotalSale: '广告销售额 adTotalSale = SP 广告商品 7 天归因销售额（spAdvertisedProduct 报表 sales7d）之和，含同 SKU 与跨 SKU 归因；按广告 SKU + 广告日聚合，仅展示不进收入。',
	adTotalOrderNum: '广告订单量 adTotalOrderNum = SP 广告商品 7 天归因订单量（spAdvertisedProduct 报表 unitsSoldClicks7d）之和，按广告 SKU + 广告日聚合，仅展示不进收入。',
	adTotalOrderNumPercent: '广告订单量占比 = 广告订单量 adTotalOrderNum ÷ 订单量 orderNum × 100%。',
	promotionTotalAmount: '推广费 promotionTotalAmount = 优惠券费(Coupon Fee)/秒杀费/Vine 报名费等促销费用（按天摊或事件日归集，费用为负）。',
	promotionAmountPercent: '推广费占比 promotionAmountPercent = 推广费 promotionTotalAmount ÷ 销售额 salePrice × 100%。',
	storageFeeAmount: '仓储费 storageFeeAmount = 月仓储/长期仓储费，按 G1 分摊 M1 按计费月自然天数均摊到日 → M2 按当日销量占比到 SKU（无销量日残差落 G3），费用为负。',
	storageFeeAmountPercent: '仓储费占比 storageFeeAmountPercent = 仓储费 storageFeeAmount ÷ 销售额 salePrice × 100%。',
	serviceFeeAmount: '服务费 serviceFeeAmount = 退货处理/入库配置/弃置/分级转售等服务费（带 SKU 落 G1，否则 G3）；店铺月租 Subscription Fee 仅 G3 店铺维度。',
	revenueAmount: '清算 revenueAmount = 结算 Liquidations 收入与调整（正负均有）。',
	otherPriceAmount: '其他费 otherPriceAmount = 账户调整（拒付/A-Z/账户调整等，仅店铺维度 G3，不摊到 ASIN）。',
	purchaseCost: '采购成本 purchaseCost = 本地产品 SKU 单位采购价（CNY，按站点币种汇率折算）× 有效订单件数（非取消/非多渠道，含 Pending）；缺本地价回退结算月表单位成本。',
	avgPurchaseCost: '平均采购成本 avgPurchaseCost = 采购成本 purchaseCost ÷ 销量 saleNum（均值重算）。',
	purchaseCostPercent: '采购成本占比 purchaseCostPercent = 采购成本 purchaseCost ÷ 销售额 salePrice × 100%。',
	headTripPrice: '头程费用 headTripPrice = 本地产品计费重（max(实重, 体积重/5000)）× 海运单价（CNY 折站点币种）× 有效订单件数（含 Pending）。',
	avgHeadTripPrice: '平均头程费用 avgHeadTripPrice = 头程费用 headTripPrice ÷ 销量 saleNum（均值重算）。',
	headTripPricePercent: '头程费用占比 headTripPricePercent = 头程费用 headTripPrice ÷ 销售额 salePrice × 100%。',
	commodityCost: '商品成本 commodityCost = 采购成本 purchaseCost + 头程费用 headTripPrice（派生展示，不重复进公式）。',
	commodityCostPercent: '商品成本占比 commodityCostPercent = 商品成本 commodityCost ÷ 销售额 salePrice × 100%。',
	evaluationFee: '测评费用 evaluationFee = 测评本金 + 佣金（站内自建）；当前账套未接入测评模块，显示 “-”。',
	customAsinFee: '商品自定义费用 customAsinFee = 录入区间按天均摊到 ASIN 的站内自定义费用；当前账套未录入，显示 “-”。',
	customShopFee: '店铺自定义费用 customShopFee = 录入区间按天均摊的店铺级自定义费（G3），仅店铺维度计入毛利润，ASIN 行不摊。',
};

const state = reactive({
	queryParams: {
		currentpage: 1,
		pagesize: 50,
		dim: 'asin',
		search: '',
		groupid: 'all',
		marketplaceid: '',
		sort: 'profit',
		order: 'desc',
		beginDate: dateRange.value[0],
		endDate: dateRange.value[1],
	},
	records: [],
	total: 0,
	summary: {},
	meta: {},
});
const { queryParams, records, total, summary, meta } = toRefs(state);

const formulaVer = computed(() => state.meta.formulaVersion || 'formula-v1.1-saihu-28');

// 当前展示列（列组快捷筛选 + 维度列标题动态化）
const displayCols = computed(() => {
	const dimLabel = (DIMS.find(d => d.value === state.queryParams.dim) || DIMS[0]).label;
	const context = ['imageUrl', 'dimLabel', 'title'];
	let cols;
	if (colGroup.value === 'all') cols = COLUMNS.slice();
	else if (colGroup.value === 'base') cols = COLUMNS.filter(c => c.group === 'base');
	else if (colGroup.value === 'core') cols = COLUMNS.filter(c => context.includes(c.prop) || c.group === 'profit' || c.group === 'income');
	else cols = COLUMNS.filter(c => context.includes(c.prop) || !['base', 'profit', 'income'].includes(c.group));
	const byProp = new Map(cols.map(c => [c.prop, c]));
	// 统计维度切到父ASIN时，首列 dimLabel 已动态显示"父ASIN"，隐藏固定 parentAsin 列，避免出现两列父ASIN
	const hideParentAsin = state.queryParams.dim === 'parentasin';
	// 以自定义列配置(可见+顺序)为准，与当前列组过滤取交集
	return visibleProfitColumns.value.filter(v => byProp.has(v.prop) && !(hideParentAsin && v.prop === 'parentAsin')).map(v => {
		const o = Object.assign({}, byProp.get(v.prop));
		if (o.prop === 'dimLabel') o.title = dimLabel;
		if (o.prop === 'imageUrl' || o.prop === 'dimLabel') o.fixed = 'left';
		return o;
	});
});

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
function onDimChange() {
	state.queryParams.currentpage = 1;
	handleQuery();
}
// 父ASIN聚合行：点击父行展开/收起其子SKU明细
function onRowClick(row) {
	if (row && Array.isArray(row.children) && row.children.length && tableRef.value) {
		tableRef.value.toggleRowExpansion(row);
	}
}
function rowClassName({ row }) {
	if (row && row.isChild) return 'profit-child-row';
	if (row && Array.isArray(row.children) && row.children.length) return 'profit-parent-row';
	return '';
}
function handleSortChange({ prop, order }) {
	if (!prop || !order) {
		state.queryParams.sort = 'profit';
		state.queryParams.order = 'desc';
	} else {
		state.queryParams.sort = prop;
		state.queryParams.order = order === 'ascending' ? 'asc' : 'desc';
	}
	state.queryParams.currentpage = 1;
	handleQuery();
}

let reqSeq = 0;
function handleQuery() {
	const seq = ++reqSeq;
	loading.value = true;
	state.queryParams.beginDate = dateRange.value[0];
	state.queryParams.endDate = dateRange.value[1];
	const p = {
		dim: state.queryParams.dim,
		begin: state.queryParams.beginDate,
		end: state.queryParams.endDate,
		search: state.queryParams.search,
		page: state.queryParams.currentpage,
		pageSize: state.queryParams.pagesize,
		sort: state.queryParams.sort,
		order: state.queryParams.order,
		groupId: state.queryParams.groupid,
		marketplaceId: state.queryParams.marketplaceid === 'all' ? '' : state.queryParams.marketplaceid,
	};
	const doReq = (retries) => productAnalysisWideApi.profitList(p).catch(err => {
		if (retries > 0 && (!err || !err.response || err.response.status >= 500)) {
			return new Promise(r => setTimeout(r, 2000)).then(() => doReq(retries - 1));
		}
		throw err;
	});
	return doReq(2).then(res => {
		if (seq !== reqSeq) return; // 丢弃过期响应，避免筛选器与列表口径错位
		const d = res.data || {};
		state.records = d.records || [];
		state.total = d.total || 0;
		state.summary = d.summary || {};
		state.meta = d.meta || {};
	}).catch(() => {
		if (seq !== reqSeq) return;
		state.records = [];
		state.total = 0;
		state.summary = {};
		ElMessage.warning('销售利润数据读取失败，请稍后重试');
	}).finally(() => { if (seq === reqSeq) loading.value = false; });
}

// ===== 单元格格式化 =====
function fmtMoney(v) { return (v === null || v === undefined || v === '' || isNaN(Number(v))) ? '-' : Number(v).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }); }
function fmtInt(v) { return (v === null || v === undefined || v === '' || isNaN(Number(v))) ? '-' : Math.round(Number(v)).toLocaleString('zh-CN'); }
function fmtPct(v) { return (v === null || v === undefined || v === '' || isNaN(Number(v))) ? '-' : Number(v).toFixed(2) + '%'; }
function fmtPlain(v) { return (v === null || v === undefined || v === '') ? '-' : Number(v).toFixed(2); }
function fmtCell(col, v) {
	if (col.kind === 'money') return fmtMoney(v);
	if (col.kind === 'int') return fmtInt(v);
	if (col.kind === 'pct') return fmtPct(v);
	return (v === null || v === undefined || v === '') ? '-' : v;
}
function cellClass(col, row) {
	const v = row[col.prop];
	if (col.kind === 'money' && v !== null && v !== undefined && Number(v) < 0) return 'neg';
	return '';
}

// ===== 合计行：可加字段 SUM（后端 summary），比率/均值按 Σ分子÷Σ分母重算 =====
const ADDITIVE = new Set(['salePrice','salesPriceNet','salePriceNoTax','promotionPrice','giftWrapAmount','shippingChargeAmount',
	'taxPrice','withheldTaxAmount','shippingPrice','amazonCommissionPrice','shippingChargebackAmount','giftwrapChargebackAmount',
	'orderOtherPriceAmount','compensationAmount','adTotalCost','promotionTotalAmount','storageFeeAmount','serviceFeeAmount',
	'revenueAmount','otherPriceAmount','purchaseCost','headTripPrice','evaluationFee','customAsinFee','customShopFee',
	'profit','saleNum','orderNum','refundNum','purchaseRefundNum','channelSaleNum','adTotalSale','adTotalOrderNum','available']);
function getSummaries({ columns }) {
	return columns.map((col, idx) => {
		const p = col.property;
		if (idx === 0) return '合计';
		if (p === 'dimLabel' || p === 'imageUrl' || p === 'title' || !p) return '';
		const v = state.summary[p];
		if (p === 'profitRate' || p === 'profitRateNet' || p === 'refundPercent' || p === 'refundPricePercent'
			|| p === 'shippingPercent' || p === 'amazonCommissionPercent' || p === 'adTotalCostPercent'
			|| p === 'adTotalOrderNumPercent' || p === 'promotionAmountPercent' || p === 'storageFeeAmountPercent'
			|| p === 'purchaseCostPercent' || p === 'headTripPricePercent' || p === 'commodityCostPercent') {
			return fmtPct(v);
		}
		if (ADDITIVE.has(p)) {
			const colDef = COLUMNS.find(c => c.prop === p);
			const kind = colDef ? colDef.kind : 'money';
			if (kind === 'int') return fmtInt(v);
			return fmtMoney(v);
		}
		return '';
	});
}

// ===== 毛利润构成明细 =====
const HANDBOOK_ITEMS = [
	['salePrice', '销售额', '+'], ['refundPrice', '退款(9类)', '-'], ['promotionPrice', '促销折扣', '-'],
	['giftWrapAmount', '礼品包装费', '+'], ['shippingChargeAmount', '买家运费', '+'], ['taxPrice', '税费', '+'],
	['withheldTaxAmount', '商城征税', '-'], ['shippingPrice', '物流配送费', '-'], ['amazonCommissionPrice', '销售佣金', '-'],
	['shippingChargebackAmount', '买家运费扣除', '-'], ['giftwrapChargebackAmount', '礼品包装费扣除', '-'],
	['costOfPointsGrantedAmount', '积分', '-'], ['paymentMethodFeeAmount', 'COD', '-'], ['orderOtherPriceAmount', '订单其他费', '-'],
	['otherPriceAmount', '其他费(拒付/A-Z/账户调整)', '±'], ['compensationAmount', '赔偿', '+'], ['adTotalCost', '广告花费', '-'],
	['promotionTotalAmount', '推广费', '-'], ['storageFeeAmount', '仓储费', '-'], ['serviceFeeAmount', '服务费', '-'],
	['revenueAmount', '清算', '±'], ['purchaseCost', '采购成本', '-'], ['headTripPrice', '头程费用', '-'],
	['evaluationFee', '测评费用', '-'], ['customAsinFee', 'ASIN自定义费用', '±'], ['customShopFee', '店铺自定义费用(仅店铺维度)', '±'],
];
const profitDetailVisible = ref(false);
const profitDetailRow = ref(null);
const detailSubTitle = computed(() => {
	const r = profitDetailRow.value;
	if (!r) return '';
	return `${r.dimLabel || ''}${r.title ? ' · ' + r.title : ''}`;
});
const handbookProfitRows = computed(() => {
	const r = profitDetailRow.value;
	if (!r) return [];
	return HANDBOOK_ITEMS.map(([key, name, sign]) => ({
		key, name, sign,
		val: (r[key] === null || r[key] === undefined) ? null : Number(r[key]),
	}));
});
function openDetail(row) { profitDetailRow.value = row; profitDetailVisible.value = true; }

// ===== 口径与对账 12 条 =====
const reconVisible = ref(false);
const reconLoading = ref(false);
const reconRows = ref([]);
const shopSummary = ref(null);
function openRecon() {
	reconVisible.value = true;
	const b = queryParams.value.beginDate, e = queryParams.value.endDate;
	if (!b || !e) return;
	reconLoading.value = true;
	Promise.all([
		productAnalysisWideApi.profitRecon({ begin: b, end: e }),
		productAnalysisWideApi.profitShop({ begin: b, end: e })
	]).then(([r1, r2]) => {
		reconRows.value = r1.data || [];
		shopSummary.value = (r2.data && r2.data[0]) || null;
	}).catch(() => {
		ElMessage.warning('对账数据读取失败（事实层可能尚未构建）');
	}).finally(() => { reconLoading.value = false; });
}
</script>

<style scoped>
.main-sty { padding: 0; }
.gird-line-head { display: flex; justify-content: space-between; align-items: center; padding: 12px 16px; }
.bar-label { font-size: 13px; color: var(--el-text-color-regular); white-space: nowrap; }
.dim-switch :deep(.el-radio-button__inner) { padding: 8px 12px; }
.period-bar { display: flex; align-items: center; gap: 10px; padding: 8px 16px; margin-top: 8px; flex-wrap: wrap; }
.period-bar .ic-btn { display: inline-flex; align-items: center; gap: 4px; }
.period-bar .bar-sep { width: 1px; height: 20px; background: var(--el-border-color); margin: 0 4px; }
.period-hint { font-size: 12px; color: var(--el-text-color-secondary); margin-left: auto; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; max-width: 48vw; }
.table-wrap { margin-top: 8px; padding: 8px 12px; }
.pagination-wrap { display: flex; justify-content: flex-end; padding: 12px 0; }
.col-header { display: inline-flex; align-items: center; gap: 3px; }
.formula-icon { color: var(--el-text-color-placeholder); cursor: help; font-size: 13px; }
.formula-icon:hover { color: var(--el-color-primary); }
.formula-tip { max-width: 360px; line-height: 1.65; font-size: 12px; white-space: normal; }
.profit-link { cursor: pointer; color: var(--el-color-primary); display: inline-flex; align-items: center; gap: 2px; font-weight: 600; }
.profit-link:hover { text-decoration: underline; }
.profit-detail-arrow { font-size: 11px; opacity: .6; }
.profit-table :deep(.cell) { font-variant-numeric: tabular-nums; }
.profit-table :deep(.profit-parent-row) { cursor: pointer; }
.profit-table :deep(.profit-child-row td) { background: var(--el-fill-color-lighter); }
.profit-table :deep(.profit-child-row td:first-child) { border-left: 3px solid var(--el-color-primary-light-5); }
.neg { color: #d9001b; }
.cell-null { color: var(--el-text-color-placeholder); }
/* 明细抽屉 */
.pdd-wrap { padding: 4px 8px 24px; }
.pdd-head { position: relative; border-bottom: 1px solid var(--el-border-color-lighter); padding-bottom: 14px; margin-bottom: 16px; }
.pdd-title { font-size: 18px; font-weight: 700; }
.pdd-sub { font-size: 13px; color: var(--el-text-color-secondary); margin-top: 4px; }
.pdd-close { position: absolute; right: 0; top: 0; }
.pdd-hero { background: linear-gradient(135deg, var(--el-color-primary-light-9), var(--el-fill-color)); border: 1px solid var(--el-border-color-lighter); border-radius: 10px; padding: 16px 18px; margin-bottom: 18px; }
.pdd-hero-label { font-size: 13px; color: var(--el-text-color-secondary); display: flex; align-items: center; gap: 4px; }
.pdd-hero-value { font-size: 34px; font-weight: 800; line-height: 1.3; margin: 4px 0 8px; color: var(--el-color-primary); }
.pdd-hero-value.neg { color: #d9001b; }
.pdd-hero-meta { font-size: 13px; color: var(--el-text-color-regular); line-height: 1.8; }
.pdd-hero-meta b { color: var(--el-text-color-primary); }
.pdd-sep { color: var(--el-border-color); margin: 0 8px; }
.pdd-section { margin-bottom: 18px; }
.pdd-section-title { font-size: 14px; font-weight: 700; margin-bottom: 10px; padding-left: 8px; border-left: 3px solid var(--el-color-primary); }
.pdd-hint-inline { font-size: 12px; font-weight: 400; color: var(--el-text-color-secondary); }
.pdd-row { display: grid; grid-template-columns: 1fr 120px 60px; gap: 8px; padding: 7px 10px; font-size: 13px; border-bottom: 1px solid var(--el-border-color-lighter); }
.pdd-row-head { background: var(--el-fill-color-light); font-weight: 600; color: var(--el-text-color-secondary); border-radius: 4px 4px 0 0; }
.pdd-row .pdd-amt { text-align: right; font-variant-numeric: tabular-nums; }
.pdd-row .pdd-note { text-align: right; color: var(--el-text-color-placeholder); font-size: 12px; }
.pdd-row .pdd-key { font-size: 11px; color: var(--el-text-color-placeholder); margin-left: 4px; }
.pdd-row.pdd-income .pdd-amt { color: #16a34a; }
.pdd-disclaimer { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; background: var(--el-fill-color-light); padding: 10px 12px; border-radius: 5px; margin-top: 4px; }
/* 对账抽屉 */
.recon-wrap { padding: 4px 8px 24px; }
.recon-cards { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; }
.recon-card { background: var(--el-fill-color-light); border-radius: 8px; padding: 10px 12px; display: flex; flex-direction: column; gap: 4px; }
.recon-card span { font-size: 12px; color: var(--el-text-color-secondary); }
.recon-card b { font-size: 18px; font-variant-numeric: tabular-nums; }
.recon-card.highlight { background: var(--el-color-primary-light-9); }
.recon-card.highlight b { color: var(--el-color-primary); }
</style>
