<template>
	<div v-loading="loading">
		<template v-if="data">
			<el-descriptions title="产品基础信息" :column="3" border size="small">
				<el-descriptions-item label="本地SKU">{{ data.msku }}</el-descriptions-item>
				<el-descriptions-item label="平台SKU">{{ data.sku }}</el-descriptions-item>
				<el-descriptions-item label="ASIN">{{ data.asin }}</el-descriptions-item>
				<el-descriptions-item label="产品名称">{{ data.pname || '-' }}</el-descriptions-item>
				<el-descriptions-item label="站点">{{ formatSiteLabel(data) }}</el-descriptions-item>
				<el-descriptions-item label="负责人">{{ data.owner || '-' }}</el-descriptions-item>
				<el-descriptions-item label="产品状态">{{ data.productStatus || '-' }}</el-descriptions-item>
				<el-descriptions-item label="数据充足">{{ data.dataEnough ? '是' : '否(新品/销量不足)' }}</el-descriptions-item>
				<el-descriptions-item label="销量截止">{{ fmt(data.dataCutoff) }}</el-descriptions-item>
			</el-descriptions>

			<el-divider content-position="left">历史销量与加权计算</el-divider>
			<el-table :data="salesRows" border size="small">
				<el-table-column prop="period" label="周期" />
				<el-table-column prop="qty" label="销量" align="right" />
			</el-table>
			<el-alert :closable="false" type="info" style="margin-top:10px">
				<template #title>加权日均销量 = <b>{{ data.avgSales == null ? '-' : data.avgSales }}</b> 件/天</template>
				<div>计算公式：{{ data.formula }}</div>
				<div>统计截止：{{ fmt(data.dataCutoff) }}　｜　规则版本ID：{{ data.ruleVersionId || '默认' }}</div>
			</el-alert>

			<template v-if="data.seasonFactor != null">
				<el-divider content-position="left">淡旺季影响因子</el-divider>
				<el-descriptions :column="3" border size="small">
					<el-descriptions-item label="基准月销量(近30天)">{{ data.baseMonthSales == null ? '-' : data.baseMonthSales }}</el-descriptions-item>
					<el-descriptions-item label="当前月档位">{{ data.currentMonthTier == null ? '-' : data.currentMonthTier }}</el-descriptions-item>
					<el-descriptions-item label="到货月档位">{{ data.targetMonthTier == null ? '-' : data.targetMonthTier }}</el-descriptions-item>
					<el-descriptions-item label="影响强度">{{ data.seasonIntensity == null ? '-' : (data.seasonIntensity * 100) + '%' }}</el-descriptions-item>
					<el-descriptions-item label="季节系数 S_eff"><b class="hl">{{ data.seasonFactor }}</b></el-descriptions-item>
					<el-descriptions-item label="到货窗口预估月销量"><b class="hl">{{ data.forecastMonthSales == null ? '-' : data.forecastMonthSales }}</b></el-descriptions-item>
				</el-descriptions>
				<el-alert :closable="false" type="info" style="margin-top:8px"
					title="淡旺季（到货窗口法）：月季节指数 f_m = clamp(w_m ÷ w̄, 0.5, 2.0)，w̄=已配置月份权重均值；窗口均值 S = 到货日（今天+补货周期）起目标覆盖天数内逐日 f_m 的平均；季节系数 S_eff = 1 + (S − 1) × 影响强度（低基数=近30天销量<30或上架≤30天 时强度折半）；到货窗口预估月销量 = 近30天销量 × S_eff；最终日均 = 加权日均 × S_eff × 历史系数 histCoef；目标库存 = ⌈最终日均 × (补货周期+目标覆盖天数+安全库存天数)⌉；库存位置 = max(0, FBA可用+在途−预留)；建议补货量 = max(0, 目标库存−库存位置)，最终量按 MOQ/包装向上取整；清库存标签 C_CLEAR/F_CLEARANCE 强制 0；开关关闭/强度0/无权重/近30天销量≤0 时 S_eff=1。" />
			</template>

			<!-- P2 历史同期叠加层：乘在已算结果上的额外一层，捕捉促销等非季节波动 -->
			<el-divider content-position="left">历史同期销量叠加层</el-divider>
			<el-descriptions :column="3" border size="small">
				<el-descriptions-item label="历史叠加系数"><b class="hl">{{ data.histCoef == null ? '-' : data.histCoef }}</b></el-descriptions-item>
				<el-descriptions-item label="历史季节指数">{{ data.histIndex == null ? '-' : data.histIndex }}</el-descriptions-item>
				<el-descriptions-item label="系统季节指数">{{ data.sysIndex == null ? '-' : data.sysIndex }}</el-descriptions-item>
				<el-descriptions-item label="数据质量状态">
					<el-tag :type="histStatusType(data.historyDataStatus)" size="small">{{ histStatusLabel(data.historyDataStatus) }}</el-tag>
				</el-descriptions-item>
				<el-descriptions-item label="影响权重α">{{ histDetail.alpha == null ? '-' : histDetail.alpha }}</el-descriptions-item>
				<el-descriptions-item label="计算版本">{{ data.calcVersion || '-' }}</el-descriptions-item>
			</el-descriptions>
			<template v-if="histDetail.monthlyQty && Object.keys(histDetail.monthlyQty).length">
				<el-table :data="histMonthRows" border size="small" style="margin-top:8px">
					<el-table-column prop="month" label="参考月份" />
					<el-table-column prop="qty" label="去年销量" align="right" />
				</el-table>
			</template>
			<el-alert :closable="false" :type="data.histCoef && Number(data.histCoef) != 1 ? 'warning' : 'info'" style="margin-top:8px"
				:title="histExplain" />

			<el-divider content-position="left">各仓库存分布(口径分离，不重复相加)</el-divider>
			<el-table :data="stockRows" border size="small">
				<el-table-column prop="wh" label="仓库/阶段" />
				<el-table-column prop="qty" label="数量" align="right" />
				<el-table-column prop="note" label="说明" />
			</el-table>

			<el-divider content-position="left">库存覆盖与断货预测</el-divider>
			<el-descriptions :column="3" border size="small">
				<el-descriptions-item label="库存位置">{{ data.inventoryPosition }}</el-descriptions-item>
				<el-descriptions-item label="覆盖天数">{{ data.coverDays == null ? '无有效销量' : data.coverDays + ' 天' }}</el-descriptions-item>
				<el-descriptions-item label="预计断货">{{ fmt(data.stockoutDate) }}</el-descriptions-item>
				<el-descriptions-item label="补货总周期">{{ data.leadDays == null ? '-' : data.leadDays + ' 天' }}</el-descriptions-item>
				<el-descriptions-item label="物流路径">{{ data.routeType === 2 ? '国内仓→海外仓→FBA' : '国内仓直发FBA' }}</el-descriptions-item>
				<el-descriptions-item label="预计到达">{{ fmt(data.arriveDate) }}</el-descriptions-item>
			</el-descriptions>
			<el-alert :closable="false" type="info" style="margin-top:10px" :title="'周期分解：' + (data.leadDetail || '-')" />

			<el-divider content-position="left">补货建议计算过程</el-divider>
			<el-descriptions :column="3" border size="small">
				<el-descriptions-item label="最终日均(加权日均×季节系数×历史系数)">{{ finalDaily == null ? '-' : finalDaily }}</el-descriptions-item>
				<el-descriptions-item label="目标库存">{{ data.targetStock == null ? '数据不足' : data.targetStock }}</el-descriptions-item>
				<el-descriptions-item label="建议补货量">{{ data.suggestQty == null ? '-' : data.suggestQty }}</el-descriptions-item>
				<el-descriptions-item label="MOQ / 包装倍数">{{ data.moq }} / {{ data.packSize }}</el-descriptions-item>
				<el-descriptions-item label="最终建议量"><b class="hl">{{ data.finalQty == null ? '-' : data.finalQty }}</b></el-descriptions-item>
				<el-descriptions-item label="建议采购日">{{ fmt(data.suggestPurchaseDate) }}</el-descriptions-item>
				<el-descriptions-item label="建议发货日">{{ fmt(data.suggestShipDate) }}</el-descriptions-item>
				<el-descriptions-item label="建议到货日">{{ fmt(data.suggestArriveDate) }}</el-descriptions-item>
				<el-descriptions-item label="建议渠道">{{ data.suggestChannel || '-' }}</el-descriptions-item>
				<el-descriptions-item label="优先级">{{ data.priority || '-' }}</el-descriptions-item>
			</el-descriptions>
			<el-alert :closable="false" :type="data.stockoutStatus === '补货时间不足' ? 'error' : 'warning'"
				style="margin-top:10px" :title="'断货状态：' + (data.stockoutStatus || '-')" :description="data.reason || ''" />
		</template>
		<el-empty v-else-if="!loading" description="无数据" />
	</div>
