<template>
  <div class="main-sty">
    <div class="con-header">
      <el-row>
        <el-space>
          <AdGroup :border="true" @change="changeGroup" />
          <el-select v-model="state.ruleStateFilter" placeholder="状态" clearable style="width:120px">
            <el-option label="已启用" value="ENABLED" />
            <el-option label="已停用" value="DISABLED" />
          </el-select>
          <el-button @click="handleQuery">查询</el-button>
        </el-space>
      </el-row>
      <el-row>
        <el-button type="primary" @click="openAdd">新建自动加词规则</el-button>
        <el-button @click="openLogs()">执行日志</el-button>
        <el-button type="danger" plain @click="openFailures()">
          失败告警
          <el-badge v-if="state.failureCount > 0" :value="state.failureCount" type="danger" style="margin-left:6px" />
        </el-button>
      </el-row>
      <el-alert type="warning" :closable="false" show-icon style="margin-top:8px"
        title="「立即扫描」只生成候选清单；勾选候选后点「手动执行选中（写入亚马逊）」会按规则设置的匹配方式（精准/词组/广泛）真实新增关键词。系统每 5 分钟检查一次，规则到设定时间会自动真实写入；广告组已满等失败会记入右上角「失败告警」，点击可查看原因。" />
    </div>

    <el-row>
      <GlobalTable ref="globalTable" :tableData="state.tableData" height="calc(100vh - 300px)"
        @loadTable="loadTableData" :stripe="true" style="width:100%;margin-bottom:16px;">
        <template #field>
          <el-table-column prop="id" label="ID" width="80" />
          <el-table-column prop="ruleName" label="规则名称" min-width="160" show-overflow-tooltip />
          <el-table-column label="站点-店铺" min-width="180" show-overflow-tooltip>
            <template #default="s"><span>{{ profileLabel(s.row.profileid) }}</span></template>
          </el-table-column>
          <el-table-column label="目标" min-width="260" show-overflow-tooltip>
            <template #default="s">
              <span v-if="s.row.campaignid">{{ campaignLabel(s.row.campaignid) }}</span>
              <span v-else>全部活动</span>
              <span v-if="s.row.adgroupid"> / {{ adgroupLabel(s.row.adgroupid) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="匹配方式" width="100">
            <template #default="s">{{ matchTypeLabel(s.row.matchType) }}</template>
          </el-table-column>
          <el-table-column prop="maxAddPerRun" label="单次上限" width="100" />
          <el-table-column label="定时" min-width="210" show-overflow-tooltip>
            <template #default="s">{{ scheduleText(s.row) }}</template>
          </el-table-column>
          <el-table-column prop="ruleState" label="状态" width="100">
            <template #default="s">
              <el-tag :type="s.row.ruleState==='ENABLED'?'success':'info'">{{ s.row.ruleState==='ENABLED'?'已启用':'已停用' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="上次执行" width="160">
            <template #default="s">{{ s.row.lastRunTime || '从未' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="220" fixed="right">
            <template #default="s">
              <el-button link type="primary" @click="openEdit(s.row)">编辑</el-button>
              <el-button link type="success" :loading="state.candidateLoading" @click="runRule(s.row)">立即扫描</el-button>
              <el-button link type="warning" @click="toggle(s.row)">{{ s.row.ruleState==='ENABLED'?'停用':'启用' }}</el-button>
              <el-button link type="danger" @click="delRule(s.row)">删除</el-button>
            </template>
          </el-table-column>
        </template>
      </GlobalTable>
    </el-row>

    <!-- 新建/编辑规则 -->
    <el-dialog v-model="state.dialogVisible" :title="state.editId ? '编辑自动加词规则' : '新建自动加词规则'" width="1000px" top="5vh">
      <el-form :model="state.form" label-width="120px" size="default">
        <el-form-item label="规则名称" required>
          <el-input v-model="state.form.ruleName" placeholder="例如：高转化搜索词转精准" />
        </el-form-item>
        <el-form-item label="广告档案" required>
          <el-select v-model="state.form.profileid" filterable allow-create default-first-option clearable
            placeholder="选择真实档案名称，或手动输入ID" style="width:100%" @change="onFormProfileChange">
            <el-option v-for="item in state.profileOptions" :key="item.id" :label="item.label" :value="String(item.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标活动">
          <el-select v-model="state.form.campaignid" filterable allow-create default-first-option clearable
            placeholder="留空=该档案全部活动" style="width:100%" @change="onFormCampaignChange">
            <el-option v-for="item in state.campaignOptions" :key="item.id" :label="item.label" :value="String(item.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标广告组">
          <el-select v-model="state.form.adgroupid" filterable allow-create default-first-option clearable
            placeholder="留空=活动下全部广告组" style="width:100%">
            <el-option v-for="item in state.adgroupOptions" :key="item.id" :label="item.label" :value="String(item.id)" />
          </el-select>
        </el-form-item>
        <el-form-item label="匹配方式">
          <div style="width:100%">
            <el-radio-group v-model="state.form.matchType">
              <el-radio v-for="m in MATCH_TYPES" :key="m.value" :value="m.value" :title="m.desc">{{ m.label }}</el-radio>
            </el-radio-group>
            <div style="font-size:12px;color:#909399;margin-top:4px">
              {{ (MATCH_TYPES.find(m => m.value === state.form.matchType) || {}).desc || '' }}
            </div>
          </div>
        </el-form-item>
        <el-form-item label="快速模板">
          <div style="width:100%">
            <el-button v-for="t in RULE_TEMPLATES" :key="t.key" size="small" :title="t.desc" @click="applyTemplate(t)">{{ t.name }}</el-button>
          </div>
        </el-form-item>
        <el-form-item label="触发条件组">
          <div style="width:100%">
            <ConditionGroupEditor v-model="state.form.conditionGroups" />
            <div style="font-size:12px;color:#909399;margin-top:6px">
              条件组之间「任一命中即执行」，组内可切换「且/或」。仅命中条件组的候选词才会进入加词清单。
            </div>
          </div>
        </el-form-item>
        <el-form-item label="竞价">
          <div style="width:100%">
            <el-radio-group v-model="state.form.bidMode">
              <el-radio value="FIXED">页面固定竞价</el-radio>
              <el-radio value="ADGROUP_DEFAULT">用广告组的默认竞价</el-radio>
            </el-radio-group>
            <div v-if="state.form.bidMode === 'FIXED'" style="margin-top:8px">
              <el-input-number v-model="state.form.defaultBid" :min="0.01" :max="100" :precision="2" :step="0.05" />
              <span style="font-size:12px;color:#909399;margin-left:8px">所有新增关键词统一用这个竞价</span>
            </div>
            <div v-else style="font-size:12px;color:#909399;margin-top:6px">
              自动读取每个广告组当前的默认竞价作为新增关键词竞价；候选清单会显示实际使用的竞价，广告组没有默认竞价时不会写入
            </div>
          </div>
        </el-form-item>
        <el-form-item label="单次最多加词">
          <el-input-number v-model="state.form.maxAddPerRun" :min="1" :max="200" />
        </el-form-item>
        <el-form-item label="执行时间">
          <div style="width:100%">
            <el-radio-group v-model="state.form.scheduleType">
              <el-radio v-for="t in SCHEDULE_TYPES" :key="t.value" :value="t.value">{{ t.label }}</el-radio>
            </el-radio-group>
            <div v-if="state.form.scheduleType === 'INTERVAL_HOURS'" style="margin-top:8px">
              每隔
              <el-input-number v-model="state.form.intervalHours" :min="1" :max="23" :step="1" style="width:110px;margin:0 4px" />
              小时执行一次
            </div>
            <div v-else style="margin-top:8px">
              每隔
              <el-input-number v-model="state.form.everyDays" :min="1" :max="30" :step="1" style="width:110px;margin:0 4px" />
              天执行
              <el-input-number v-model="state.form.timesPerDay" :min="1" :max="4" :step="1" style="width:110px;margin:0 4px" />
              次，从
              <el-time-select v-model="state.form.startTime" start="00:00" step="00:30" end="23:30" style="width:120px;margin:0 4px" />
              开始
              <div style="font-size:12px;color:#909399;margin-top:4px">
                每天的执行时刻：{{ schedulePoints(state.form.startTime, state.form.timesPerDay).join('、') }}（按 24 小时平均分开）
              </div>
            </div>
            <div style="font-size:12px;color:#409eff;margin-top:6px">
              实际计划：{{ describeSchedule(state.form) }}
            </div>
          </div>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="state.form.enabled" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="state.dialogVisible=false">取消</el-button>
        <el-button type="primary" :loading="state.saving" @click="submitRule">保存</el-button>
      </template>
    </el-dialog>

    <!-- 候选词清单 -->
    <el-dialog v-model="state.candidateVisible" title="自动加词候选清单" width="1400px">
      <el-alert v-if="state.candidateSummary" type="warning" :closable="false" show-icon style="margin-bottom:10px"
        :title="'规则「'+(state.candidateSummary.ruleName||'')+'」扫描完成：窗口内共扫描 '+(state.candidateSummary.scanned == null ? state.candidateSummary.candidates : state.candidateSummary.scanned)
          +' 个搜索词，命中条件 '+state.candidateSummary.candidates
          +' 个，其中可加 '+state.candidateSummary.eligible+' 个，跳过 '+state.candidateSummary.skipped
          +' 个；勾选「可加」后手动执行会真实写入亚马逊对应广告组（'+((state.candidateSummary.rows && state.candidateSummary.rows[0] && state.candidateSummary.rows[0].matchTypeLabel) || '精准匹配')+'）'" />
      <el-table :data="state.candidates" size="small" border max-height="520"
        @selection-change="onCandidateSelectionChange">
        <el-table-column type="selection" width="50" :selectable="canSelectCandidate" />
        <el-table-column prop="queryText" label="候选词" min-width="180" show-overflow-tooltip />
        <el-table-column label="广告活动 / 广告组" min-width="280" show-overflow-tooltip>
          <template #default="s">
            <span>{{ s.row.campaignName || campaignLabel(s.row.campaignid) || ('活动 '+s.row.campaignid) }}</span>
            <span style="color:#909399"> / </span>
            <span>{{ s.row.adgroupName || adgroupLabel(s.row.adgroupid) || ('广告组 '+s.row.adgroupid) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="clicks" label="点击" width="80" />
        <el-table-column prop="conversions" label="转化" width="80" />
        <el-table-column label="花费" width="100">
          <template #default="s">{{ s.row.cost == null ? 'N/A' : s.row.cost }}</template>
        </el-table-column>
        <el-table-column label="销售额" width="110">
          <template #default="s">{{ s.row.sales == null ? 'N/A' : s.row.sales }}</template>
        </el-table-column>
        <el-table-column prop="acosText" label="ACOS" width="90" />
        <el-table-column prop="bid" label="竞价" width="80" />
        <el-table-column label="状态" width="110">
          <template #default="s">
            <el-tag :type="candidateStatusType(s.row.status)">{{ candidateStatusLabel(s.row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="reason" label="原因" min-width="220" show-overflow-tooltip />
      </el-table>
      <template #footer>
        <el-button @click="state.candidateVisible=false">关闭</el-button>
        <el-button type="danger" :loading="state.executingCandidates"
          :disabled="state.selectedCandidateKeys.length===0"
          @click="executeSelectedCandidates">
          手动执行选中（写入亚马逊）
        </el-button>
      </template>
    </el-dialog>

    <!-- 执行日志 -->
    <el-dialog v-model="state.logVisible" title="自动加词执行日志" width="1300px">
      <el-row style="margin-bottom:10px" justify="space-between" align="middle">
        <el-space>
          <el-select v-model="state.logAction" placeholder="动作" clearable style="width:180px">
            <el-option label="已添加（成功）" value="ADDED" />
            <el-option label="失败" value="FAILED" />
            <el-option label="重复跳过" value="SKIP_DUP" />
            <el-option label="无效跳过" value="SKIP_INVALID" />
            <el-option label="预演未写入" value="PREVIEW" />
          </el-select>
          <el-button @click="loadLogs">查询</el-button>
          <span style="font-size:12px;color:#909399">成功的搜索词可点击跳转到对应广告组；失败记录可勾选后再次执行</span>
        </el-space>
        <el-button type="warning" :loading="state.retrying"
          :disabled="state.selectedLogIds.length===0"
          @click="retryFailedLogs(state.selectedLogIds)">
          再次执行选中（{{ state.selectedLogIds.length }}）
        </el-button>
      </el-row>
      <el-table :data="state.logs" size="small" max-height="520" border
        @selection-change="onLogSelectionChange">
        <el-table-column type="selection" width="45" :selectable="logSelectable" />
        <el-table-column prop="execTime" label="执行时间" width="160" />
        <el-table-column prop="ruleId" label="规则" width="70" />
        <el-table-column label="搜索词" min-width="190" show-overflow-tooltip>
          <template #default="s">
            <el-link v-if="canJumpAdGroup(s.row)" type="primary" :underline="false"
              title="点击跳转到对应广告组" @click.stop="jumpToAdGroup(s.row)">{{ s.row.queryText }}</el-link>
            <span v-else>{{ s.row.queryText }}</span>
          </template>
        </el-table-column>
        <el-table-column label="广告组" min-width="180" show-overflow-tooltip>
          <template #default="s">{{ s.row.adgroupName || adgroupLabel(s.row.adgroupid) || s.row.adgroupid || '-' }}</template>
        </el-table-column>
        <el-table-column label="匹配" width="90">
          <template #default="s">{{ s.row.matchTypeLabel || matchTypeLabel(s.row.matchType) }}</template>
        </el-table-column>
        <el-table-column prop="bid" label="竞价" width="70" />
        <el-table-column prop="clicks" label="点击" width="60" />
        <el-table-column prop="conversions" label="转化" width="60" />
        <el-table-column label="ACOS" width="75">
          <template #default="s">{{ s.row.acos == null ? 'N/A' : (s.row.acos*100).toFixed(1)+'%' }}</template>
        </el-table-column>
        <el-table-column label="动作" width="120">
          <template #default="s">
            <el-tag size="small" :type="actionTagType(s.row.action)">{{ actionLabel(s.row.action) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="reason" label="原因" min-width="170" show-overflow-tooltip />
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="s">
            <el-button v-if="s.row.action==='FAILED'" link type="warning"
              :loading="state.retryingId===s.row.id"
              @click="retryFailedLogs([s.row.id])">再次执行</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 失败告警：右上角红色角标点击打开，集中展示亚马逊写入失败原因 -->
    <el-dialog v-model="state.failureVisible" title="自动加词失败告警" width="1300px">
      <el-row style="margin-bottom:10px" justify="space-between" align="middle">
        <el-alert type="error" :closable="false" show-icon style="flex:1;margin-right:12px"
          :title="'最近写入失败 ' + state.failureCount + ' 条（多为广告组已达亚马逊关键词上限 / Token 失效等）。修正后可勾选失败词再次执行。'" />
        <el-button type="warning" :loading="state.retrying"
          :disabled="state.selectedFailureIds.length===0"
          @click="retryFailedLogs(state.selectedFailureIds)">
          再次执行选中（{{ state.selectedFailureIds.length }}）
        </el-button>
      </el-row>
      <el-table :data="state.failureLogs" size="small" max-height="540" border v-loading="state.failureLoading"
        @selection-change="onFailureSelectionChange">
        <el-table-column type="selection" width="45" />
        <el-table-column prop="execTime" label="失败时间" width="160" />
        <el-table-column prop="ruleId" label="规则" width="70" />
        <el-table-column label="档案" width="150">
          <template #default="s">{{ profileLabel(s.row.profileid) }}</template>
        </el-table-column>
        <el-table-column prop="queryText" label="搜索词" min-width="160" show-overflow-tooltip />
        <el-table-column label="广告组" min-width="160" show-overflow-tooltip>
          <template #default="s">{{ s.row.adgroupName || adgroupLabel(s.row.adgroupid) }} <span style="color:#909399">#{{ s.row.adgroupid }}</span></template>
        </el-table-column>
        <el-table-column prop="reason" label="失败原因" min-width="280" show-overflow-tooltip />
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="s">
            <el-button link type="warning" :loading="state.retryingId===s.row.id"
              @click="retryFailedLogs([s.row.id])">再次执行</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, toRefs } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AdGroup from '@/components/header/ad_group.vue';
import GlobalTable from "@/components/Table/GlobalTable/index.vue";
import autoKeywordApi from '@/api/amazon/advertisement/autoKeywordApi.js';
import advertApi from '@/api/amazon/advertisement/report/advertApi.js';
import advAdgroupApi from '@/api/amazon/advertisement/report/advAdgroupApi.js';
import { formatSiteLabel } from '@/utils/index.js';
import ConditionGroupEditor from './ConditionGroupEditor.vue';
import { defaultDSL, isEmptyDSL, RULE_TEMPLATES, SCHEDULE_TYPES, MATCH_TYPES, matchTypeLabel, schedulePoints, buildScheduleCron, describeSchedule, describeCron, scheduleFromCron } from './conditionDict.js';

const globalTable = ref();
const router = useRouter();
const state = reactive({
  queryParams: { profileid: '', ruleState: '' },
  ruleStateFilter: '',
  groupId: '',
  profileLabel: '',
  profileRawMap: {},
  profileOptions: [],
  campaignOptions: [],
  adgroupOptions: [],
  tableData: { records: [], total: 0 },
  dialogVisible: false,
  editId: null,
  saving: false,
  logVisible: false,
  logAction: '',
  logs: [],
  selectedLogIds: [],
  failureVisible: false,
  failureLoading: false,
  failureCount: 0,
  failureLogs: [],
  selectedFailureIds: [],
  retrying: false,
  retryingId: null,
  candidateVisible: false,
  candidateLoading: false,
  executingCandidates: false,
  candidateSummary: null,
  candidateDryRun: true,
  candidateRule: null,
  candidates: [],
  selectedCandidateKeys: [],
  form: {
    ruleName: '', profileid: '', campaignid: '', adgroupid: '',
    matchType: 'EXACT',
    bidMode: 'FIXED', defaultBid: 0.30, maxAddPerRun: 20,
    scheduleType: 'DAYS_TIMES', intervalHours: 6, everyDays: 1, timesPerDay: 1, startTime: '06:00',
    cron: '0 0 6 * * ?', enabled: true,
    conditionGroups: defaultDSL()
  }
});

function changeGroup(data) {
  state.queryParams.profileid = data.profileid;
  state.groupId = data.groupid || sessionStorage.getItem('ad_group_com_groupid') || '';
  const p = data.profile || {};
  state.profileLabel = p.name || p.market || '';
  loadProfileOptions();
  loadCampaignOptions(state.queryParams.profileid, true);
  handleQuery();
}
function handleQuery() {
  state.queryParams.ruleState = state.ruleStateFilter || '';
  if (globalTable.value) globalTable.value.loadTable(state.queryParams);
}
function loadTableData(param) {
  autoKeywordApi.list(state.queryParams.profileid, state.queryParams.ruleState).then(res => {
    state.tableData.records = res.data || [];
    state.tableData.total = res.data ? res.data.length : 0;
    loadNamesForRules(state.tableData.records);
  }).catch(() => { state.tableData.records = []; state.tableData.total = 0; });
}

function currentGroupId() {
  return state.groupId || sessionStorage.getItem('ad_group_com_groupid') || '';
}
function mergeOptions(target, incoming) {
  const map = {};
  target.forEach(item => { map[String(item.id)] = item; });
  (incoming || []).forEach(item => { if (item && item.id != null) map[String(item.id)] = item; });
  target.splice(0, target.length);
  Object.keys(map).forEach(id => target.push(map[id]));
}
function loadProfileOptions() {
  const groupid = currentGroupId();
  if (!groupid) return;
  advertApi.loadProfile({ groupid }).then(res => {
    const options = (res.data || []).filter(p => p && p.id != null).map(p => {
      state.profileRawMap[String(p.id)] = p;
      return { id: String(p.id), label: siteShopLabel(p) };
    });
    mergeOptions(state.profileOptions, options);
  }).catch(() => {});
}
/** 站点-店铺名：把 profile 原始数据适配全站 formatSiteLabel（不展示 A15 sellerid 码） */
function siteShopLabel(p) {
  if (!p) return '';
  const row = {
    market: p.market || p.marketplace || p.marketname,
    marketplacename: p.marketplacename || p.market,
    marketplaceid: p.marketplaceid,
    groupname: p.name || p.groupname || p.shopName || p.gname
  };
  const label = formatSiteLabel(row);
  return label && label !== '--' ? label : (p.name || p.market || String(p.id || ''));
}
function loadCampaignOptions(profileid, merge) {
  if (!profileid) { if (!merge) state.campaignOptions = []; return; }
  advertApi.loadCampaignsNotArchived({
    groupid: currentGroupId(), profileid, campaignType: 'SP', campaignStatus: 'enabled', pagesize: 500
  }).then(res => {
    const data = res.data || {};
    const records = Array.isArray(data) ? data : (data.records || []);
    const options = records.filter(c => c && c.campaignid != null).map(c => ({
      id: String(c.campaignid), label: (c.name || ('活动 ' + c.campaignid)) + '（' + c.campaignid + '）'
    }));
    if (merge) mergeOptions(state.campaignOptions, options); else state.campaignOptions = options;
  }).catch(() => { if (!merge) state.campaignOptions = []; });
}
function loadAdgroupOptions(profileid, campaignid, merge) {
  if (!profileid || !campaignid) { if (!merge) state.adgroupOptions = []; return; }
  advAdgroupApi.loadAdGroup({ profileid, campaignsid: campaignid, campaignType: 'SP' }).then(res => {
    const options = (res.data || []).filter(g => g && g.adgroupid != null).map(g => ({
      id: String(g.adgroupid), label: (g.name || ('广告组 ' + g.adgroupid)) + '（' + g.adgroupid + '）'
    }));
    if (merge) mergeOptions(state.adgroupOptions, options); else state.adgroupOptions = options;
  }).catch(() => { if (!merge) state.adgroupOptions = []; });
}
function loadNamesForRules(records) {
  (records || []).forEach(r => {
    if (r.profileid && r.campaignid) loadCampaignOptions(String(r.profileid), true);
    if (r.profileid && r.campaignid && r.adgroupid) loadAdgroupOptions(String(r.profileid), String(r.campaignid), true);
  });
}
function optionLabel(options, id) {
  if (id == null || id === '') return '';
  const item = options.find(o => String(o.id) === String(id));
  return item ? item.label : '';
}
function profileLabel(id) {
  const raw = state.profileRawMap[String(id)];
  if (raw) return siteShopLabel(raw);
  const label = optionLabel(state.profileOptions, id);
  if (label) return label;
  if (String(id) === String(state.queryParams.profileid) && state.profileLabel) return state.profileLabel;
  return String(id || '');
}
function campaignLabel(id) { return optionLabel(state.campaignOptions, id) || String(id || ''); }
function adgroupLabel(id) { return optionLabel(state.adgroupOptions, id) || String(id || ''); }
function onFormProfileChange(val) {
  state.form.campaignid = '';
  state.form.adgroupid = '';
  loadCampaignOptions(val, false);
  state.adgroupOptions = [];
}
function onFormCampaignChange(val) { state.form.adgroupid = ''; loadAdgroupOptions(state.form.profileid, val, false); }

function resetForm() {
  state.editId = null;
  state.form = {
    ruleName: '', profileid: state.queryParams.profileid || '', campaignid: '', adgroupid: '',
    matchType: 'EXACT',
    bidMode: 'FIXED', defaultBid: 0.30, maxAddPerRun: 20,
    scheduleType: 'DAYS_TIMES', intervalHours: 6, everyDays: 1, timesPerDay: 1, startTime: '06:00',
    cron: '0 0 6 * * ?', enabled: true,
    conditionGroups: defaultDSL()
  };
}
function applyTemplate(t) {
  state.form.conditionGroups = t.build();
  ElMessage.success('已套用模板「' + t.name + '」，可继续调整条件');
}
function openAdd() {
  resetForm();
  loadProfileOptions();
  loadCampaignOptions(state.form.profileid, false);
  state.dialogVisible = true;
}
/** 后端 conditionGroups 是 JSON 字符串；解析成对象供编辑器使用，兼容历史对象值，非法值回退默认 DSL。 */
function parseConditionGroups(raw) {
  if (!raw) return defaultDSL();
  let obj = raw;
  if (typeof raw === 'string') {
    try { obj = JSON.parse(raw); } catch (e) { return defaultDSL(); }
  }
  return (obj && !isEmptyDSL(obj)) ? obj : defaultDSL();
}
function openEdit(row) {
  state.editId = row.id;
  // 旧规则只有 cron 字段时，反推出可编辑的大白话定时配置
  const sched = row.scheduleType ? {
    scheduleType: row.scheduleType,
    intervalHours: row.intervalHours || 6,
    everyDays: row.everyDays || 1,
    timesPerDay: row.timesPerDay || 1,
    startTime: row.startTime || '06:00'
  } : scheduleFromCron(row.cron);
  state.form = {
    ruleName: row.ruleName,
    profileid: String(row.profileid || ''),
    campaignid: row.campaignid ? String(row.campaignid) : '',
    adgroupid: row.adgroupid ? String(row.adgroupid) : '',
    matchType: row.matchType || 'EXACT',
    bidMode: row.bidMode || 'FIXED',
    defaultBid: row.defaultBid == null ? 0.30 : row.defaultBid,
    maxAddPerRun: row.maxAddPerRun || 20,
    ...sched,
    cron: row.cron || '0 0 6 * * ?',
    enabled: row.ruleState === 'ENABLED',
    // 后端返回的是 JSON 字符串，先 parse 成对象再交给组件；兼容历史可能的对象值。
    conditionGroups: parseConditionGroups(row.conditionGroups)
  };
  loadProfileOptions();
  loadCampaignOptions(state.form.profileid, false);
  loadAdgroupOptions(state.form.profileid, state.form.campaignid, false);
  state.dialogVisible = true;
}
function submitRule() {
  if (!state.form.ruleName || !state.form.profileid) {
    ElMessage.warning('请填写规则名称和广告档案ID'); return;
  }
  state.saving = true;
  const payload = {
    id: state.editId,
    ruleName: state.form.ruleName,
    profileid: state.form.profileid,
    campaignid: state.form.campaignid || null,
    adgroupid: state.form.adgroupid || null,
    matchType: state.form.matchType || 'EXACT',
    bidMode: state.form.bidMode || 'FIXED',
    defaultBid: state.form.defaultBid,
    maxAddPerRun: state.form.maxAddPerRun,
    scheduleType: state.form.scheduleType,
    intervalHours: state.form.intervalHours,
    everyDays: state.form.everyDays,
    timesPerDay: state.form.timesPerDay,
    startTime: state.form.startTime,
    cron: buildScheduleCron(state.form),
    ruleState: state.form.enabled ? 'ENABLED' : 'DISABLED',
    // 后端实体 conditionGroups 字段是 String(JSON 文本)，必须序列化成字符串再提交，
    // 直接传对象会触发 Jackson "Cannot deserialize value of type String from Object value"。
    conditionGroups: isEmptyDSL(state.form.conditionGroups) ? null : JSON.stringify(state.form.conditionGroups)
  };
  autoKeywordApi.save(payload).then(() => {
    ElMessage.success('保存成功'); state.dialogVisible = false; handleQuery();
  }).catch(e => ElMessage.error('保存失败：' + (e.msg || e.message || '')))
  .finally(() => { state.saving = false; });
}
function toggle(row) {
  const payload = { ...row, ruleState: row.ruleState === 'ENABLED' ? 'DISABLED' : 'ENABLED' };
  autoKeywordApi.save(payload).then(() => { ElMessage.success('已更新'); handleQuery(); })
    .catch(e => ElMessage.error('操作失败'));
}
function delRule(row) {
  ElMessageBox.confirm('确认删除规则「' + row.ruleName + '」？', '提示', { type: 'warning' }).then(() => {
    autoKeywordApi.remove(row.id).then(() => { ElMessage.success('已删除'); handleQuery(); });
  }).catch(() => {});
}
function runRule(row) {
  state.candidateLoading = true;
  autoKeywordApi.preview(row.id).then(res => {
    const d = res.data || {};
    state.candidateRule = row;
    state.candidateSummary = d;
    state.candidateDryRun = false;
    state.candidates = d.rows || [];
    state.selectedCandidateKeys = [];
    state.candidateVisible = true;
    handleQuery();
  }).catch(e => ElMessage.error('扫描失败：' + (e.msg || e.message || '')))
    .finally(() => { state.candidateLoading = false; });
}
function canSelectCandidate(row) { return row.status === 'ELIGIBLE'; }
function onCandidateSelectionChange(rows) {
  state.selectedCandidateKeys = (rows || []).map(r => r.candidateKey);
}
function candidateStatusLabel(status) {
  const map = {
    ELIGIBLE: '可加', SKIP_ADDED: '已加过',
    SKIP_DUP: '已存在', SKIP_BATCH: '重复', SKIP_INVALID: '无效'
  };
  return map[status] || status;
}
function candidateStatusType(status) {
  if (status === 'ELIGIBLE') return 'success';
  if (status === 'SKIP_INVALID') return 'danger';
  return 'info';
}
function executeSelectedCandidates() {
  if (!state.candidateRule || state.selectedCandidateKeys.length === 0) return;
  const mtLabel = (state.candidates.find(r => state.selectedCandidateKeys.indexOf(r.candidateKey) >= 0) || {}).matchTypeLabel || '精准匹配';
  const msg = '确认手动写入选中的 ' + state.selectedCandidateKeys.length + ' 个候选词？将向亚马逊对应广告组新增「' + mtLabel + '」关键词。';
  ElMessageBox.confirm(msg, '高危操作确认', { type: 'warning', confirmButtonText: '确认写入', cancelButtonText: '取消' }).then(() => {
    state.executingCandidates = true;
    autoKeywordApi.executeCandidates(state.candidateRule.id, state.selectedCandidateKeys).then(res => {
      const d = res.data || {};
      const added = Number(d.added || 0), failed = Number(d.failed || 0), skipped = Number(d.skipped || 0);
      if (failed > 0) {
        ElMessage.warning('手动写入完成：' + (d.message || ('成功 ' + added + ' 个，失败 ' + failed + ' 个，跳过 ' + skipped + ' 个')));
        loadFailures();
      } else {
        ElMessage.success('手动写入完成：已向亚马逊广告组新增 ' + added + ' 个词，跳过 ' + skipped + ' 个');
      }
      runRule(state.candidateRule);
      handleQuery();
    }).catch(e => ElMessage.error('手动执行失败：' + (e.msg || e.message || '')))
      .finally(() => { state.executingCandidates = false; });
  }).catch(() => {});
}
function scheduleText(row) {
  if (!row) return '';
  if (row.scheduleType) return describeSchedule(row);
  return describeCron(row.cron);
}
function openLogs(row) {
  state.logs = []; state.selectedLogIds = []; state.logAction = ''; state.logId = row ? row.id : null; state.logVisible = true; loadLogs();
}
function loadLogs() {
  const p = { limit: 200 };
  if (state.logId) p.ruleId = state.logId;
  if (state.logAction) p.action = state.logAction;
  if (state.queryParams.profileid) p.profileid = state.queryParams.profileid;
  autoKeywordApi.logs(p).then(res => { state.logs = res.data || []; state.selectedLogIds = []; });
}
function actionLabel(action) {
  const map = {
    ADDED: '已添加（成功）', FAILED: '失败', SKIP_DUP: '重复/已存在',
    SKIP_ADDED: '已加过', SKIP_INVALID: '无效跳过', PREVIEW: '预演未写入'
  };
  return map[action] || action || '-';
}
function actionTagType(action) {
  if (action === 'ADDED') return 'success';
  if (action === 'FAILED') return 'danger';
  if (action === 'PREVIEW') return 'info';
  return 'warning';
}
function logSelectable(row) { return row && row.action === 'FAILED'; }
function onLogSelectionChange(rows) {
  state.selectedLogIds = (rows || []).map(r => r.id);
}
function onFailureSelectionChange(rows) {
  state.selectedFailureIds = (rows || []).map(r => r.id);
}
function canJumpAdGroup(row) {
  return !!(row && row.action === 'ADDED' && row.adgroupid && (row.profileid || state.queryParams.profileid));
}
/** 从执行日志点击成功的搜索词，跳转到广告管理对应广告组 */
function jumpToAdGroup(row) {
  if (!row || !row.adgroupid) return;
  const profileid = row.profileid || state.queryParams.profileid || '';
  const groupid = state.groupId || sessionStorage.getItem('ad_group_com_groupid') || '';
  if (groupid) sessionStorage.setItem('ad_group_com_groupid', groupid);
  if (profileid) sessionStorage.setItem('ad_group_com_profileid', profileid);
  router.push({
    path: '/amazon/manager',
    query: {
      profileid: String(profileid),
      groupid: String(groupid),
      campaignid: row.campaignid ? String(row.campaignid) : '',
      adgroupid: String(row.adgroupid),
      campaignname: row.campaignName || '',
      adgroupname: row.adgroupName || '',
      from: 'auto-keyword'
    }
  });
}
/** 失败日志再次执行：按 10 条分批请求，避免远程写 Amazon 耗时长触发网关超时 */
function retryFailedLogs(ids) {
  const clean = (ids || []).map(v => Number(v)).filter(v => v > 0);
  if (!clean.length) { ElMessage.info('请先勾选失败记录'); return; }
  ElMessageBox.confirm(
    '确认再次向亚马逊写入选中的 ' + clean.length + ' 个失败搜索词？广告组关键词已满等限制未解除时仍会失败。',
    '再次执行确认',
    { type: 'warning', confirmButtonText: '确认再次执行', cancelButtonText: '取消' }
  ).then(async () => {
    state.retrying = true;
    state.retryingId = clean.length === 1 ? clean[0] : null;
    let added = 0, failed = 0, skipped = 0;
    try {
      for (let i = 0; i < clean.length; i += 10) {
        const res = await autoKeywordApi.retryFailed(clean.slice(i, i + 10));
        const d = res.data || {};
        added += Number(d.added || 0);
        failed += Number(d.failed || 0);
        skipped += Number(d.skipped || 0);
      }
      const msg = '再次执行完成：成功 ' + added + ' 个，失败 ' + failed + ' 个，跳过 ' + skipped + ' 个';
      if (failed > 0) ElMessage.warning(msg); else ElMessage.success(msg);
    } catch (e) {
      ElMessage.error('再次执行失败：' + (e.msg || e.message || ''));
    } finally {
      state.retrying = false;
      state.retryingId = null;
      state.selectedLogIds = [];
      state.selectedFailureIds = [];
      if (state.logVisible) loadLogs();
      loadFailures();
      handleQuery();
    }
  }).catch(() => {});
}
function loadFailures() {
  // 失败告警取全档案最近 FAILED 日志（不按当前档案过滤，避免漏看其他广告组失败）
  return autoKeywordApi.logs({ action: 'FAILED', limit: 200 }).then(res => {
    state.failureLogs = res.data || [];
    state.failureCount = state.failureLogs.length;
  }).catch(() => { state.failureLogs = []; state.failureCount = 0; });
}
function openFailures() {
  state.failureVisible = true;
  state.failureLoading = true;
  state.selectedFailureIds = [];
  loadFailures().finally(() => { state.failureLoading = false; });
}

onMounted(() => { handleQuery(); loadFailures(); });
</script>

<style scoped>
.main-sty { padding: 10px; }
</style>
