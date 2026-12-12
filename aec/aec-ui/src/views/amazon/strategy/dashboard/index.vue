<template>
	<div class="main-sty">
		<div class="stat-bar">
			<span class="title">经营决策驾驶舱 · P4（影子模式）</span>
			<span class="tip">
				五级优先级：P0数据门禁 > P1断货保护 > P2经营目标 > P3控成本 > P4扩量。
				所有建议均为影子草稿，不写亚马逊、不下采购单、不改经营规则；confirm 须走人工审核。
			</span>
			<el-button size="small" @click="runDry">影子预演(不写库)</el-button>
			<el-button size="small" type="primary" @click="runWrite">生成影子决策(写留痕)</el-button>
		</div>

		<!-- 今日 AI 提醒 -->
		<div class="alert-bar" v-if="alerts.length">
			<span class="alert-title">今日 AI 提醒</span>
			<el-tag v-for="a in alerts" :key="a.type" :type="alertTag(a.type)">
				{{ a.type }} {{ a.count }}
			</el-tag>
			<span class="tip">影子运行结果，供人工盯盘参考，不自动执行。</span>
		</div>

		<!-- KPI 四组 -->
		<div class="kpi-grid">
			<div class="kpi-card">
				<div class="kpi-head">决策状态分布</div>
				<div class="kpi-body">
					<el-tag v-for="k in byState" :key="k.k" :type="stateTag(k.k)" style="margin-right:8px">
						{{ stateLabel(k.k) }} {{ k.n }}
					</el-tag>
					<span v-if="!byState.length" class="muted">暂无数据</span>
				</div>
			</div>
			<div class="kpi-card">
				<div class="kpi-head">优先级分布</div>
				<div class="kpi-body">
					<el-tag v-for="k in byPriority" :key="k.k" type="info" style="margin-right:8px">
						{{ k.k }} {{ k.n }}
					</el-tag>
					<span v-if="!byPriority.length" class="muted">暂无数据</span>
				</div>
			</div>
			<div class="kpi-card">
				<div class="kpi-head">经营 KPI（四组）</div>
				<div class="kpi-body small">
					库存：断货率/周转率/冗余金额 · 利润：单位贡献利润/毛利率真实性<br />
					广告：TACOS/高效词占比/浪费花费 · 决策：采纳率/否决率/偏差收敛
				</div>
			</div>
			<div class="kpi-card">
				<div class="kpi-head">效果学习</div>
				<div class="kpi-body small" v-if="learningData">
					偏差样本 {{ learningData.sampleRows }} · MAPE {{ mapeText }}<br />
					<span class="muted">{{ learningNote }}</span>
				</div>
				<div class="kpi-body small" v-else>暂无反馈样本（影子运行积累后生效）</div>
			</div>
		</div>

		<!-- 决策任务中心 -->
		<div class="section-title">AI 决策任务中心（影子草稿）</div>
		<el-form :inline="true" class="filter-bar" size="small">
			<el-form-item label="状态">
				<el-select v-model="form.state" clearable placeholder="全部" style="width:170px">
					<el-option label="可执行草稿 EXECUTABLE_DRAFT" value="EXECUTABLE_DRAFT" />
					<el-option label="需人工审核 NEEDS_REVIEW" value="NEEDS_REVIEW" />
					<el-option label="已阻断 BLOCKED" value="BLOCKED" />
				</el-select>
			</el-form-item>
			<el-form-item label="优先级">
				<el-select v-model="form.priority" clearable placeholder="全部" style="width:110px">
					<el-option v-for="p in ['P0','P1','P2','P3','P4']" :key="p" :label="p" :value="p" />
				</el-select>
			</el-form-item>
			<el-form-item><el-button @click="loadRecords">查询</el-button></el-form-item>
		</el-form>

		<el-table :data="rows" size="small" border v-loading="loading" max-height="560">
			<el-table-column label="SKU" width="180" fixed="left" prop="sku" sortable>
				<template #default="{ row }"><SkuImageCell :row="row" /></template>
			</el-table-column>
			<el-table-column label="站点" width="120" prop="marketplaceid" sortable>
				<template #default="{ row }">{{ formatSiteLabel(row) }}</template>
			</el-table-column>
			<el-table-column prop="priority" label="优先级" width="80" align="center">
				<template #default="s"><el-tag size="mini" :type="priorityTag(s.row.priority)">{{ s.row.priority }}</el-tag></template>
			</el-table-column>
			<el-table-column prop="decisionState" label="状态" width="170">
				<template #default="s"><el-tag size="mini" :type="stateTag(s.row.decisionState)">{{ stateLabel(s.row.decisionState) }}</el-tag></template>
			</el-table-column>
			<el-table-column prop="action" label="经营动作" width="150" />
			<el-table-column prop="priorityReason" label="触发原因" min-width="200" show-overflow-tooltip />
			<el-table-column prop="adGoal" label="广告策略(草稿)" min-width="200" show-overflow-tooltip />
			<el-table-column prop="reviewStatus" label="审核状态" width="100">
				<template #default="s"><span :class="s.row.reviewStatus === 'REJECTED' ? 'danger' : ''">{{ reviewLabel(s.row.reviewStatus) }}</span></template>
			</el-table-column>
			<el-table-column label="操作" width="90" fixed="right">
				<template #default="s">
					<el-button size="mini" type="text" @click="openDetail(s.row)">详情</el-button>
				</template>
			</el-table-column>
		</el-table>
		<div class="pager">
			<el-pagination background layout="total, prev, pager, next" :total="total" :page-size="form.limit"
				v-model:current-page="form.page" @current-change="loadRecords" />
		</div>

		<!-- 决策详情抽屉 -->
		<el-drawer v-model="detailVisible" size="520px" :with-header="true" title="影子决策详情">
			<div v-if="detail" class="detail">
				<div class="detail-row"><b>决策 ID</b><span>{{ detail.decisionId }}</span></div>
				<div class="detail-row"><b>影子标记</b><el-tag size="mini" type="warning">SHADOW</el-tag></div>
				<div class="detail-row"><b>优先级</b><span>{{ detail.priority }} · {{ detail.priorityReason }}</span></div>
				<div class="detail-row"><b>状态</b><span>{{ stateLabel(detail.decisionState) }}</span></div>
				<div class="detail-row"><b>广告策略草稿</b><span>{{ detail.adGoal || '--' }}</span></div>
				<div class="detail-row"><b>补货策略草稿</b><span>{{ detail.replenishGoal || '--' }}</span></div>
				<div class="detail-row" v-if="detail.conflicts"><b>冲突提示</b><span>{{ parseConflicts(detail.conflicts) }}</span></div>
				<div class="detail-row" v-if="detail.blockedReason"><b>阻断原因</b><span class="danger">{{ detail.blockedReason }}</span></div>
				<div class="detail-row"><b>分析报告</b><span>{{ detail.analysisNote || '--' }}</span></div>
				<div class="detail-row"><b>规则版本</b><span>{{ detail.ruleVersion }}</span></div>
				<div class="detail-row" v-if="detail.reviewStatus !== 'REJECTED'">
					<b>人工否决</b>
					<el-select v-model="rejectReason" placeholder="选择否决原因" size="small" style="width:220px">
						<el-option v-for="r in rejectReasons" :key="r" :label="r" :value="r" />
					</el-select>
					<el-button size="small" type="danger" @click="doReject(detail)">否决</el-button>
				</div>
				<div class="detail-note">人工否决只改状态留痕，反馈用于优化但不改经营规则；确认执行须走既有批量中心人工闭环。</div>
			</div>
		</el-drawer>
	</div>
