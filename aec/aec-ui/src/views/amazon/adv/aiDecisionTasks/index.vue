<template>
	<div class="main-sty">
		<div class="stat-bar">
			<span class="title">AI 决策任务中心 · P2</span>
			<span class="tip">决策产出草稿，不直接写亚马逊；confirm 走既有批量中心人工审核闭环。跨层冲突以库存断货风险为最高约束。</span>
			<el-button size="small" type="primary" @click="loadDecisions">加载真实广告漏斗决策</el-button>
			<el-button size="small" @click="openCustom">自定义决策输入</el-button>
		</div>

		<div class="insight-bar" v-if="stateCount">
			<el-tag type="success">可执行草稿 {{ stateCount.EXECUTABLE_DRAFT || 0 }}</el-tag>
			<el-tag type="warning">需人工审查 {{ stateCount.NEEDS_REVIEW || 0 }}</el-tag>
			<el-tag type="danger">阻断 {{ stateCount.BLOCKED || 0 }}</el-tag>
			<span class="tip">共 {{ total }} 条；数据不足的商品不臆造决策。</span>
		</div>

		<el-table :data="rows" border stripe size="small" v-loading="loading" height="calc(100vh - 220px)" row-key="sku" type="expand">
			<el-table-column type="expand">
				<template #default="{ row }">
					<el-descriptions :column="2" border size="small">
						<el-descriptions-item label="L1产品级">{{ row.l1Product }}</el-descriptions-item>
						<el-descriptions-item label="L2 Campaign级">{{ row.l2Campaign }}</el-descriptions-item>
						<el-descriptions-item label="L3关键词级">{{ row.l3Keyword }}</el-descriptions-item>
						<el-descriptions-item label="L4库存级">{{ row.l4Inventory }}</el-descriptions-item>
						<el-descriptions-item label="竞价策略">{{ row.bidStrategy }}</el-descriptions-item>
						<el-descriptions-item label="预算策略">{{ row.budgetStrategy }}</el-descriptions-item>
						<el-descriptions-item label="漏斗诊断" :span="2">{{ row.funnelDiagnosis }}</el-descriptions-item>
						<el-descriptions-item label="冲突" :span="2" v-if="row.conflicts && row.conflicts.length">
							<span class="conflict">{{ row.conflicts.join('; ') }}</span>
						</el-descriptions-item>
						<el-descriptions-item label="决策依据" :span="2">{{ row.reason }}</el-descriptions-item>
					</el-descriptions>
					<div class="draft-section" v-if="row.draftActions && row.draftActions.length">
						<div class="draft-title">Draft 草稿（state/bid 互斥，P列备注，人工审核后 confirm）</div>
						<el-table :data="row.draftActions" border size="mini">
							<el-table-column prop="keyword" label="关键词" width="140" />
							<el-table-column prop="state" label="state" width="100" />
							<el-table-column prop="bid" label="bid" width="90" />
							<el-table-column prop="remark" label="P列备注" min-width="260" />
						</el-table>
					</div>
				</template>
			</el-table-column>
			<el-table-column label="SKU" width="180" fixed="left" prop="sku" sortable>
				<template #default="{ row }"><SkuImageCell :row="row" /></template>
			</el-table-column>
			<el-table-column label="站点" width="120" prop="marketplaceid" sortable>
				<template #default="{ row }">{{ formatSiteLabel(row) }}</template>
			</el-table-column>
			<el-table-column label="决策状态" width="140">
				<template #default="{ row }">
					<el-tag :type="stateType(row.decisionState)" size="small">{{ stateLabel(row.decisionState) }}</el-tag>
				</template>
			</el-table-column>
			<el-table-column prop="adGoal" label="广告目标" width="170" />
			<el-table-column label="决策摘要" min-width="360">
				<template #default="{ row }"><span class="summary-cell">{{ row.summary }}</span></template>
			</el-table-column>
			<el-table-column prop="ruleVersion" label="规则版本" width="130" />
		</el-table>

		<el-dialog title="自定义决策输入" v-model="dialogVisible" width="640px">
			<el-form :model="custom" label-width="140px" size="small">
				<el-form-item label="SKU"><el-input v-model="custom.sku" /></el-form-item>
				<el-form-item label="生命周期标签">
					<el-select v-model="custom.lifecycleTag" style="width:100%">
						<el-option v-for="o in lifecycleOpts" :key="o.v" :label="o.l" :value="o.v" />
					</el-select>
				</el-form-item>
				<el-form-item label="库存状态">
					<el-select v-model="custom.healthStatus" style="width:100%">
						<el-option v-for="s in healthOpts" :key="s" :label="s" :value="s" />
					</el-select>
				</el-form-item>
				<el-form-item label="季节标签">
					<el-select v-model="custom.seasonTag" style="width:100%">
						<el-option label="旺季" value="D_PEAK" /><el-option label="平季" value="D_NORMAL" /><el-option label="淡季" value="D_LOW" />
					</el-select>
				</el-form-item>
				<el-form-item label="经营目标">
					<el-select v-model="custom.goalTag" style="width:100%">
						<el-option label="增长" value="F_GROWTH" /><el-option label="利润" value="F_PROFIT" /><el-option label="清库存" value="F_CLEARANCE" /><el-option label="维持" value="F_HOLD" />
					</el-select>
				</el-form-item>
				<el-form-item label="盈亏平衡ACoS"><el-input-number v-model="custom.breakEvenAcos" :min="0" :max="200" :precision="2" style="width:200px" /></el-form-item>
				<el-form-item label="近7天ACoS"><el-input-number v-model="custom.acos7" :min="0" :max="300" :precision="2" style="width:200px" /></el-form-item>
				<el-form-item label="数据充分"><el-switch v-model="custom.dataEnough" /></el-form-item>
			</el-form>
			<template #footer>
				<el-button @click="dialogVisible=false">取消</el-button>
				<el-button type="primary" @click="runCustom">生成决策</el-button>
			</template>
		</el-dialog>

		<el-dialog title="决策结果" v-model="resultVisible" width="720px">
			<el-descriptions :column="2" border size="small" v-if="customResult">
				<el-descriptions-item label="SKU">{{ customResult.sku }}</el-descriptions-item>
				<el-descriptions-item label="状态">{{ stateLabel(customResult.decisionState) }}</el-descriptions-item>
				<el-descriptions-item label="决策摘要" :span="2">{{ customResult.summary }}</el-descriptions-item>
				<el-descriptions-item label="L1产品级">{{ customResult.l1Product }}</el-descriptions-item>
				<el-descriptions-item label="L4库存级">{{ customResult.l4Inventory }}</el-descriptions-item>
				<el-descriptions-item label="冲突" :span="2" v-if="customResult.conflicts.length">{{ customResult.conflicts.join('; ') }}</el-descriptions-item>
				<el-descriptions-item label="依据" :span="2">{{ customResult.reason }}</el-descriptions-item>
			</el-descriptions>
		</el-dialog>
	</div>
