<template>
<div class="main-sty dq-center">
  <div class="dq-header">
    <div>
      <div class="dq-title">AEC 全站数据质量与状态监测中心</div>
      <div class="dq-sub">Data Health Center · 第一阶段只读扫描 · 数据可信后再让 AI 做经营决策</div>
    </div>
    <el-space>
      <el-button size="small" @click="runScan('INCREMENTAL')" :loading="scanning">增量检测</el-button>
      <el-button size="small" type="primary" @click="runScan('ALL')" :loading="scanning">全量检测</el-button>
    </el-space>
  </div>

  <!-- 公共筛选条件 -->
  <el-card shadow="never" class="dq-filter">
    <el-form :inline="true" size="small">
      <el-form-item label="店铺"><el-input v-model="q.sellerAccountId" placeholder="卖家账号ID" clearable style="width:150px"/></el-form-item>
      <el-form-item label="Marketplace"><el-input v-model="q.marketplace" placeholder="站点ID" clearable style="width:140px"/></el-form-item>
      <el-form-item label="业务模块">
        <el-select v-model="q.domainCode" clearable placeholder="全部" style="width:130px">
          <el-option v-for="d in domains" :key="d.v" :label="d.l" :value="d.v"/>
        </el-select>
      </el-form-item>
      <el-form-item label="问题类型">
        <el-select v-model="q.issueType" clearable placeholder="全部" style="width:140px">
          <el-option v-for="t in issueTypes" :key="t" :label="t" :value="t"/>
        </el-select>
      </el-form-item>
      <el-form-item label="严重程度">
        <el-select v-model="q.severity" clearable placeholder="全部" style="width:100px">
          <el-option v-for="s in ['P0','P1','P2','P3']" :key="s" :label="s" :value="s"/>
        </el-select>
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="q.issueStatus" clearable placeholder="全部" style="width:110px">
          <el-option v-for="s in ['OPEN','IN_PROGRESS','RESOLVED','IGNORED']" :key="s" :label="s" :value="s"/>
        </el-select>
      </el-form-item>
      <el-form-item label="责任人"><el-input v-model="q.assignedUserId" clearable style="width:120px"/></el-form-item>
      <el-form-item label="时间范围">
        <el-date-picker v-model="timeRange" type="daterange" value-format="yyyy-MM-dd" start-placeholder="起" end-placeholder="止" style="width:220px"/>
      </el-form-item>
      <el-form-item><el-button type="primary" @click="loadAll">查询</el-button></el-form-item>
    </el-form>
  </el-card>

  <el-tabs v-model="activeTab" @tab-click="onTab" class="dq-tabs">
    <!-- 1. 全站健康总览 -->
    <el-tab-pane label="健康总览" name="overview">
      <el-row :gutter="12">
        <el-col :span="6" v-for="c in statCards" :key="c.label">
          <el-card shadow="never" class="dq-card">
            <div class="dq-card-label">{{c.label}}</div>
            <div class="dq-card-num" :class="c.cls">{{c.value}}</div>
            <div class="dq-card-sub">{{c.sub}}</div>
          </el-card>
        </el-col>
      </el-row>
      <el-row :gutter="12" style="margin-top:12px">
        <el-col :span="12">
          <el-card shadow="never" header="按严重程度分布">
            <el-table :data="overview.bySeverity||[]" size="small">
              <el-table-column prop="severity" label="严重程度" width="110"/>
              <el-table-column prop="cnt" label="问题数" sortable/>
              <el-table-column prop="open_cnt" label="未闭环" sortable/>
            </el-table>
          </el-card>
        </el-col>
        <el-col :span="12">
          <el-card shadow="never" header="按业务域分布（点击下钻到问题工作台）">
            <el-table :data="overview.byDomain||[]" size="small" @row-click="drillDomain" style="cursor:pointer">
              <el-table-column prop="domain_code" label="业务域"/>
              <el-table-column prop="cnt" label="问题数" sortable/>
              <el-table-column prop="p0_cnt" label="P0" sortable/>
              <el-table-column prop="open_cnt" label="未闭环" sortable/>
            </el-table>
          </el-card>
        </el-col>
      </el-row>
    </el-tab-pane>

    <!-- 2. 全站问题工作台 -->
    <el-tab-pane label="问题工作台" name="issues">
      <el-alert type="info" show-icon :closable="false" style="margin-bottom:10px"
        title="相同根因按 issue_key 聚合；每条问题保留具体受影响记录。所有检测为只读，不修改业务数据。"/>
      <el-table :data="issues" size="small" border v-loading="loading" max-height="560">
        <el-table-column prop="severity" label="级别" width="70" sortable :formatter="sevFmt"/>
        <el-table-column prop="issueStatus" label="状态" width="100"/>
        <el-table-column prop="issueTitle" label="问题" min-width="220" show-overflow-tooltip/>
        <el-table-column prop="domainCode" label="模块" width="100"/>
        <el-table-column prop="issueType" label="类型" width="140"/>
        <el-table-column label="对象" width="150" show-overflow-tooltip>
          <template #default="{row}">{{ formatSiteLabel(row) }} · {{row.objectId||'-'}}</template>
        </el-table-column>
        <el-table-column prop="currentValue" label="当前值" width="120" show-overflow-tooltip/>
        <el-table-column prop="affectedCount" label="影响数" width="90" sortable/>
        <el-table-column prop="lastDetectedAt" label="最近检测" width="150" sortable/>
        <el-table-column fixed="right" label="操作" width="150">
          <template #default="{row}">
            <el-button link type="primary" @click="openEvidence(row)">依据</el-button>
            <el-button link type="primary" @click="openRepair(row)">修复</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination style="margin-top:8px" layout="total, sizes, prev, pager, next"
        :total="issues.length" :page-sizes="[100,200,500]" v-model:page-size="q.limit" v-model:current-page="page"/>
    </el-tab-pane>

    <!-- 3. 字段级诊断 -->
    <el-tab-pane label="字段级诊断" name="diagnose">
      <el-alert type="info" show-icon :closable="false" style="margin-bottom:10px"
        title="展示每条问题的 current/expected/来源/是否落库；依据来自证据明细，可追溯到原始业务记录。"/>
      <el-table :data="issues.slice(0,100)" size="small" border max-height="560">
        <el-table-column prop="issueTitle" label="问题" min-width="200" show-overflow-tooltip/>
        <el-table-column prop="fieldCode" label="字段" width="140"/>
        <el-table-column prop="currentValue" label="当前值" width="140" show-overflow-tooltip/>
        <el-table-column prop="expectedValue" label="期望值" width="140" show-overflow-tooltip/>
        <el-table-column prop="repairRoute" label="修复入口" width="180" show-overflow-tooltip/>
        <el-table-column fixed="right" label="原始数据" width="90">
          <template #default="{row}"><el-button link type="primary" @click="openEvidence(row)">查看</el-button></template>
        </el-table-column>
      </el-table>
    </el-tab-pane>

    <!-- 4. 公式与指标审计 -->
    <el-tab-pane label="公式与指标审计" name="formulas">
      <el-alert type="warning" show-icon :closable="false" style="margin-bottom:10px"
        title="actual_formula 逐字来自代码并标注 verified；UNVERIFIED 表示尚未核实，禁止视为系统当前生效公式。"/>
      <el-table :data="formulas" size="small" border max-height="560">
        <el-table-column prop="metricCode" label="指标编码" width="180"/>
        <el-table-column prop="metricName" label="指标名称" width="120"/>
        <el-table-column prop="domainCode" label="模块" width="100"/>
        <el-table-column prop="actualFormula" label="代码实际公式" min-width="300" show-overflow-tooltip/>
        <el-table-column prop="expectedFormula" label="业务期望公式" min-width="260" show-overflow-tooltip/>
        <el-table-column prop="verifyStatus" label="核实状态" width="110">
          <template #default="{row}"><el-tag :type="row.verifyStatus==='VERIFIED'?'success':'warning'" size="small">{{row.verifyStatus}}</el-tag></template>
        </el-table-column>
        <el-table-column prop="calcVersion" label="版本" width="180"/>
      </el-table>
    </el-tab-pane>

    <!-- 5. API到数据库链路监测 -->
    <el-tab-pane label="数据链路监测" name="sync">
      <el-alert type="info" show-icon :closable="false" style="margin-bottom:10px"
        title="四段区分：API未返回 / 映射失败 / 落库失败 / 计算未使用。NULL 表示未知，不以数据库条数反推 API 完整性。"/>
      <div style="margin-bottom:10px;text-align:right">
        <el-button size="small" type="primary" :loading="syncRefreshing" @click="doRefreshSyncChain">刷新链路快照</el-button>
        <span style="margin-left:8px;color:#909399;font-size:12px">从真实报表请求记录派生；每日 04:35 自动刷新</span>
      </div>
      <el-table :data="syncChain" size="small" border max-height="560">
        <el-table-column prop="taskName" label="任务" width="200"/>
        <el-table-column prop="apiName" label="API" width="160"/>
        <el-table-column prop="marketplace" label="站点" width="120"/>
        <el-table-column prop="requestTime" label="请求时间" width="150" sortable/>
        <el-table-column prop="apiReturnCount" label="返回数"/>
        <el-table-column prop="parsedCount" label="解析成功"/>
        <el-table-column prop="mapFailedCount" label="映射失败"/>
        <el-table-column prop="persistedCount" label="落库成功"/>
        <el-table-column prop="persistFailedCount" label="落库失败"/>
        <el-table-column prop="calcUsed" label="计算使用" width="100"/>
        <el-table-column prop="lastSuccessAt" label="最近成功" width="150"/>
      </el-table>
      <div v-if="!syncChain.length" class="dq-empty">链路快照为空；点击右上「刷新链路快照」从真实报表请求记录派生，或等待每日 04:35 自动任务。</div>
    </el-tab-pane>

    <!-- 6. 模块体检 -->
    <el-tab-pane label="模块体检" name="modules">
      <el-row :gutter="12">
        <el-col :span="6" v-for="d in domains" :key="d.v" style="margin-bottom:12px">
          <el-card shadow="never" class="dq-card" @click="drillDomain({domain_code:d.v})" style="cursor:pointer">
            <div class="dq-card-label">{{d.l}}</div>
            <div class="dq-card-num">{{ domainIssueCount(d.v) }}</div>
            <div class="dq-card-sub">条未闭环问题</div>
          </el-card>
        </el-col>
      </el-row>
    </el-tab-pane>

    <!-- 7. 问题修复任务 -->
    <el-tab-pane label="修复任务" name="repair">
      <el-alert type="warning" show-icon :closable="false" style="margin-bottom:10px"
        title="第一阶段仅做问题状态流转与跳转既有修复入口，不在本中心直接修改财务/库存/交易数据；高风险修复须人工确认。"/>
      <el-table :data="issues.filter(r=>r.issueStatus!=='RESOLVED')" size="small" border max-height="560">
        <el-table-column prop="severity" label="级别" width="70" :formatter="sevFmt"/>
        <el-table-column prop="issueTitle" label="问题" min-width="240" show-overflow-tooltip/>
        <el-table-column prop="assignedUserId" label="责任人" width="120"/>
        <el-table-column prop="issueStatus" label="状态" width="110"/>
        <el-table-column fixed="right" label="流转" width="220">
          <template #default="{row}">
            <el-button link type="primary" @click="changeStatus(row,'IN_PROGRESS')">处理中</el-button>
            <el-button link type="success" @click="changeStatus(row,'RESOLVED')">已解决</el-button>
            <el-button link @click="openRepair(row)">去修复</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-tab-pane>

    <!-- 8. 检测规则管理 -->
    <el-tab-pane label="检测规则" name="rules">
      <el-alert type="info" show-icon :closable="false" style="margin-bottom:10px"
        title="规则版本化；默认停用，人工确认后启用。扫描只读，check_sql 强制 SELECT 校验，禁止任何写操作。"/>
      <el-table :data="rules" size="small" border max-height="560">
        <el-table-column prop="ruleCode" label="规则编码" width="200"/>
        <el-table-column prop="ruleVersion" label="版本" width="90"/>
        <el-table-column prop="ruleName" label="规则名称" min-width="200"/>
        <el-table-column prop="domainCode" label="模块" width="100"/>
        <el-table-column prop="issueType" label="类型" width="140"/>
        <el-table-column prop="severity" label="级别" width="70"/>
        <el-table-column prop="enabled" label="启用" width="80">
          <template #default="{row}"><el-tag :type="row.enabled===1?'success':'info'" size="small">{{row.enabled===1?'启用':'停用'}}</el-tag></template>
        </el-table-column>
        <el-table-column prop="checkSql" label="检测SQL" min-width="300" show-overflow-tooltip/>
      </el-table>
    </el-tab-pane>
  </el-tabs>

  <!-- 证据抽屉 -->
  <el-drawer v-model="evidenceVisible" :title="'检测依据 · '+(current&&current.issueTitle||'')" size="46%">
    <div v-if="current" class="ev-meta">
      <p><b>问题：</b>{{current.issueTitle}}</p>
      <p><b>描述：</b>{{current.issueDescription||'-'}}</p>
      <p><b>当前值：</b>{{current.currentValue||'-'}}　<b>期望值：</b>{{current.expectedValue||'-'}}</p>
      <p><b>来源规则：</b>{{current.ruleCode}} @ {{current.ruleVersion}}</p>
    </div>
    <el-divider content-position="left">原始受影响记录</el-divider>
    <el-table :data="evRows" size="small" border>
      <el-table-column prop="ref_object_id" label="对象" width="150"/>
      <el-table-column prop="raw_source" label="来源" width="180" show-overflow-tooltip/>
      <el-table-column prop="raw_value" label="原始数据" min-width="300" show-overflow-tooltip/>
    </el-table>
    <div v-if="!evRows.length" class="dq-empty">暂无证据明细</div>
  </el-drawer>