</template>

<script>
import agentApi from '@/api/amazon/strategy/agentApi';

export default {
	name: 'P4Dashboard',
	data() {
		return {
			loading: false,
			form: { state: '', priority: '', limit: 50, page: 1 },
			rows: [], total: 0,
			byState: [], byPriority: [], alerts: [],
			learningData: null,
			detailVisible: false, detail: null,
			rejectReason: '',
			rejectReasons: ['库存不准', '预测不准', '广告不合理', '即将下架', '供应商无法供货', '特殊安排']
		};
	},
	computed: {
		mapeText() {
			const b = this.learningData && this.learningData.forecastBias;
			return b && b.mape != null ? (b.mape * 100).toFixed(1) + '%' : '--';
		},
		learningNote() {
			const c = this.learningData && this.learningData.weightCalibration;
			return c ? c.reason : '';
		}
	},
	mounted() {
		this.loadKpi();
		this.loadRecords();
		this.loadLearning();
	},
	methods: {
		loadKpi() {
			agentApi.kpi({}).then(r => {
				const d = r.data || r;
				this.byState = d.byState || [];
				this.byPriority = d.byPriority || [];
				this.alerts = d.alerts || [];
			}).catch(() => {});
		},
		loadRecords() {
			this.loading = true;
			agentApi.records({
				state: this.form.state, priority: this.form.priority,
				limit: this.form.limit
			}).then(r => {
				const d = r.data || r;
				this.rows = Array.isArray(d) ? d : [];
				this.total = this.rows.length;
				// 全站默认规则：SKU 左侧图片（缺失只留占位，不补造）
				if (this.rows.length) this.enrichRowsWithImages(this.rows);
			}).catch(() => { this.rows = []; }).finally(() => { this.loading = false; });
		},
		loadLearning() {
			agentApi.learning({ limit: 500 }).then(r => {
				this.learningData = r.data || r;
			}).catch(() => {});
		},
		runDry() {
			this.$confirm('影子预演只计算不写库，确认执行？', '提示', { type: 'warning' }).then(() => {
				agentApi.daily({ dryRun: true, limit: 200 }).then(r => {
					const d = r.data || r;
					this.$message.success('预演完成：扫描 ' + d.scanned + '，可执行 ' + d.executableDraft +
						'，需审核 ' + d.needsReview + '，阻断 ' + d.blocked + '（' + d.costMs + 'ms）');
				});
			}).catch(() => {});
		},
		runWrite() {
			this.$confirm('生成影子决策并写留痕（不写亚马逊、不下单、不改规则），确认执行？', '提示', { type: 'warning' }).then(() => {
				agentApi.daily({ dryRun: false, limit: 200 }).then(r => {
					const d = r.data || r;
					this.$message.success('影子决策已生成：写入 ' + d.written + ' 条留痕');
					this.loadKpi(); this.loadRecords();
				});
			}).catch(() => {});
		},
		openDetail(row) {
			this.detail = row; this.rejectReason = ''; this.detailVisible = true;
		},
		doReject(row) {
			if (!this.rejectReason) { this.$message.warning('请选择否决原因'); return; }
			agentApi.reject({ decisionId: row.decisionId, reason: this.rejectReason }).then(() => {
				this.$message.success('已记录人工否决（不改规则）');
				this.detailVisible = false; this.loadRecords();
			});
		},
		parseConflicts(json) {
			try { return (JSON.parse(json) || []).join('；'); } catch (e) { return json; }
		},
		stateLabel(s) {
			return ({ EXECUTABLE_DRAFT: '可执行草稿', NEEDS_REVIEW: '需人工审核', BLOCKED: '已阻断' })[s] || s;
		},
		stateTag(s) {
			return ({ EXECUTABLE_DRAFT: 'success', NEEDS_REVIEW: 'warning', BLOCKED: 'danger' })[s] || 'info';
		},
		priorityTag(p) {
			return ({ P0: 'danger', P1: 'danger', P2: 'warning', P3: 'warning', P4: 'success' })[p] || 'info';
		},
		alertTag(t) {
			return t && t.indexOf('断货') >= 0 ? 'danger' : (t && t.indexOf('旺季') >= 0 ? 'warning' : 'success');
		},
		reviewLabel(r) {
			return ({ PENDING: '待审核', APPROVED: '已通过', REJECTED: '已否决' })[r] || r;
		}
	}
};
</script>