</template>

<script setup>
	import { ref, computed, watch } from 'vue';
	import replenishApi from '@/api/amazon/sales/replenishApi.js';
	import { dateFormat } from '@/utils/index.js';

	const props = defineProps({ resultId: [String, Number] });
	const loading = ref(false);
	const data = ref(null);

	function fmt(v) { if (!v) return '-'; try { return dateFormat(v); } catch (e) { return String(v).slice(0, 10); } }

	// P2 历史叠加层溯源 JSON
	const histDetail = computed(() => {
		if (!data.value || !data.value.historyDetail) return {};
		try { return JSON.parse(data.value.historyDetail); } catch (e) { return {}; }
	});
	const histMonthRows = computed(() => {
		const m = histDetail.value.monthlyQty || {};
		return Object.keys(m).sort().map(k => ({ month: k + '月', qty: m[k] }));
	});
	const HIST_STATUS = {
		VALID: ['success', '有效'],
		PARTIAL_HISTORY: ['warning', '历史不完整'],
		ZERO_HISTORY_UNVERIFIED: ['warning', '窗口销量为0(疑似断货)'],
		NO_HISTORY_SALES: ['info', '去年无销量'],
		SKU_NOT_COMPARABLE: ['warning', 'SKU不可比'],
		CROSS_SHOP_MISMATCH: ['warning', '跨店铺'],
		MARKETPLACE_MISMATCH: ['warning', '站点不一致'],
		STOCKOUT_STATUS_UNKNOWN: ['info', '断货状态未知'],
		NO_HISTORY: ['info', '无历史数据(系数1.00)'],
	};
	function histStatusType(s) { return (HIST_STATUS[s] || ['info', s || '-'])[0]; }
	function histStatusLabel(s) { return (HIST_STATUS[s] || ['info', s || '-'])[1]; }
	const histExplain = computed(() => {
		const c = data.value && data.value.histCoef;
		if (c == null || Number(c) === 1) return '历史系数 = 1.00，本次未对补货量施加额外影响（无可靠历史数据时自动回退）。';
		const pct = ((Number(c) - 1) * 100).toFixed(1);
		return `历史系数 = ${c}，对当前已算结果${Number(c) > 1 ? '上修' : '下修'} ${Math.abs(pct)}%；只捕捉 W1~W12 未表达的非季节波动（如促销），不重复计算季节。`;
	});

	const finalDaily = computed(() => {
		if (!data.value) return null;
		const avg = Number(data.value.avgSales || 0);
		const sf = data.value.seasonFactor == null ? 1 : Number(data.value.seasonFactor);
		const hc = data.value.histCoef == null ? 1 : Number(data.value.histCoef);
		const v = avg * sf * hc;
		return isFinite(v) ? v.toFixed(4) : null;
	});

	const salesRows = computed(() => data.value ? [
		{ period: '近7天(订单)', qty: data.value.salesSeven },
		{ period: '近15天(订单)', qty: data.value.salesFifteen },
		{ period: '近30天(订单)', qty: data.value.salesMonth },
		{ period: '近7天(发货)', qty: data.value.shippedT7 },
		{ period: '近30天(发货)', qty: data.value.shippedT30 },
		{ period: '近60天(发货)', qty: data.value.shippedT60 },
		{ period: '近90天(发货)', qty: data.value.shippedT90 },
	] : []);

	const stockRows = computed(() => data.value ? [
		{ wh: 'FBA可售', qty: data.value.fbaAvailable, note: '计入库存位置' },
		{ wh: 'FBA预留', qty: data.value.fbaReserved, note: '已占用，从位置扣减' },
		{ wh: 'FBA在途-发货中', qty: data.value.fbaInboundWorking, note: '确认在途，计入位置' },
		{ wh: 'FBA在途-已发货', qty: data.value.fbaInboundShipped, note: '确认在途，计入位置' },
		{ wh: 'FBA在途-接收中', qty: data.value.fbaInboundReceived, note: '确认在途，计入位置' },
		{ wh: '海外仓库存', qty: data.value.overseaQty, note: '不计入FBA可售，按路径使用' },
		{ wh: '海外仓→FBA在途', qty: data.value.overseaToFbaQty, note: '路径B在途' },
		{ wh: '国内仓可用', qty: data.value.domesticQty, note: '不计入FBA可售，按路径使用' },
		{ wh: '国内仓锁定', qty: data.value.domesticLockedQty, note: '不可用' },
		{ wh: '采购在途', qty: data.value.purchaseOnway, note: '避免重复补货参考' },
		{ wh: '采购未交货', qty: data.value.purchaseUndelivered, note: '避免重复补货参考' },
	] : []);

	function load() {
		if (!props.resultId) return;
		loading.value = true;
		replenishApi.detail(props.resultId).then((res) => { data.value = res.data; }).finally(() => { loading.value = false; });
	}
	watch(() => props.resultId, load, { immediate: true });
</script>

<style scoped>
	.hl { color: var(--el-color-primary); font-size: 16px; }
</style>
