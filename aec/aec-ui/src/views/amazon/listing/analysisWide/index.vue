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

		<div class="caliber-bar el-white-bg">
			<el-tag type="success" size="small" effect="plain">口径：下单日 stat_date</el-tag>
			<span class="caliber-text">销量/销售额/利润均按所选日期区间聚合（订单报表下单日）；销售额按手册口径 <b>排除取消/多渠道/Pending 金额</b>（Pending 计订单量与销量、不计金额）；毛利润 profit = 手册 28 项公式加项之和（费用为负，ASIN 行不含 G3 店铺级费用）；公式版本 <b>{{ profitFormulaVer || 'formula-v1.0-handbook-28' }}</b>；区间内订单未全部结算时毛利润不计算、不补零，显示 “-”。</span>
			<el-button class="ic-btn" size="small" @click="openRecon">口径与对账 12 条</el-button>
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
				<el-table-column v-else-if="['finalProfit','finalMargin','profit','profitRate'].includes(col.prop)"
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
							<!-- 有值：可点击查看该 SKU 利润详情溯源（任务书 P4/最终验收） -->
							<span v-if="row[col.prop] !== null && row[col.prop] !== undefined && row[col.prop] !== ''"
								class="cell-main profit-detail-link" :title="'查看『'+(row.sku||row.msku||'')+'』利润构成明细'"
								@click="openProfitDetail(row)">{{ col.fmt ? col.fmt(row, { property: col.prop }, row[col.prop]) : row[col.prop] }}<el-icon class="profit-detail-arrow"><Right /></el-icon></span>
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

		<!-- SKU 利润详情溯源抽屉：点最终利润/利润率打开，逐项复算+来源+版本+幂等键（任务书 P4/最终验收） -->
		<el-drawer v-model="profitDetailVisible" size="720px" direction="rtl" :with-header="false"
			class="profit-detail-drawer">
			<div class="pdd-wrap" v-if="profitDetailRow">
				<div class="pdd-head">
					<div class="pdd-title">SKU 利润详情溯源</div>
					<div class="pdd-sub">{{ profitDetailRow.sku || profitDetailRow.msku || '' }}
						<span v-if="profitDetailRow.groupname"> · {{ profitDetailRow.groupname }}</span>
						<span v-if="profitDetailRow.marketplacename"> · {{ profitDetailRow.marketplacename }}</span></div>
					<el-button class="pdd-close" text circle @click="profitDetailVisible = false"><el-icon><EditPen /></el-icon></el-button>
				</div>

				<!-- 手册口径：28 项公式拆解（下单日 stat_date 区间） -->
				<div class="pdd-section">
					<div class="pdd-hero">
						<div class="pdd-hero-label">毛利润 profit（手册 28 项加项，费用为负）<el-tooltip content="依据《销售利润-字段口径与聚合规则指导手册》：仅 G0/G1/G2 可归因到 ASIN 的费用；G3 店铺级费用不摊、只在店铺行计入"><el-icon><QuestionFilled /></el-icon></el-tooltip></div>
						<div class="pdd-hero-value" :class="Number(profitDetailRow.profit) < 0 ? 'neg' : ''">{{ fmtMoney(profitDetailRow, { property: 'profit' }, profitDetailRow.profit) }}</div>
						<div class="pdd-hero-meta">
							销售额 <b>{{ fmtMoney(profitDetailRow, { property: 'salePrice' }, profitDetailRow.salePrice) }}</b>
							<span class="pdd-sep">|</span> 毛利率 <b>{{ fmtMarginPct(profitDetailRow, { property: 'profitRate' }, profitDetailRow.profitRate) }}</b>
							<span class="pdd-sep">|</span> 数据周期 <b>{{ profitDetailRow.profitPeriod || '--' }}</b>
							<span class="pdd-sep">|</span> 结算费用覆盖 <b>{{ profitDetailRow.settlementFlag ? '有' : '无' }}</b>
						</div>
					</div>
					<div class="pdd-table">
						<div class="pdd-row pdd-row-head"><span>28 项公式字段</span><span>金额</span><span>方向</span></div>
						<template v-for="item in handbookProfitRows" :key="item.key">
							<div class="pdd-row" :class="item.sign === '+' ? 'pdd-income' : 'pdd-cost'">
								<span class="pdd-item">{{ item.name }} <span class="pdd-key">{{ item.key }}</span></span>
								<span class="pdd-amt">{{ item.val == null ? '-' : item.val }}</span>
								<span class="pdd-note">{{ item.sign === '+' ? '加项' : '减项' }}</span>
							</div>
						</template>
					</div>
				</div>
				<!-- 旧口径（结算月快照，保留对照） -->
				<div class="pdd-section-title" style="font-size:13px;color:var(--el-text-color-secondary)">旧口径对照 · 结算月快照（运营贡献利润，非本页主口径）</div>

				<!-- 最终利润主卡（唯一展示口径） -->
				<div class="pdd-hero">
					<div class="pdd-hero-label">最终利润 <el-tooltip content="统一引擎运营贡献利润（赛狐口径）：净收入扣除全部可分摊成本费用；店铺级费用不分摊故不扣"><el-icon><QuestionFilled /></el-icon></el-tooltip></div>
					<div class="pdd-hero-value" :class="Number(profitDetailRow.finalProfit) < 0 ? 'neg' : ''">{{ fmtMoney(profitDetailRow, { property: 'finalProfit' }, profitDetailRow.finalProfit) }}</div>
					<div class="pdd-hero-meta">
						利润率 <b>{{ fmtMarginPct(profitDetailRow, { property: 'finalMargin' }, profitDetailRow.finalMargin) }}</b>
						<span class="pdd-sep">|</span> 净销售收入 <b>{{ fmtMoney(profitDetailRow, { property: 'netRevenue' }, profitDetailRow.netRevenue) }}</b>
						<span class="pdd-sep">|</span> 数据完整率 <b>{{ profitDetailRow.profitDataCompleteness != null ? Number(profitDetailRow.profitDataCompleteness).toFixed(0) + '%' : '--' }}</b>
					</div>
					<div class="pdd-flags">
						<el-tag v-if="profitDetailRow.profitEstimated" type="warning" size="small" effect="plain">含估算</el-tag>
						<el-tag v-if="profitDetailRow.profitMissingItems" type="danger" size="small" effect="plain">缺口: {{ profitDetailRow.profitMissingItems }}</el-tag>
						<el-tag v-if="!profitDetailRow.profitEstimated && !profitDetailRow.profitMissingItems" type="success" size="small" effect="plain">数据完整</el-tag>
					</div>
				</div>

				<!-- 逐项瀑布：净收入构成 → 成本费用扣减 → 三层利润 -->
				<div class="pdd-section">
					<div class="pdd-section-title">逐项复算（瀑布）</div>
					<div class="pdd-table">
						<div class="pdd-row pdd-row-head"><span>项目</span><span>金额</span><span>方向</span></div>
						<template v-for="item in profitDetailRows" :key="item.name">
							<div class="pdd-row" :class="{ 'pdd-subtotal': item.isSubtotal, 'pdd-income': item.isIncome, 'pdd-cost': !item.isIncome && !item.isSubtotal }">
								<span class="pdd-item">{{ item.name }}</span>
								<span class="pdd-amt">{{ item.sign }}{{ item.amount }}</span>
		                        <span class="pdd-note">{{ item.isSubtotal ? '小计' : (item.isIncome ? '收入' : '扣减') }}</span>
							</div>
						</template>
					</div>
				</div>

				<!-- 三层利润内部口径（详情可见，主表不展示） -->
				<div class="pdd-section" v-if="profitDetailRow.profitProductGross != null || profitDetailRow.finalProfit != null">
					<div class="pdd-section-title">三层利润口径 <span class="pdd-hint-inline">（内部口径，主表仅展示最终利润）</span></div>
					<div class="pdd-layers">
						<div class="pdd-layer"><span>商品毛利</span><b>{{ fmtMoney(profitDetailRow, {}, profitDetailRow.profitProductGross) }}</b></div>
						<div class="pdd-layer highlight"><span>运营贡献利润 = 最终利润</span><b>{{ fmtMoney(profitDetailRow, {}, profitDetailRow.finalProfit) }}</b></div>
						<div class="pdd-layer"><span>店铺经营利润（含店铺级费用）</span><b>{{ fmtMoney(profitDetailRow, {}, profitDetailRow.profitShopOperating) }}</b></div>
					</div>
				</div>

				<!-- 成本来源与追溯 -->
				<div class="pdd-section">
					<div class="pdd-section-title">来源与追溯</div>
					<div class="pdd-trace">
						<div><span>采购成本来源</span><b>{{ profitDetailRow.profitPurchaseSource || '--' }}</b></div>
						<div><span>头程成本来源</span><b>{{ profitDetailRow.profitInboundSource || '--' }}</b></div>
						<div><span>估算项</span><b>{{ profitDetailRow.profitEstimatedItems || '无' }}</b></div>
						<div><span>公式版本</span><b>{{ profitDetailRow.profitFormulaVersion || '--' }}</b></div>
						<div><span>规则版本</span><b>{{ profitDetailRow.profitRuleVersion || '--' }}</b></div>
						<div><span>原始数据</span><b>{{ profitDetailRow.profitRawDataVersion || '--' }}</b></div>
						<div><span>成本版本</span><b>{{ profitDetailRow.profitCostVersion || '--' }}</b></div>
						<div class="pdd-trace-full"><span>幂等键</span><b :title="profitDetailRow.profitIdempotencyKey">{{ profitDetailRow.profitIdempotencyKey ? profitDetailRow.profitIdempotencyKey.slice(0,16)+'…' : '--' }}</b></div>
					</div>
				</div>
				<!-- 对账口径（P0-01/P0-02）：利润取结算月快照；广告费利润采用广告报表按SKU拆分的同月真实花费，结算快照仅作对照 -->
				<div class="pdd-section">
					<div class="pdd-section-title">口径与对账 <span class="pdd-hint-inline">（利润采用广告报表真实花费，结算快照仅对照）</span></div>
					<div class="pdd-recon">
						<div class="pdd-recon-note">最终利润基于该 SKU <b>最近结算月</b> 的财务快照；左侧销量/销售额列按 <b>所选日期区间</b> 统计，两者时间基准不同，请勿直接用销售额除以利润。</div>
						<div><span>结算基准月</span><b>{{ profitDetailRow.settlePeriod || '--' }}</b></div>
						<div><span>广告费(利润采用·广告报表真实花费)</span><b>{{ fmtMoney(profitDetailRow, {}, profitDetailRow.rptAdvSpendLive) }}</b></div>
						<div><span>广告费(结算快照·仅对照)</span><b>{{ fmtMoney(profitDetailRow, {}, profitDetailRow.rptAdvSpendFee) }}</b></div>
						<div v-if="profitDetailRow.rptAdvSpendLive != null && profitDetailRow.rptAdvSpendFee != null"
							 :class="adSpendDiffClass(profitDetailRow)">
							<span>差异(真实 − 快照)</span>
							<b>{{ fmtMoney(profitDetailRow, {}, Number(profitDetailRow.rptAdvSpendLive) - Number(profitDetailRow.rptAdvSpendFee)) }}</b>
						</div>
						<div v-else class="pdd-recon-note">广告报表同月花费暂无数据，差异无法计算；利润回退结算快照（不补零、不臆造）。</div>
					</div>
				</div>
				<div class="pdd-disclaimer">口径：结算净收入已含佣金/FBA配送费/退款/促销/销售税，运营层不重复扣减；采购 FIFO 优先、缺失不补零。计算时间以引擎版本为准。</div>
			</div>
		</el-drawer>

		<!-- 口径与对账 12 条 + 店铺级 G3 汇总 -->
		<el-drawer v-model="reconVisible" size="820px" direction="rtl" :with-header="false">
			<div class="recon-wrap">
				<div class="pdd-head">
					<div class="pdd-title">口径与对账（{{ dateRange[0] }} ~ {{ dateRange[1] }}）</div>
					<div class="pdd-sub">时间基准：订单报表下单日 stat_date（订单报表 purchase_date 为站点本地时间）｜公式：{{ profitFormulaVer || 'formula-v1.0-handbook-28' }}（28 项加项）</div>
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
				</div>
				<div class="pdd-section">
					<div class="pdd-section-title">对账验收 12 条 <span class="pdd-hint-inline">（PASS 通过 / FAIL 不通过 / SKIP 未接入或数据不足）</span></div>
					<el-table :data="reconRows" border size="small" v-loading="reconLoading">
						<el-table-column prop="checkCode" label="#" width="46" />
						<el-table-column prop="checkName" label="检查项" width="200" />
						<el-table-column prop="status" label="状态" width="78">
							<template #default="{ row }">
								<el-tag :type="row.status === 'PASS' ? 'success' : (row.status === 'FAIL' ? 'danger' : 'info')" size="small">{{ row.status }}</el-tag>
							</template>
						</el-table-column>
						<el-table-column prop="detail" label="说明" min-width="260" show-overflow-tooltip />
					</el-table>
				</div>
				<div class="pdd-section" v-if="shopSummary">
					<div class="pdd-section-title">G3 店铺级费用明细 <span class="pdd-hint-inline">（仅店铺行，不摊到 ASIN）</span></div>
					<el-table :data="shopSummary.g3Detail || []" border size="small">
						<el-table-column prop="feeName" label="费用项" min-width="180" />
						<el-table-column prop="formulaField" label="公式字段" width="140" />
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
	sales7:{title:'区间销量',width:'100',group:'sale',sortable:true,fmt:'int'},
	sales15:{title:'15日销量',width:'100',group:'sale',sortable:true,fmt:'int'},
	sales30:{title:'30日销量',width:'100',group:'sale',sortable:true,fmt:'int'},
	order7:{title:'区间订单量',width:'105',group:'sale',sortable:true,fmt:'int'},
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
	/* 手册口径（2026-12-18）：下单日 stat_date 区间聚合，与销量/销售额同区间同源 */
	salePrice:{title:'销售额(下单日)',width:'125',group:'sale',fmt:'money'},
	saleNum:{title:'销量(下单日)',width:'110',group:'sale',fmt:'int'},
	orderNum:{title:'订单量(下单日)',width:'120',group:'sale',fmt:'int'},
	profit:{title:'毛利润(手册口径)',width:'130',group:'profit',fmt:'money'},
	profitRate:{title:'毛利率',width:'95',group:'profit',fmt:'marginPct'},
	refundPrice:{title:'退款',width:'100',group:'profit',fmt:'money'},
	refundNum:{title:'退款量',width:'85',group:'profit',fmt:'int'},
	purchaseRefundPrice:{title:'原单退款',width:'105',group:'profit',fmt:'money'},
	promotionPrice:{title:'促销折扣',width:'105',group:'profit',fmt:'money'},
	promotionTotalAmount:{title:'推广费',width:'100',group:'profit',fmt:'money'},
	amazonCommissionPrice:{title:'销售佣金',width:'105',group:'profit',fmt:'money'},
	shippingPrice:{title:'配送费',width:'100',group:'profit',fmt:'money'},
	adTotalCost:{title:'广告花费(日表)',width:'115',group:'profit',fmt:'money'},
	storageFeeAmount:{title:'仓储费',width:'95',group:'profit',fmt:'money'},
	serviceFeeAmount:{title:'服务费',width:'95',group:'profit',fmt:'money'},
	purchaseCost:{title:'采购成本',width:'105',group:'profit',fmt:'money'},
	headTripPrice:{title:'头程费用',width:'105',group:'profit',fmt:'money'},
	compensationAmount:{title:'赔偿',width:'90',group:'profit',fmt:'money'},
	revenueAmount:{title:'清算',width:'90',group:'profit',fmt:'money'},
	otherPriceAmount:{title:'其他费',width:'95',group:'profit',fmt:'money'},
	shippingChargebackAmount:{title:'运费扣回',width:'100',group:'profit',fmt:'money'},
	giftwrapChargebackAmount:{title:'礼品包装扣回',width:'115',group:'profit',fmt:'money'},
	taxPrice:{title:'税费',width:'90',group:'profit',fmt:'money'},
	withheldTaxAmount:{title:'代扣税',width:'90',group:'profit',fmt:'money'},
	giftWrapAmount:{title:'礼品包装费',width:'105',group:'profit',fmt:'money'},
	shippingChargeAmount:{title:'买家运费',width:'100',group:'profit',fmt:'money'},
	orderOtherPriceAmount:{title:'订单其他费',width:'105',group:'profit',fmt:'money'},
	finalProfit:{title:'运营贡献利润(旧·结算月)',width:'165',group:'profit',sortable:true,fmt:'money'},
	finalMargin:{title:'旧口径利润率',width:'105',group:'profit',sortable:true,fmt:'marginPct'},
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
	sales7:'区间销量：所选日期区间（下单日 stat_date）内订单商品数之和（含 Pending 数量；取消/移除/多渠道剔除），来自 fact_order_asin_day 事实层，与销量(下单日)同源',
	sales15:'15日销量：近15天订单商品数之和，取自销售汇总快照 t_product_in_order',
	sales30:'30日销量：近30天订单商品数之和，取自销售汇总快照 t_product_in_order',
	order7:'区间订单量：所选区间内 COUNT(DISTINCT order_id) 去重订单数（fact_order_asin_day 桥表）',
	order30:'30日订单量：近30天订单数之和，取自销售汇总快照 t_product_in_order',
	avgSalesDay:'日均销量 = 区间销量 ÷ 区间天数',
	sessions:'Sessions（访客数）：近7天会话数之和，取自亚马逊「销售和流量」报表；注意亚马逊对流量数据有结算延迟，未结算日期为 0',
	pv:'页面浏览量PV：近7天 Page Views 之和，取自亚马逊「销售和流量」报表；与 Sessions 同口径同时间窗，未结算日期为 0',
	conversionRate:'转化率 = 近7天订单商品数(Units Ordered) ÷ 近7天 Sessions × 100%',
	buybox:'BuyBox占比 = 近7天 Featured Offer(Buy Box) 百分比的均值',
	unitsOrdered:'订单商品数：近7天 Units Ordered 之和，取自亚马逊「销售和流量」报表',
	adCtr:'点击率 = 广告点击量 ÷ 广告曝光量 × 100%（近7天广告快照）',
	adCpc:'CPC（单次点击成本）= 广告花费 ÷ 广告点击量（近7天广告快照）',
	adAcos:'ACoS = 广告花费 ÷ 广告销售额 × 100%（近7天广告快照）',
	profit:'毛利润 profit（手册 28 项公式）= 销售额 + 退款(负) + 促销折扣(负) + 礼品包装费 + 买家运费 + 税费 + 代扣税(负) + 配送费(负) + 佣金(负) + 运费扣回(负) + 礼品包装扣回(负) + 订单其他费(负) + 赔偿 + 广告花费(负) + 推广费(负) + 仓储费(负) + 服务费(负) + 清算 ± + 其他费(负) + 采购成本(负) + 头程(负) + 测评费(负) + ASIN自定义费 ±；按订单报表下单日 stat_date 归集，G3 店铺级费用（月租、未归因广告等）不摊入 ASIN 行；仅当该 SKU-日应结算订单已全部结算时输出，否则返回 NULL 不补零、不估算。',
	profitRate:'毛利率 = 毛利润 profit ÷ 销售额 salePrice × 100%（同区间同口径）；销售额≤0 或无利润数据显示 --',
	salePrice:'销售额 salePrice = Σ 订单行 item_price（订单报表），排除取消/多渠道/Pending 金额（Pending 计数量、不计金额，手册 §1.4）；按所选区间（下单日 stat_date）聚合',
	refundPrice:'退款 refundPrice = 结算 Refund 交易 9 类金额行之和（Principal/Tax/Shipping/Promotion/Commission/RefundCommission/ShippingChargeback/Other 等），按退款日 posted_date 归集，费用为负',
	refundNum:'退款量 refundNum = 退货报表（t_amz_returns_report）按退款日去重 quantity 之和（不按 9 类金额行数量计）',
	purchaseRefundPrice:'原单退款 purchaseRefundPrice = 退款金额回挂原下单日 stat_date 的合计，与 refundPrice 互斥，不重复进利润公式',
	promotionPrice:'促销折扣 promotionPrice = 订单行 Promotion 折扣（商品+运费，负数）',
	promotionTotalAmount:'推广费 promotionTotalAmount = Coupon/Deal/Vine 等促销费用（店铺级 G3）',
	amazonCommissionPrice:'销售佣金 amazonCommissionPrice = 结算 Order 交易 ItemFees/Commission（负数）；退款退回佣金计入 refundPrice',
	shippingPrice:'配送费 shippingPrice = 结算 FBA Pick&Pack（FBAPerUnitFulfillmentFee，负数）',
	adTotalCost:'广告花费 adTotalCost = Ads API spAdvertisedProduct 日表按 adId→SKU 归因的 cost 之和，按广告日 bydate 归集（不用结算月快照）；无 SKU/amzn.* 的未归因花费进 G3 店铺行',
	storageFeeAmount:'仓储费 storageFeeAmount = 结算月仓储/长期仓储费，按 G1 分摊：M1 按计费月天数摊到日 → M2 按当日销量占比到 SKU（无销量日残差进 G3）',
	serviceFeeAmount:'服务费 serviceFeeAmount = 退货处理/入库配置/弃置/分级转售等服务费；店铺月租(Subscription Fee)属 G3 店铺级不摊',
	purchaseCost:'采购成本 purchaseCost = 月汇总单位采购成本（local_price 优先，FIFO 兜底）× 当日销量，按销量归属（M2）',
	headTripPrice:'头程费用 headTripPrice = 月汇总单位头程（local_shipment_item_fee 优先，FIFO/利润表头程兜底）× 当日销量',
	compensationAmount:'赔偿 compensationAmount = 结算 FBA Inventory Reimbursement 赔偿/追回',
	revenueAmount:'清算 revenueAmount = FBA Liquidation 收入与调整',
	otherPriceAmount:'其他费 otherPriceAmount = 账户调整/其他交易中计入利润的杂项',
	shippingChargebackAmount:'买家运费扣除 shippingChargebackAmount = 结算 ShippingChargeback（负数）',
	giftwrapChargebackAmount:'礼品包装费扣除 giftwrapChargebackAmount = 结算 GiftwrapChargeback（负数）',
	taxPrice:'税费 taxPrice = 买家支付的销售税（含运费税/礼品包装税）',
	withheldTaxAmount:'商城代扣税 withheldTaxAmount = MarketplaceFacilitatorTax（平台代扣代缴）',
	giftWrapAmount:'礼品包装费 giftWrapAmount = 订单行 gift-wrap-price',
	shippingChargeAmount:'买家运费 shippingChargeAmount = 订单行 shipping-price',
	orderOtherPriceAmount:'订单其他费 orderOtherPriceAmount = 结算订单级其他费用（如 Variable closing fee）',
	finalProfit:'【旧口径·结算月快照，仅对照】最终利润 = 统一销售利润引擎的「运营贡献利润」(赛狐口径)：结算净收入(已含佣金/FBA/退款/促销/税) − 采购成本(FIFO优先，缺失用本地产品价格兜底) − 头程 − 广告(取广告报表按SKU拆分的同月真实花费，不再用结算快照) − 优惠券 − 仓储服务 − 清算/预留分摊 − 其他本地费 − VAT；所有能分摊到SKU的费用全部扣除，店铺级费用不分摊故不扣。【重要口径】最终利润取该SKU最近一个结算月的财务快照，与左列「销量/销售额」所选日期区间不是同一时间基准，两者不可直接相除或相减；点击数字可查看结算基准月及广告费(利润采用真实值 vs 结算快照)的对账差异。',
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
	profitFormulaVer: '',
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
		// 手册口径（2026-12-18）新增列：用户已有自定义列配置里没有这些字段时，自动插到"旧口径利润列"之前
		const newProps = ['salePrice','saleNum','orderNum','profit','profitRate','refundPrice','refundNum',
			'purchaseRefundPrice','amazonCommissionPrice','shippingPrice','adTotalCost','storageFeeAmount',
			'serviceFeeAmount','promotionPrice','promotionTotalAmount','purchaseCost','headTripPrice'];
		const exist = new Set(cols.map(c => c.prop));
		const extra = newProps.filter(pp => !exist.has(pp) && COL_DEF[pp]).map(pp => makeCol(pp, COL_DEF[pp]));
		if (extra.length) {
			const idx = cols.findIndex(c => c.prop === 'finalProfit');
			if (idx >= 0) cols.splice(idx, 0, ...extra); else cols.push(...extra);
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
	// 手册口径（2026-12-18）：始终按所选日期区间调用 wideListByPeriod，
	// 销量/销售额/毛利润/28 项分项统一按同一区间（下单日 stat_date）聚合，不再混合快照与结算月。
	if (dateRange.value && dateRange.value.length === 2) {
		params.beginDate = dateRange.value[0];
		params.endDate = dateRange.value[1];
	}
	params.compareMode = compareMode.value;
	if (compareMode.value === 'custom' && cmpRange.value && cmpRange.value.length === 2) {
		params.compareBegin = cmpRange.value[0];
		params.compareEnd = cmpRange.value[1];
	}
	return productAnalysisWideApi.wideListByPeriod(params).then(res => {
		const rows = (res.data && res.data.records) || [];
		state.tableData.records = rows;
		state.tableData.total = (res.data && res.data.total) || 0;
		state.profitFormulaVer = rows.length ? (rows[0].profitFormulaVer || '') : state.profitFormulaVer;
	}).catch(() => {
		// 回退旧接口，保证页面可用（新字段为空显示 '-'）
		return productAnalysisWideApi.wideList(params).then(res => {
			state.tableData.records = (res.data && res.data.records) || [];
			state.tableData.total = (res.data && res.data.total) || 0;
		});
	}).finally(() => { loading.value = false; });
}