</template>

<script>
import api from '@/api/amazon/adv/aiStrategyApi';

export default {
	name: 'AiDecisionTasks',
	data() {
		return {
			loading: false,
			rows: [],
			total: 0,
			stateCount: null,
			dialogVisible: false,
			resultVisible: false,
			customResult: null,
			lifecycleOpts: [
				{ l: '新品期', v: 'A_NEW' }, { l: '成长期', v: 'A_GROWTH' },
				{ l: '成熟期', v: 'A_MATURE' }, { l: '衰退期', v: 'A_DECLINE' }, { l: 'NEEDS_DATA', v: 'NEEDS_DATA' }
			],
			healthOpts: ['马上断货', '库存不足', '库存合适', '库存冗余'],
			custom: { sku: '', lifecycleTag: 'A_MATURE', healthStatus: '库存合适', seasonTag: 'D_NORMAL', goalTag: 'F_PROFIT', breakEvenAcos: 25, acos7: 20, dataEnough: true }
		};
	},
	mounted() { this.loadDecisions(); },
	methods: {
		loadDecisions() {
			this.loading = true;
			api.decideFromFunnel({ limit: 100 })
				.then(res => {
					const d = res.data || {};
					this.rows = d.decisions || [];
					this.total = d.total || 0;
					this.stateCount = d.stateCount || {};
					// 全站默认规则：SKU 左侧图片（缺失只留占位，不补造）
					if (this.rows.length) this.enrichRowsWithImages(this.rows);
				})
				.finally(() => { this.loading = false; });
		},
		openCustom() { this.dialogVisible = true; },
		runCustom() {
			api.decide({ ...this.custom }).then(res => {
				this.customResult = res.data;
				this.dialogVisible = false;
				this.resultVisible = true;
			});
		},
		stateType(s) { return s === 'EXECUTABLE_DRAFT' ? 'success' : s === 'NEEDS_REVIEW' ? 'warning' : 'danger'; },
		stateLabel(s) { return s === 'EXECUTABLE_DRAFT' ? '可执行草稿' : s === 'NEEDS_REVIEW' ? '需人工审查' : '阻断'; }
	}
};
</script>

<style scoped>
.main-sty { padding: 12px; }
.stat-bar { display: flex; align-items: center; gap: 12px; margin-bottom: 10px; }
.stat-bar .title { font-size: 16px; font-weight: bold; }
.insight-bar { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; padding: 8px; background: #f5f7fa; }
.tip { color: #909399; font-size: 12px; }
.summary-cell { display: inline-block; max-width: 360px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.conflict { color: #f56c6c; }
.draft-section { margin-top: 12px; }
.draft-title { font-weight: bold; margin-bottom: 6px; font-size: 13px; }
</style>