<style scoped>
.main-sty { padding: 16px; }
.stat-bar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin-bottom: 12px; }
.title { font-size: 16px; font-weight: 600; }
.tip { color: #909399; font-size: 12px; flex: 1; min-width: 320px; }
.alert-bar { display: flex; align-items: center; gap: 10px; padding: 10px 12px; background: #fdf6ec; border-radius: 4px; margin-bottom: 12px; }
.alert-title { font-weight: 600; }
.kpi-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; margin-bottom: 16px; }
.kpi-card { border: 1px solid #ebeef5; border-radius: 4px; padding: 12px; }
.kpi-head { font-weight: 600; margin-bottom: 8px; }
.kpi-body { font-size: 13px; line-height: 1.8; }
.kpi-body.small { font-size: 12px; color: #606266; }
.muted { color: #c0c4cc; }
.section-title { font-size: 14px; font-weight: 600; margin: 8px 0 12px; }
.filter-bar { margin-bottom: 12px; }
.pager { margin-top: 12px; text-align: right; }
.detail-row { display: flex; flex-direction: column; gap: 4px; padding: 8px 0; border-bottom: 1px solid #f0f2f5; }
.detail-row b { color: #909399; font-size: 12px; }
.detail-row span { font-size: 13px; }
.detail-note { margin-top: 12px; padding: 10px; background: #f4f4f5; color: #909399; font-size: 12px; border-radius: 4px; }
.danger { color: #f56c6c; }
</style>