// ===== 口径与对账 12 条（手册第 7 章） =====
const reconVisible = ref(false);
const reconLoading = ref(false);
const reconRows = ref([]);
const shopSummary = ref(null);
function openRecon() {
	reconVisible.value = true;
	const b = dateRange.value && dateRange.value[0], e = dateRange.value && dateRange.value[1];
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
function fmtPlain(v) {
	return (v === null || v === undefined || v === '') ? '-' : Number(v).toFixed(2);
}

// ===== 手册口径 28 项明细（详情抽屉） =====
const HANDBOOK_ITEMS = [
	['salePrice', '销售额', '+'], ['refundPrice', '退款(9类)', '-'], ['promotionPrice', '促销折扣', '-'],
	['giftWrapAmount', '礼品包装费', '+'], ['shippingChargeAmount', '买家运费', '+'], ['taxPrice', '税费', '+'],
	['withheldTaxAmount', '商城代扣税', '-'], ['shippingPrice', '物流配送费', '-'], ['amazonCommissionPrice', '销售佣金', '-'],
	['shippingChargebackAmount', '买家运费扣除', '-'], ['giftwrapChargebackAmount', '礼品包装扣回', '-'],
	['orderOtherPriceAmount', '订单其他费', '-'], ['compensationAmount', '赔偿', '+'], ['adTotalCost', '广告花费', '-'],
	['promotionTotalAmount', '推广费', '-'], ['storageFeeAmount', '仓储费', '-'], ['serviceFeeAmount', '服务费', '-'],
	['revenueAmount', '清算', '±'], ['otherPriceAmount', '其他费', '-'], ['purchaseCost', '采购成本', '-'],
	['headTripPrice', '头程费用', '-'], ['evaluationFee', '测评费用', '-'], ['customAsinFee', 'ASIN自定义费', '±']
];
const handbookProfitRows = computed(() => {
	const r = profitDetailRow.value;
	if (!r) return [];
	return HANDBOOK_ITEMS.map(([key, name, sign]) => ({
		key, name, sign,
		val: (r[key] === null || r[key] === undefined) ? null : Number(r[key]).toFixed(2)
	}));
});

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
// 广告费实时值>结算快照时标红提示"快照落后"，相等/更低标普通色（仅对账展示，不改利润）
function adSpendDiffClass(row) {
	const diff = Number(row.rptAdvSpendLive) - Number(row.rptAdvSpendFee);
	return diff > 0.01 ? 'pdd-recon-diff warn' : 'pdd-recon-diff';
}
function gotoMaterial(row) {
	const sku = row.msku || row.sku || '';
	if (navigator.clipboard && sku) {
		navigator.clipboard.writeText(sku).catch(() => {});
	}
	ElMessage.success('已复制本地SKU「' + sku + '」，请到「ERP 产品管理」按此SKU补录采购成本与尺寸');
}

// ===== SKU 利润详情溯源抽屉（任务书 P4/最终验收：可解释任意SKU、每笔费用可追溯）=====
const profitDetailVisible = ref(false);
const profitDetailRow = ref(null);
function openProfitDetail(row) {
	profitDetailRow.value = row;
	profitDetailVisible.value = true;
}
// breakdown 名称 → 展示分类/符号方向：收入项(+), 成本/费用项(−扣减)
const BREAKDOWN_INCOME = new Set(['净销售收入','销售额','买家运费收入','礼品包装费收入','税费收入','赔偿收入']);
const BREAKDOWN_ORDER = [
	'销售额','买家运费收入','礼品包装费收入','税费收入','赔偿收入','商品及运费折扣','净销售收入',
	'商品采购成本','商品头程成本','平台交易费','退款及相关','秒杀优惠券Vine','广告推广费',
	'仓储及服务费','测评费用','ASIN自定义费','其他运营费','店铺级费用'
];
function fmtPddMoney(v) {
	return (v === null || v === undefined || v === '') ? '-' : Number(v).toFixed(2);
}
// 详情逐项明细：从后端 breakdown JSON 还原，按固定顺序展示，标注收入/扣减方向
const profitDetailRows = computed(() => {
	const row = profitDetailRow.value;
	if (!row || !row.profitBreakdown) return [];
	let map = {};
	try { map = JSON.parse(row.profitBreakdown) || {}; } catch (e) { return []; }
	const keys = BREAKDOWN_ORDER.filter(k => map[k] !== undefined && map[k] !== null);
	// 兼容新增项：未在固定顺序里的键追加在后
	Object.keys(map).forEach(k => { if (!keys.includes(k) && map[k] != null) keys.push(k); });
	return keys.map(k => {
		const income = BREAKDOWN_INCOME.has(k);
		return {
			name: k,
			amount: fmtPddMoney(map[k]),
			isIncome: income,
			isSubtotal: k === '净销售收入',
			sign: income ? '+' : '−'
		};
	});
});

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
	'salePrice','saleNum','orderNum','profit','refundPrice','refundNum','promotionPrice','promotionTotalAmount',
	'amazonCommissionPrice','shippingPrice','adTotalCost','storageFeeAmount','serviceFeeAmount','purchaseCost',
	'headTripPrice','compensationAmount','revenueAmount','otherPriceAmount','taxPrice','withheldTaxAmount',
	'giftWrapAmount','shippingChargeAmount','shippingChargebackAmount','giftwrapChargebackAmount',
	'orderOtherPriceAmount','purchaseRefundPrice','evaluationFee','customAsinFee',
	'fbaFulfillable','fbaAvailable','fbaInbound','reservedTransfers','reservedProcessing',
	'reservedCustomerOrders','inboundWorking','inboundShipped','inboundReceiving','fbaUnsellable',
	'researching','suggestedReplenish','age0to90','age91to180','age181to270','age271to365','age365plus',
	'returnCount'];
