<template>
	<div class="main-sty">
		<!-- 顶部统计卡片 -->
		<el-row :gutter="12" class="stat-row">
			<el-col :span="4"><el-card shadow="never" class="stat-card"><div class="stat-label">需要补货</div><div class="stat-value">{{ summary.needReplenishCount || 0 }}</div></el-card></el-col>
			<el-col :span="4"><el-card shadow="never" class="stat-card"><div class="stat-label">即将断货</div><div class="stat-value warn">{{ summary.soonStockoutCount || 0 }}</div></el-card></el-col>
			<el-col :span="4"><el-card shadow="never" class="stat-card"><div class="stat-label">已经断货</div><div class="stat-value danger">{{ summary.stockoutCount || 0 }}</div></el-card></el-col>
			<el-col :span="4"><el-card shadow="never" class="stat-card"><div class="stat-label">建议补货总量</div><div class="stat-value">{{ summary.suggestTotalQty || 0 }}</div></el-card></el-col>
			<el-col :span="4"><el-card shadow="never" class="stat-card"><div class="stat-label">建议采购金额</div><div class="stat-value small">{{ summary.suggestAmount == null ? '暂不可计算' : '¥' + summary.suggestAmount }}</div></el-card></el-col>
			<el-col :span="4"><el-card shadow="never" class="stat-card"><div class="stat-label">待处理建议</div><div class="stat-value">{{ summary.pendingCount || 0 }}</div></el-card></el-col>
		</el-row>

		<!-- 顶部筛选 -->
		<div class="con-header">
			<el-row :gutter="8">
				<el-space wrap>
					<Group @change="changeGroup" ref="groupRef" />
					<el-radio-group v-model="queryParams.groupBy" size="small" class="group-switch" @change="onGroupByChange">
						<el-radio-button value="sku">SKU明细</el-radio-button>
						<el-radio-button value="parentsku">父SKU聚合</el-radio-button>
					</el-radio-group>
					<el-input v-model="queryParams.search" clearable @clear="handleQuery"
						v-debounce-input="handleQuery" placeholder="ASIN / SKU / 产品名称" style="width: 220px">
						<template #append><el-button @click="handleQuery"><el-icon><Search /></el-icon></el-button></template>
					</el-input>
					<el-select v-model="queryParams.owner" clearable placeholder="负责人" style="width: 120px" @change="handleQuery">
						<el-option v-for="o in ownerOptions" :key="o" :label="o" :value="o" />
					</el-select>
					<el-select v-model="queryParams.priority" clearable placeholder="补货优先级" style="width: 130px" @change="handleQuery">
						<el-option v-for="p in ['紧急','高','中','低','无需补货']" :key="p" :label="p" :value="p" />
					</el-select>
					<el-select v-model="queryParams.stockoutStatus" clearable placeholder="断货状态" style="width: 140px" @change="handleQuery">
						<el-option v-for="s in ['已断货','即将断货','补货时间不足','正常','库存过高','无法预测','数据异常']" :key="s" :label="s" :value="s" />
					</el-select>
					<el-select v-model="queryParams.needReplenish" clearable placeholder="是否需要补货" style="width: 130px" @change="handleQuery">
						<el-option label="需要补货" value="1" /><el-option label="无需补货" value="0" />
					</el-select>
					<el-select v-model="queryParams.hasInstock" clearable placeholder="是否存在在途" style="width: 130px" @change="handleQuery">
						<el-option label="有在途" value="1" /><el-option label="无在途" value="0" />
					</el-select>
					<el-button @click="resetQuery">重置</el-button>
				</el-space>
				<div class="rt-btn-group">
					<el-dropdown trigger="click">
						<el-button link class="sort-btn"><SortOne theme="outline" size="16" :strokeWidth="3" /><span class="font-extraSmall">{{ rankLabel }}</span></el-button>
						<template #dropdown>
							<div class="sort-dropdown">
								<div class="font-extraSmall sort-title">排序依据</div>
								<ul><li v-for="item in rankData" @click="rankChange(item.value)" :class="{ r_active: currentRank === item.value }">{{ item.name }}</li></ul>
								<div class="font-extraSmall sort-title">排序顺序</div>
								<ul><li v-for="item in soltData" @click="soltChange(item.value)" :class="{ r_active: currentSolt === item.value }">{{ item.name }}</li></ul>
							</div>
						</template>
					</el-dropdown>
					<el-button @click="openRuleDialog"><el-icon><Setting /></el-icon>补货规则</el-button>
					<el-button type="primary" @click="handleCalculate" :loading="calculating">重新计算</el-button>
					<ColumnSetting :columns="replenishColumns" @update:columns="updateReplenishColumns" @reset="resetReplenishColumns" />
					<el-button @click="exportCsv"><el-icon><Download /></el-icon>导出</el-button>
				</div>
			</el-row>
		</div>

		<!-- 补货建议表格：前几列复用产品分析框架 -->
		<el-table :data="tableData" v-loading="loading" border stripe height="calc(100vh - 400px)"
			:row-key="row => row.rowKey" :tree-props="{ children: 'children' }"
			:row-class-name="rowClassName"
			:default-sort="{ prop: 'finalQty', order: 'descending' }"
			style="width: 100%" @row-click="onRowClick" @selection-change="onSelectionChange" @sort-change="handleSortChange" ref="tableRef">
			<el-table-column type="selection" width="38" fixed />
			<el-table-column prop="image" fixed label="图" width="48">
				<template #default="scope">
					<el-image v-if="scope.row.image" :src="scope.row.image" width="34" height="34" fit="cover" :preview-src-list="[scope.row.image]" />
					<el-image v-else :src="$require('empty/noimage40.png')" width="34" height="34" fit="cover" />
				</template>
			</el-table-column>
			<el-table-column fixed label="商品信息" width="158" show-overflow-tooltip>
				<template #default="scope">
					<template v-if="scope.row.childCount">
						<div class="sku-code">父SKU：{{ scope.row.msku || scope.row.parentAsin }}<span class="child-badge">{{ scope.row.childCount }}子SKU</span></div>
						<div class="font-extraSmall">父ASIN：{{ scope.row.parentAsin || scope.row.asin }}</div>
					</template>
					<template v-else>
						<div class="sku-code">{{ scope.row.msku }}</div>
						<div class="font-extraSmall">ASIN：{{ scope.row.asin }}</div>
					</template>
					<div v-if="scope.row.pname" class="font-extraSmall">{{ scope.row.pname }}</div>
				</template>
			</el-table-column>
			<template v-for="col in configurableReplenishColumns" :key="col.prop">
				<el-table-column v-if="col.prop === 'shop'" label="店铺/站点" width="126" show-overflow-tooltip>
					<template #default="scope"><div>{{ shopLabel(scope.row) }}</div><div class="font-extraSmall">{{ scope.row.owner || '' }}</div></template>
				</el-table-column>

				<!-- B 销售分析：7/15/30天分三列，各自可排序 -->
				<el-table-column v-if="col.prop === 'sales7'" prop="salesSeven" label="7日销量" width="74" align="right" sortable="custom" />
				<el-table-column v-if="col.prop === 'sales15'" prop="salesFifteen" label="15日销量" width="74" align="right" sortable="custom" />
				<el-table-column v-if="col.prop === 'sales30'" prop="salesMonth" label="30日销量" width="74" align="right" sortable="custom" />
				<el-table-column v-if="col.prop === 'avg'" prop="avgSales" width="78" align="right">
					<template #header>
						<span>加权日均</span>
						<el-tooltip placement="top" effect="light" :show-after="80" popper-class="formula-tip-popper">
							<template #content>
								<div class="formula-tip">
									<div><b>【加权日均 D】</b> 店铺日销量公式（可手工反推）</div>
									<div>默认：D = 近7天÷7 × 0.5 + 近15天÷15 × 0.3 + 近30天÷30 × 0.2</div>
									<div>店铺自定义公式时按“补货规则→日销量规则”配置的权重计算；新品按上架天数缩短窗口</div>
									<div>最终日均 = D × 淡旺季权重比 R × 历史系数 histCoef（见“建议补货量”问号）</div>
								</div>
							</template>
							<el-icon><QuestionFilled /></el-icon>
						</el-tooltip>
					</template>
				</el-table-column>
				<el-table-column v-if="col.prop === 'forecast'" prop="forecastMonthSales" label="预估月销量" width="88" align="right">
					<template #header>
						<span>预估月销量</span>
						<el-tooltip placement="top" effect="light" :show-after="80" popper-class="formula-tip-popper">
							<template #content>
								<div class="formula-tip">
									<div><b>【预估月销量】</b> = 近30天销量 × 淡旺季生效倍数（历史系数不重复乘在本列）</div>
									<div>① 基准 B = 近30天销量（列“30日销量”）</div>
									<div>② 权重比 <b>R = 到货月权重 ÷ 当前月权重</b>（权重取 W1~W12，10~100；系数 1~10 倍，低于1按1、高于10按10；到货月=今天+补货总周期 leadDays 所在月份）</div>
									<div>③ 影响因子 season_intensity（0~1）仅对放大打折：R&gt;1 时 <b>生效倍数 = R × 影响因子</b>（例 5×0.8=4）；R≤1 时生效倍数=1</div>
									<div>④ <b>预估月销量 = B × 生效倍数</b></div>
									<div>⑤ 列数值为蓝色表示生效倍数≠1（当前淡旺季权重已生效）</div>
									<div><b>例</b>：B=150（近30天销量），当前月权重 10，到货月权重 50 → R=5.00，影响因子0.8 → 生效倍数=4.00 → 预估月销量=600</div>
									<div><b>不生效（系数=1）</b>：影响因子开关关闭 / 影响因子≤0 / 无权重 / 当前月或到货月权重≤0 / 近30天销量≤0</div>
								</div>
							</template>
							<el-icon><QuestionFilled /></el-icon>
						</el-tooltip>
					</template>
					<template #default="scope">
						<span :class="{ 'text-blue': scope.row.seasonFactor && scope.row.seasonFactor != 1 }">
							{{ scope.row.forecastMonthSales == null ? '-' : scope.row.forecastMonthSales }}
						</span>
					</template>
				</el-table-column>
				<!-- P2 历史同期叠加系数 -->
				<el-table-column v-if="col.prop === 'hist'" label="历史系数" width="78" align="right">
					<template #header>
						<span>历史系数</span>
						<el-tooltip placement="top" effect="light" :show-after="80" popper-class="formula-tip-popper">
							<template #content>
								<div class="formula-tip">
									<div><b>【历史系数 histCoef】</b>（去年同窗口真实销量权重）</div>
									<div>① 历史指数 = 去年同窗口（到货月及后 N-1 月，N=参考窗口默认3，可在历史权重页设1~6）日均销量 ÷ 去年全年日均销量（销量取自 t_orders_summary_month，按 ASIN 聚合，参考年=到货年度-1）</div>
									<div>② 系统指数 = 窗口月权重日历天数加权均值 ÷ 全年权重日历天数加权均值</div>
									<div>③ <b>histCoef = clamp(1 + (历史指数 − 系统指数) × α, 0.70, 1.30)</b>（α=补货规则→历史权重页“影响权重”，0~100%，默认20%）</div>
									<div>④ 最终日均 = 加权日均 × 淡旺季权重比 R × histCoef；历史系数作为权重乘入最终日均，直接影响建议补货量</div>
									<div><b>不生效（1.00）</b>：历史权重开关关闭 / α=0 / 去年同窗口各月（默认3个月）任一销量缺失或为0 / 全年销量为0 / SKU/站点/店铺不匹配</div>
								</div>
							</template>
							<el-icon><QuestionFilled /></el-icon>
						</el-tooltip>
					</template>
					<template #default="scope">
						<span :class="{ 'text-blue': scope.row.histCoef && Number(scope.row.histCoef) != 1 }">
							{{ scope.row.histCoef == null ? '-' : scope.row.histCoef }}
						</span>
					</template>
				</el-table-column>
				<!-- C FBA库存 -->
				<el-table-column v-if="col.prop === 'fba'" label="FBA可用/预留" width="98" align="right">
					<template #default="scope">{{ scope.row.fbaAvailable || 0 }} / {{ scope.row.fbaReserved || 0 }}</template>
				</el-table-column>
				<el-table-column v-if="col.prop === 'fbaIn'" label="FBA在途(W/S/R)" width="108" align="right">
					<template #default="scope">{{ scope.row.fbaInboundWorking || 0 }}/{{ scope.row.fbaInboundShipped || 0 }}/{{ scope.row.fbaInboundReceived || 0 }}</template>
				</el-table-column>
				<!-- E 国内/采购 -->
				<el-table-column v-if="col.prop === 'oversea'" prop="overseaQty" label="海外仓" width="58" align="right" />
				<el-table-column v-if="col.prop === 'domestic'" prop="domesticQty" label="国内仓" width="58" align="right" />
				<el-table-column v-if="col.prop === 'purchase'" label="采购在途/未交" width="96" align="right">
					<template #default="scope">{{ scope.row.purchaseOnway || 0 }} / {{ scope.row.purchaseUndelivered || 0 }}</template>
				</el-table-column>
				<!-- F 库存分析 -->
				<el-table-column v-if="col.prop === 'cover'" prop="coverDays" label="可售天数" width="72" align="right" sortable="custom">
					<template #default="scope"><span :class="{ 'text-red': scope.row.coverDays != null && scope.row.coverDays < 15 }">{{ scope.row.coverDays == null ? '-' : scope.row.coverDays }}</span></template>
				</el-table-column>
				<el-table-column v-if="col.prop === 'stockout'" prop="stockoutDate" label="预计断货" width="118" align="center">
					<template #default="scope">
						<span :class="{ 'text-red': ['补货时间不足','即将断货','已断货'].includes(scope.row.stockoutStatus) }">
							{{ stockoutLabel(scope.row) }}
						</span>
					</template>
				</el-table-column>
				<el-table-column v-if="col.prop === 'lead'" label="补货周期/路径" width="96" align="right">
					<template #default="scope">{{ scope.row.leadDays || '-' }}天 / {{ scope.row.routeType === 2 ? '海外中转' : '国内直发' }}</template>
				</el-table-column>
				<!-- G 补货建议 -->
				<el-table-column v-if="col.prop === 'suggest'" prop="finalQty" label="建议补货量" width="92" align="right" sortable="custom">
					<template #header>
						<span>建议补货量</span>
						<el-tooltip placement="top" effect="light" :show-after="80" popper-class="formula-tip-popper">
							<template #content>
								<div class="formula-tip">
									<div><b>【最终建议补货量 finalQty】</b>（列表显示值；可手工反推）</div>
									<div>① 加权日均 D = 0.5×(近7天÷7) + 0.3×(近15天÷15) + 0.2×(近30天÷30)（默认“7日50%+15日30%+30日20%”，店铺自定义日销公式时按配置公式）</div>
									<div>② 淡旺季权重比 <b>R = 到货月权重 ÷ 当前月权重</b>（权重 W1~W12，10~100；系数 1~10 倍，低于1按1、高于10按10；开关关闭/权重缺失/≤0→1；详见“预估月销量”问号）</div>
									<div>③ 历史系数 histCoef = clamp(1 + (历史指数 − 系统指数) × α, 0.70, 1.30)（详见“历史系数”问号）</div>
									<div>④ <b>最终日均 = D × R × histCoef</b></div>
									<div>⑤ <b>目标库存 = ⌈最终日均 × (补货总周期 + 目标覆盖天数 + 安全库存天数)⌉</b>（三个天数均取命中补货规则）</div>
									<div>⑥ <b>库存位置 = max(0, FBA可用 + FBA在途(W+S+R) − FBA预留)</b>（海外仓/国内仓/采购在途不计入，避免重复抵扣）</div>
									<div>⑦ <b>建议补货量 = max(0, 目标库存 − 库存位置)</b>（不做 MOQ / 包装倍数取整，finalQty = suggestQty）</div>
									<div><b>例</b>：D=2.00，R=1.15，histCoef=1.05 → 最终日均=2.415；补货周期33+覆盖30+安全10=73天 → 目标库存=⌈2.415×73⌉=177；库存位置=60 → 建议补货=117 件</div>
									<div><b>清库存红线</b>：命中 C_CLEAR / F_CLEARANCE 标签 → 目标库存=0、建议补货量强制=0（任何系数不可覆盖）</div>
									<div><b>不生成建议</b>：新品（上架&lt;7天）或 7/15/30天销量全为0 或 最终日均≤0 → 显示“数据不足/0”</div>
								</div>
							</template>
							<el-icon><QuestionFilled /></el-icon>
						</el-tooltip>
					</template>
					<template #default="scope"><span class="text-blue">{{ scope.row.finalQty == null ? (scope.row.dataEnough ? '0' : '数据不足') : scope.row.finalQty }}</span></template>
				</el-table-column>
				<el-table-column v-if="col.prop === 'priority'" label="优先级" width="76" align="center">
					<template #header>
						<span>优先级</span>
						<el-tooltip content="点击优先级标签可置顶该优先级（再次点击取消置顶）" placement="top"><el-icon><QuestionFilled /></el-icon></el-tooltip>
					</template>
					<template #default="scope">
						<el-tag :type="priorityType(scope.row.priority)" size="small"
							class="priority-tag" @click="togglePriorityTop(scope.row.priority)">{{ scope.row.priority || '-' }}</el-tag>
					</template>
				</el-table-column>
				<el-table-column v-if="col.prop === 'status'" prop="planStatus" label="计划状态" width="80" align="center">
					<template #default="scope">
						<el-tag :type="scope.row.planStatus === '已加入计划' ? 'success' : 'info'" size="small" effect="plain">{{ scope.row.planStatus || '待处理' }}</el-tag>
					</template>
				</el-table-column>
				<el-table-column v-if="col.prop === 'cutoff'" prop="dataCutoff" label="销量截止" width="84" align="center">
					<template #default="scope"><span class="font-extraSmall">{{ scope.row.dataCutoff ? formatDate(scope.row.dataCutoff) : '-' }}</span></template>
				</el-table-column>
			</template>
			<el-table-column label="操作" width="112" fixed="right">
				<template #default="scope">
					<el-button link type="primary" @click.stop="openDetail(scope.row)">详情</el-button>
					<el-button link type="primary" :disabled="!scope.row.finalQty || scope.row.planStatus === '已加入计划'"
						@click.stop="addPlan(rowResultIds(scope.row))">加入计划</el-button>
				</template>
			</el-table-column>
		</el-table>

		<div class="batch-bar" v-if="selected.length">
			已选 {{ selected.length }} 项
			<el-button type="primary" size="small" @click="addPlan(selected.flatMap(rowResultIds))">批量加入补货计划</el-button>
		</div>

		<div class="pagination-wrap">
			<pagination v-if="total > 0" :total="total" layout="total, sizes, prev, pager, next, jumper"
				v-model:page="queryParams.currentpage" v-model:limit="queryParams.pagesize"
				:page-sizes="[20, 50, 100, 200]" @pagination="loadData" />
		</div>

		<!-- 详情抽屉 -->
		<el-drawer v-model="detailVisible" title="补货建议详情(计算依据)" size="60%">
			<DetailDrawer :result-id="currentId" />
		</el-drawer>

		<!-- 规则弹窗 -->
		<el-dialog v-model="ruleVisible" title="补货规则设置" width="70%">
			<RuleDialog @saved="onRuleSaved" @recalc="onRuleRecalc" />
		</el-dialog>

		<!-- 补货计划抽屉 -->
		<el-drawer v-model="planVisible" title="补货计划管理" size="70%">
			<PlanManager ref="planRef" />
		</el-drawer>
		<div class="plan-entry"><el-button @click="planVisible = true">查看补货计划</el-button></div>
	</div>