</div>
</template>

<script>
import dqApi from '@/api/amazon/dq/dqApi';

export default {
  name: 'DataHealthCenter',
  data() {
    return {
      activeTab: 'overview',
      scanning: false,
      loading: false,
      page: 1,
      q: { sellerAccountId:'', marketplace:'', domainCode:'', issueType:'', severity:'', issueStatus:'', assignedUserId:'', limit:500 },
      timeRange: [],
      domains: [
        {v:'PRODUCT',l:'商品'},{v:'ORDER',l:'订单'},{v:'FINANCE',l:'财务'},{v:'PROFIT',l:'利润'},
        {v:'ADV',l:'广告'},{v:'INVENTORY',l:'库存'},{v:'LOGISTICS',l:'物流'},{v:'PURCHASE',l:'采购'},{v:'FORECAST',l:'预测'}
      ],
      issueTypes: ['MISSING','INVALID','OUT_OF_RANGE','DUPLICATE','RELATION_ERROR','STALE','RECONCILIATION','FORMULA_ERROR','SYNC_ERROR','SEMANTIC_ERROR'],
      overview: {},
      issues: [],
      rules: [],
      formulas: [],
      syncChain: [],
      syncRefreshing: false,
      evidenceVisible: false,
      current: null,
      evRows: []
    };
  },
  computed: {
    statCards() {
      const o = this.overview || {};
      return [
        {label:'健康评分', value: (o.healthScore!=null?o.healthScore:'--'), cls:'', sub:'参考值，非门禁依据'},
        {label:'问题总数', value: o.totalIssues||0, cls:'', sub:'跨全站业务域'},
        {label:'未闭环', value: o.openIssues||0, cls:'dq-warn', sub:'OPEN 状态'},
        {label:'P0 严重', value: o.p0Issues||0, cls:'dq-danger', sub:'影响财务/利润/链路'}
      ];
    }
  },
  created() { this.loadAll(); },
  methods: {
    buildQuery() {
      const q = Object.assign({}, this.q);
      if (this.timeRange && this.timeRange.length === 2) {
        q.timeFrom = this.timeRange[0] + ' 00:00:00';
        q.timeTo = this.timeRange[1] + ' 23:59:59';
      }
      return q;
    },
    loadAll() {
      this.loading = true;
      dqApi.overview().then(r => { this.overview = r.data || r || {}; }).catch(()=>{});
      dqApi.issues(this.buildQuery()).then(r => { this.issues = r.data || []; }).catch(()=>{ this.issues=[]; }).finally(()=>{ this.loading=false; });
      dqApi.rules({}).then(r => { this.rules = r.data || []; }).catch(()=>{});
      dqApi.formulas({}).then(r => { this.formulas = r.data || []; }).catch(()=>{});
      dqApi.syncChain({}).then(r => { this.syncChain = r.data || []; }).catch(()=>{});
    },
    doRefreshSyncChain() {
      this.syncRefreshing = true;
      dqApi.refreshSyncChain(500).then(r => {
        this.$message.success('已派生 ' + ((r.data && r.data.refreshed) || 0) + ' 条链路快照');
        return dqApi.syncChain({});
      }).then(r => { this.syncChain = r.data || []; }).catch(()=>{})
        .finally(()=>{ this.syncRefreshing = false; });
    },
    onTab(tab) {
      const n = tab.name;
      if (n === 'issues' || n === 'diagnose' || n === 'repair') {
        dqApi.issues(this.buildQuery()).then(r => { this.issues = r.data || []; });
      }
    },
    runScan(type) {
      this.scanning = true;
      dqApi.scan({ scanType: type }).then(r => {
        const s = r.data || {};
        this.$message.success('扫描完成：命中 '+(s.issuesFound||0)+' 条，执行规则 '+(s.rulesRan||0)+' 条，失败 '+(s.rulesFailed||0)+' 条');
        this.loadAll();
      }).catch(e => { this.$message.error('扫描失败：'+(e.message||'未知错误')); }).finally(()=>{ this.scanning=false; });
    },
    drillDomain(row) {
      this.q.domainCode = row.domain_code;
      this.activeTab = 'issues';
      dqApi.issues(this.buildQuery()).then(r => { this.issues = r.data || []; });
    },
    domainIssueCount(domain) {
      const d = (this.overview.byDomain||[]).find(x => x.domain_code===domain);
      return d ? (d.open_cnt||0) : 0;
    },
    openEvidence(row) {
      this.current = row;
      this.evRows = [];
      this.evidenceVisible = true;
      dqApi.evidence(row.issueKey || row.issue_key).then(r => { this.evRows = r.data || []; }).catch(()=>{});
    },
    openRepair(row) {
      const route = row.repairRoute;
      if (route) this.$router.push({ path: route });
      else this.$message.info('该问题暂未配置修复入口（第一阶段仅记录与跳转，不自动修复）');
    },
    changeStatus(row, status) {
      dqApi.updateStatus(row.issueKey || row.issue_key, status, row.assignedUserId).then(()=>{
        this.$message.success('状态已更新为 '+status);
        this.loadAll();
      }).catch(e => this.$message.error(e.message||'更新失败'));
    },
    sevFmt(row) { return row.severity; }
  }
};
</script>

<style scoped>
.dq-center { padding: 16px; }
.dq-header { display:flex; justify-content:space-between; align-items:flex-start; margin-bottom:12px; }
.dq-title { font-size:18px; font-weight:600; }
.dq-sub { font-size:12px; color:#888; margin-top:4px; }
.dq-filter { margin-bottom:12px; }
.dq-tabs :deep(.el-tabs__content) { overflow: visible; }
.dq-card { text-align:center; }
.dq-card-label { font-size:12px; color:#666; }
.dq-card-num { font-size:28px; font-weight:600; margin:8px 0; }
.dq-card-sub { font-size:11px; color:#999; }
.dq-warn { color:#e6a23c; }
.dq-danger { color:#f56c6c; }
.dq-empty { color:#999; font-size:12px; padding:12px 0; }
.ev-meta p { margin:6px 0; font-size:13px; }
</style>