function getSummaries({ columns, data }) {
	const sums = [];
	const sum = {};
	SUM_COLS.forEach(k => sum[k] = 0);
	// 手册 §4.5-b：合计行比率按 Σ分子 ÷ Σ分母 重算；缺利润的行不参与利润合计与毛利率分母
	let profitValSum = 0, profitSaleBase = 0, hasProfit = false;
	let finalProfitSum = 0, finalRevBase = 0, hasFinalProfit = false;
	data.forEach(r => {
		SUM_COLS.forEach(k => { const v = Number(r[k]); if (!isNaN(v)) sum[k] += v; });
		if (r.profit !== null && r.profit !== undefined && r.profit !== '' && !isNaN(Number(r.profit))) {
			hasProfit = true; profitValSum += Number(r.profit); profitSaleBase += Number(r.salePrice) || 0;
		}
		if (r.finalProfit !== null && r.finalProfit !== undefined && r.finalProfit !== '' && !isNaN(Number(r.finalProfit))) {
			hasFinalProfit = true; finalProfitSum += Number(r.finalProfit); finalRevBase += Number(r.netRevenue) || 0;
		}
	});
	columns.forEach((col, idx) => {
		const p = col.property;
		if (idx === 0) { sums[idx] = '合计'; return; }
		if (SUM_COLS.includes(p)) {
			const isMoney = COL_DEF[p] && COL_DEF[p].fmt === 'money';
			sums[idx] = isMoney ? fmtMoneyRaw(sum[p]) : fmtNumRaw(sum[p]);
			return;
		}
		if (p === 'profitRate') {
			sums[idx] = (hasProfit && profitSaleBase > 0) ? (profitValSum / profitSaleBase * 100).toFixed(2) + '%' : '--';
			return;
		}
		if (p === 'finalMargin') {
			sums[idx] = (hasFinalProfit && finalRevBase > 0) ? (finalProfitSum / finalRevBase * 100).toFixed(2) + '%' : '--';
			return;
		}
		if (p === 'adAcos') { sums[idx] = sum.adSales ? (sum.adSpend / sum.adSales * 100).toFixed(2) + '%' : '-'; return; }
		if (p === 'adCtr') { sums[idx] = sum.adImpressions ? (sum.adClicks / sum.adImpressions * 100).toFixed(2) + '%' : '-'; return; }
		if (p === 'adCpc') { sums[idx] = sum.adClicks ? (sum.adSpend / sum.adClicks).toFixed(2) : '-'; return; }
		if (p === 'conversionRate') { sums[idx] = sum.sessions ? (sum.order7 / sum.sessions * 100).toFixed(2) + '%' : '-'; return; }
		sums[idx] = '';
	});
	return sums;
}
function fmtNumRaw(v) { return (v === null || v === undefined || isNaN(v)) ? '' : Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 1 }); }
function fmtMoneyRaw(v) { return (v === null || v === undefined || isNaN(v)) ? '' : Number(v).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }); }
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
/* 最终利润可点击查看详情 */
.profit-detail-link { cursor: pointer; color: var(--el-color-primary); display: inline-flex; align-items: center; gap: 2px; }
.profit-detail-link:hover { text-decoration: underline; }
.profit-detail-arrow { font-size: 11px; opacity: .6; }
/* SKU 利润详情溯源抽屉 */
.pdd-wrap { padding: 4px 8px 24px; }
.pdd-head { position: relative; border-bottom: 1px solid var(--el-border-color-lighter); padding-bottom: 14px; margin-bottom: 16px; }
.pdd-title { font-size: 18px; font-weight: 700; }
.pdd-sub { font-size: 13px; color: var(--el-text-color-secondary); margin-top: 4px; }
.pdd-close { position: absolute; right: 0; top: 0; }
.pdd-hero { background: linear-gradient(135deg, var(--el-color-primary-light-9), var(--el-fill-color)); border: 1px solid var(--el-border-color-lighter); border-radius: 10px; padding: 16px 18px; margin-bottom: 18px; }
.pdd-hero-label { font-size: 13px; color: var(--el-text-color-secondary); display: flex; align-items: center; gap: 4px; }
.pdd-hero-value { font-size: 34px; font-weight: 800; line-height: 1.3; margin: 4px 0 8px; color: var(--el-color-primary); }
.pdd-hero-value.neg { color: #d9001b; }
.pdd-hero-meta { font-size: 13px; color: var(--el-text-color-regular); }
.pdd-hero-meta b { color: var(--el-text-color-primary); }
.pdd-sep { color: var(--el-border-color); margin: 0 8px; }
.pdd-flags { margin-top: 10px; display: flex; gap: 8px; flex-wrap: wrap; }
.pdd-section { margin-bottom: 18px; }
.pdd-section-title { font-size: 14px; font-weight: 700; margin-bottom: 10px; padding-left: 8px; border-left: 3px solid var(--el-color-primary); }
.pdd-hint-inline { font-size: 12px; font-weight: 400; color: var(--el-text-color-secondary); }
.pdd-table { width: 100%; }
.pdd-row { display: grid; grid-template-columns: 1fr 120px 60px; gap: 8px; padding: 7px 10px; font-size: 13px; border-bottom: 1px solid var(--el-border-color-lighter); }
.pdd-row-head { background: var(--el-fill-color-light); font-weight: 600; color: var(--el-text-color-secondary); border-radius: 4px 4px 0 0; }
.pdd-row .pdd-amt { text-align: right; font-variant-numeric: tabular-nums; }
.pdd-row .pdd-note { text-align: right; color: var(--el-text-color-placeholder); font-size: 12px; }
.pdd-row.pdd-income .pdd-amt { color: #16a34a; }
.pdd-row.pdd-cost .pdd-amt { color: var(--el-text-color-primary); }
.pdd-row.pdd-subtotal { background: var(--el-color-primary-light-9); font-weight: 700; }
.pdd-row.pdd-subtotal .pdd-amt { color: var(--el-color-primary); }
.pdd-layers { display: flex; flex-direction: column; gap: 6px; }
.pdd-layer { display: flex; justify-content: space-between; padding: 9px 12px; background: var(--el-fill-color-light); border-radius: 5px; font-size: 13px; }
.pdd-layer.highlight { background: var(--el-color-primary-light-9); border: 1px solid var(--el-color-primary-light-5); font-weight: 700; }
.pdd-layer b { font-variant-numeric: tabular-nums; }
.pdd-trace { display: grid; grid-template-columns: 1fr 1fr; gap: 8px 16px; font-size: 13px; }
.pdd-trace > div { display: flex; flex-direction: column; gap: 2px; }
.pdd-trace-full { grid-column: 1 / -1; }
.pdd-trace span { color: var(--el-text-color-secondary); font-size: 12px; }
.pdd-trace b { color: var(--el-text-color-primary); font-weight: 600; word-break: break-all; }
.pdd-disclaimer { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; background: var(--el-fill-color-light); padding: 10px 12px; border-radius: 5px; margin-top: 4px; }
.pdd-recon { display: grid; grid-template-columns: 1fr 1fr; gap: 8px 16px; font-size: 13px; }
.pdd-recon > div { display: flex; flex-direction: column; gap: 2px; }
.pdd-recon span { color: var(--el-text-color-secondary); font-size: 12px; }
.pdd-recon b { color: var(--el-text-color-primary); font-weight: 600; font-variant-numeric: tabular-nums; }
.pdd-recon-note { grid-column: 1 / -1; font-size: 12px; line-height: 1.6; color: var(--el-text-color-secondary); background: var(--el-fill-color-light); padding: 8px 10px; border-radius: 5px; }
.pdd-recon-diff.warn b { color: var(--el-color-danger); }
</style>