</template>

<script setup>
	import { ref, reactive, toRefs, onMounted } from "vue";
	import { ElMessage, ElMessageBox } from 'element-plus';
	import { Search, Setting, Download, QuestionFilled } from '@element-plus/icons-vue';
	import { SortOne } from '@icon-park/vue-next';
	import Group from '@/components/header/group.vue';
	import replenishApi from '@/api/amazon/sales/replenishApi.js';
	import { dateFormat } from '@/utils/index.js';
	import DetailDrawer from './components/detailDrawer.vue';
	import RuleDialog from './components/ruleDialog.vue';
	import PlanManager from './components/planManager.vue';
	import ColumnSetting from '@/components/Table/column_setting.vue';
	import { useColumnSetting } from '@/components/Table/useColumnSetting.js';
	import { computed } from 'vue';

	const groupRef = ref();
	const tableRef = ref();
	const planRef = ref();
	const detailVisible = ref(false);
	const ruleVisible = ref(false);
	const planVisible = ref(false);
	const calculating = ref(false);
	const currentId = ref(null);
	const selected = ref([]);
	const summary = ref({});
	const ownerOptions = ref([]);

	const rankData = [
		{ name: '7日销量', value: 'salesSeven' },
		{ name: '15日销量', value: 'salesFifteen' },
		{ name: '30日销量', value: 'salesMonth' },
		{ name: '可售天数', value: 'coverDays' },
		{ name: '加权日均', value: 'avgSales' },
		{ name: '建议补货量', value: 'finalQty' },
		{ name: '优先级', value: 'priority' },
	];
	const soltData = [{ name: '从低到高', value: 'asc' }, { name: '从高到低', value: 'desc' }];

	// 自定义列设置：复用本地商品(erp/baseinfo/material)同款组件（隐藏 + 拖拽/上下移动排序，按本机浏览器持久化）
	// 固定列（勾选/图/商品信息/操作）始终显示且位置固定，不参与隐藏与排序
	const REPLENISH_COLUMN_META = [
		{ prop: 'image', label: '图', locked: true },
		{ prop: 'sku', label: '商品信息', locked: true },
		{ prop: 'shop', label: '店铺/站点' },
		{ prop: 'sales7', label: '7日销量' },
		{ prop: 'sales15', label: '15日销量' },
		{ prop: 'sales30', label: '30日销量' },
		{ prop: 'avg', label: '加权日均' },
		{ prop: 'forecast', label: '预估月销量' },
		{ prop: 'hist', label: '历史系数' },
		{ prop: 'fba', label: 'FBA可用/预留' },
		{ prop: 'fbaIn', label: 'FBA在途(W/S/R)' },
		{ prop: 'oversea', label: '海外仓' },
		{ prop: 'domestic', label: '国内仓' },
		{ prop: 'purchase', label: '采购在途/未交' },
		{ prop: 'cover', label: '可售天数' },
		{ prop: 'stockout', label: '预计断货' },
		{ prop: 'lead', label: '补货周期/路径' },
		{ prop: 'suggest', label: '建议补货量' },
		{ prop: 'priority', label: '优先级' },
		{ prop: 'status', label: '计划状态' },
		{ prop: 'cutoff', label: '销量截止' },
		{ prop: 'action', label: '操作', locked: true },
	];
	const {
		columns: replenishColumns,
		visibleColumns: visibleReplenishColumns,
		updateColumns: updateReplenishColumns,
		resetColumns: resetReplenishColumns,
	} = useColumnSetting('amazon:sales:replenish', REPLENISH_COLUMN_META);
	const configurableReplenishColumns = computed(() => visibleReplenishColumns.value.filter(c => !c.locked));

	const state = reactive({
		tableData: [], total: 0, loading: false,
		// 默认按建议补货量降序展示（补货量越高越靠前）
		currentRank: 'finalQty', currentSolt: 'desc',
		queryParams: {
			currentpage: 1, pagesize: 50, groupid: '', marketplaceid: '', search: '',
			owner: '', priority: '', stockoutStatus: '', needReplenish: '', hasInstock: '',
			sortField: 'finalQty', order: 'desc', priorityTop: '', groupBy: 'sku',
		},
	});
	let { tableData, total, loading, queryParams, currentRank, currentSolt } = toRefs(state);
	const rankLabel = ref('建议补货量↓');

	function formatDate(val) { if (!val) return '-'; try { return dateFormat(val); } catch (e) { return String(val).slice(0, 10); } }
	function priorityType(p) { return { '紧急': 'danger', '高': 'warning', '中': 'primary', '低': 'info', '无需补货': 'success' }[p] || 'info'; }

	// 店铺展示：国别缩写-店铺名，如 US-Aecob（后端查询已带出 market / shopName）
	function shopLabel(row) {
		const market = row.market || '';
		const shop = row.shopName || '';
		if (market && shop) return market + '-' + shop;
		return market || shop || row.marketplaceid || '-';
	}
	// 预计断货展示：复用 coverDays(按当前销量卖完库存天数) + stockoutDate(断货日期)
	function stockoutLabel(row) {
		const st = row.stockoutStatus || '';
		if (st === '已断货' || (row.coverDays != null && row.coverDays <= 0)) return '已断货';
		if (st === '无法预测' || st === '数据异常') return st;
		if (row.stockoutDate) {
			const days = row.coverDays == null ? '' : '（约' + row.coverDays + '天）';
			return formatDate(row.stockoutDate) + days;
		}
		return '-';
	}
	// 点击优先级标签：把该状态置顶，再点一次取消
	function togglePriorityTop(p) {
		if (!p) return;
		state.currentRank = 'priority';
		if (state.queryParams.priorityTop === p) {
			state.queryParams.priorityTop = '';
		} else {
			state.queryParams.priorityTop = p;
		}
		state.queryParams.sortField = 'priority';
		state.queryParams.order = 'asc';
		state.queryParams.currentpage = 1;
		updateRankLabel();
		loadData();
	}
	// 表头点击排序（custom）：与右上角排序下拉共用同一套 sortField/order
	function handleSortChange({ prop, order }) {
		if (!prop || !order) return; // 取消排序时保持当前排序，避免跳回无序列
		state.currentRank = prop;
		state.currentSolt = order === 'ascending' ? 'asc' : 'desc';
		state.queryParams.sortField = prop;
		state.queryParams.order = state.currentSolt;
		state.queryParams.priorityTop = ''; // 列排序时清除优先级置顶
		state.queryParams.currentpage = 1;
		updateRankLabel();
		loadData();
	}

	function loadData() {
		state.loading = true;
		replenishApi.list(state.queryParams).then((res) => {
			state.tableData = res.data && res.data.records ? res.data.records : [];
			state.total = res.data && res.data.total ? res.data.total : 0;
			loadSummary();
		}).finally(() => { state.loading = false; });
	}
	function loadSummary() {
		replenishApi.summary(state.queryParams).then((res) => { summary.value = res.data || {}; });
	}
	function handleQuery() { state.queryParams.currentpage = 1; loadData(); }
	function resetQuery() {
		Object.assign(state.queryParams, { search: '', owner: '', priority: '', stockoutStatus: '', needReplenish: '', hasInstock: '' });
		if (groupRef.value) groupRef.value.init();
		handleQuery();
	}
	function changeGroup(obj) {
		state.queryParams.groupid = obj.groupid;
		state.queryParams.marketplaceid = obj.marketplaceid;
		handleQuery();
	}
	function rankChange(val) { state.currentRank = val; state.queryParams.sortField = val; state.queryParams.order = state.currentSolt; if (val !== 'priority') state.queryParams.priorityTop = ''; state.queryParams.currentpage = 1; updateRankLabel(); loadData(); }
	function soltChange(val) { state.currentSolt = val; state.queryParams.sortField = state.currentRank; state.queryParams.order = val; state.queryParams.currentpage = 1; updateRankLabel(); loadData(); }
	function updateRankLabel() {
		const n = rankData.find(x => x.value === state.currentRank);
		const base = n ? n.name : '';
		const top = state.queryParams.priorityTop ? '(' + state.queryParams.priorityTop + '置顶)' : '';
		rankLabel.value = base + top + (state.currentSolt === 'asc' ? '↑' : '↓');
	}
	function onSelectionChange(rows) { selected.value = rows; }

	// 父SKU聚合行：点击父行展开/收起子SKU明细（口径对齐商品分析父ASIN展开）
	function onRowClick(row) {
		if (row && Array.isArray(row.children) && row.children.length && tableRef.value) {
			tableRef.value.toggleRowExpansion(row);
		}
	}
	function rowClassName({ row }) {
		if (row && row.childCount) return 'replenish-parent-row';
		if (row && row.parentAsin) return 'replenish-child-row';
		return '';
	}
	// 父SKU聚合行：批量操作展开为其全部子SKU结果ID
	function rowResultIds(row) {
		if (state.queryParams.groupBy === 'parentsku' && row && Array.isArray(row.childIds) && row.childIds.length) return row.childIds;
		return row && row.id != null ? [row.id] : [];
	}
	function onGroupByChange() {
		if (tableRef.value) tableRef.value.clearSelection();
		state.queryParams.currentpage = 1;
		loadData();
	}
	function openDetail(row) {
		const ids = rowResultIds(row);
		currentId.value = ids.length > 1 ? ids[0] : row.id;
		detailVisible.value = true;
	}
	function openRuleDialog() { ruleVisible.value = true; }
	function onRuleSaved() { ruleVisible.value = false; ElMessage.success('规则已保存'); handleCalculate(); }
	function onRuleRecalc() { handleCalculate(); }

	function handleCalculate() {
		calculating.value = true;
		replenishApi.calculate().then((res) => {
			ElMessage.success('计算完成，共更新 ' + (res.data && res.data.count || 0) + ' 条');
			handleQuery();
		}).finally(() => { calculating.value = false; });
	}

	function addPlan(ids) {
		if (!ids || !ids.length) return;
		ElMessageBox.prompt('请输入调整说明(可选)', '加入补货计划', { inputPlaceholder: '如：618大促备货', inputType: 'textarea' })
			.then(({ value }) => replenishApi.planAdd({ resultIds: ids, header: { remark: value || '' } }))
			.then(() => { ElMessage.success('已加入补货计划，状态已更新为「已加入计划」（可在补货计划中取消并退回「待处理」）'); handleQuery(); })
			.catch(() => {});
	}

	function exportCsv() {
		const cols = ['market','shopName','msku','parentMsku','childCount','sku','asin','salesSeven','salesFifteen','salesMonth','avgSales','forecastMonthSales','seasonFactor','histCoef','historyDataStatus','fbaAvailable','fbaReserved','overseaQty','domesticQty','coverDays','leadDays','finalQty','priority','stockoutStatus','stockoutDate','planStatus'];
		const lines = [cols.join(',')];
		state.tableData.forEach(r => lines.push(cols.map(c => {
			let v = r[c]; if (v instanceof Object && v instanceof Date) v = formatDate(v);
			return '"' + (v == null ? '' : String(v)).replace(/"/g, '""') + '"';
		}).join(',')));
		const blob = new Blob(['\ufeff' + lines.join('\n')], { type: 'text/csv;charset=utf-8' });
		const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = '补货建议.csv'; a.click(); URL.revokeObjectURL(a.href);
	}

	onMounted(() => { loadData(); });
</script>

<style scoped>
	.stat-row { margin-bottom: 4px; }
	.stat-card { text-align: center; }
	.stat-card :deep(.el-card__body) { padding: 5px 8px; }
	.stat-label { font-size: 11px; line-height: 1.2; color: var(--el-text-color-secondary); }
	.stat-value { font-size: 17px; line-height: 1.35; font-weight: 600; color: var(--el-color-primary); }
	.stat-value.warn { color: var(--el-color-warning); }
	.stat-value.danger { color: var(--el-color-danger); }
	.stat-value.small { font-size: 12px; }
	.con-header { margin: 4px 0; }
	.con-header :deep(.el-space) { flex-wrap: wrap; row-gap: 4px; }
	.con-header :deep(.el-select), .con-header :deep(.el-input) { --el-component-size: 28px; }
	.sort-btn { border: 1px solid var(--el-border-color); padding: 6px 10px; }
	.pagination-wrap { display: flex; justify-content: flex-end; margin-top: 6px; }
	.group-switch :deep(.el-radio-button__inner) { padding: 5px 9px; }
	.child-badge { margin-left: 4px; padding: 0 4px; border-radius: 3px; background: var(--el-color-primary-light-9); color: var(--el-color-primary); font-size: 11px; font-weight: 400; }
	.el-table :deep(.replenish-parent-row) { cursor: pointer; font-weight: 600; }
	.el-table :deep(.replenish-child-row td) { background: var(--el-fill-color-lighter); }
	.el-table :deep(.replenish-child-row td:first-child) { border-left: 3px solid var(--el-color-primary-light-5); }
	.el-table :deep(.el-table__cell) { padding: 4px 0; }
	.batch-bar { margin-top: 10px; padding: 8px 12px; background: var(--el-fill-color-light); display: flex; align-items: center; gap: 12px; }
	.plan-entry { margin-top: 6px; }
	.sku-code { color: var(--el-color-primary); font-weight: 500; }
	.text-blue { color: var(--el-color-primary); font-weight: 600; }
	.text-red { color: var(--el-color-danger); }
	.priority-tag { cursor: pointer; }
	.priority-tag:hover { box-shadow: 0 0 0 1px var(--el-color-primary) inset; }
	.sort-dropdown, .col-dropdown { min-width: 150px; padding: 8px; }
	.col-dropdown { display: flex; flex-direction: column; gap: 4px; max-height: 320px; overflow: auto; }
	.sort-title { padding: 4px 12px; color: var(--el-text-color-secondary); }
	.sort-dropdown ul { list-style: none; margin: 0 0 8px; padding: 0; }
	.sort-dropdown li { padding: 6px 12px; cursor: pointer; }
	.sort-dropdown li:hover, .sort-dropdown li.r_active { background: var(--el-fill-color-light); color: var(--el-color-primary); }
</style>

<style>
	.el-dropdown-menu__item:has(.sort-dropdown), .el-dropdown-menu__item:has(.col-dropdown) { padding: 0; }
	.formula-tip-popper { max-width: 480px !important; }
	.formula-tip { max-width: 460px; white-space: normal; line-height: 1.7; font-size: 12px; color: #303133; }
	.formula-tip > div { margin-bottom: 2px; }
</style>
