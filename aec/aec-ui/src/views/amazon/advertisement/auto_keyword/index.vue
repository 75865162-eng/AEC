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
      </el-row>
      <el-alert type="info" :closable="false" show-icon style="margin-top:8px"
        title="受控只读模式：「立即扫描」仅做候选扫描与预演，不会向亚马逊写入任何关键词（dryRun）。" />
    </div>

    <el-row>
      <GlobalTable ref="globalTable" :tableData="state.tableData" height="calc(100vh - 300px)"
        @loadTable="loadTableData" :stripe="true" style="width:100%;margin-bottom:16px;">
        <template #field>
          <el-table-column prop="id" label="ID" width="80" />
          <el-table-column prop="ruleName" label="规则名称" min-width="160" show-overflow-tooltip />
          <el-table-column prop="profileid" label="广告档案" width="150" />
          <el-table-column label="目标" min-width="200">
            <template #default="s">
              <span v-if="s.row.campaignid">活动 {{ s.row.campaignid }}</span>
              <span v-else>全部活动</span>
              <span v-if="s.row.adgroupid"> / 广告组 {{ s.row.adgroupid }}</span>
            </template>
          </el-table-column>
          <el-table-column label="转化门槛" width="160">
            <template #default="s">点击≥{{ s.row.minClicks }} / 转化≥{{ s.row.minConversions }}</template>
          </el-table-column>
          <el-table-column label="ACOS上限" width="110">
            <template #default="s">{{ s.row.maxAcos == null ? '不限' : (s.row.maxAcos*100).toFixed(0)+'%' }}</template>
          </el-table-column>
          <el-table-column prop="maxAddPerRun" label="单次上限" width="100" />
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
              <el-button link type="success" @click="runRule(s.row)">立即扫描</el-button>
              <el-button link type="warning" @click="toggle(s.row)">{{ s.row.ruleState==='ENABLED'?'停用':'启用' }}</el-button>
              <el-button link type="danger" @click="delRule(s.row)">删除</el-button>
            </template>
          </el-table-column>
        </template>
      </GlobalTable>
    </el-row>

    <!-- 新建/编辑规则 -->
    <el-dialog v-model="state.dialogVisible" :title="state.editId ? '编辑自动加词规则' : '新建自动加词规则'" width="640px">
      <el-form :model="state.form" label-width="120px" size="default">
        <el-form-item label="规则名称" required>
          <el-input v-model="state.form.ruleName" placeholder="例如：高转化搜索词转精准" />
        </el-form-item>
        <el-form-item label="广告档案ID" required>
          <el-input v-model="state.form.profileid" placeholder="从上方广告组选择器带入，或手动填写" />
        </el-form-item>
        <el-form-item label="目标活动ID">
          <el-input v-model="state.form.campaignid" placeholder="留空=该档案全部活动" />
        </el-form-item>
        <el-form-item label="目标广告组ID">
          <el-input v-model="state.form.adgroupid" placeholder="留空=活动下全部广告组" />
        </el-form-item>
        <el-form-item label="最小点击数">
          <el-input-number v-model="state.form.minClicks" :min="1" :max="10000" />
        </el-form-item>
        <el-form-item label="最小转化数">
          <el-input-number v-model="state.form.minConversions" :min="1" :max="1000" />
        </el-form-item>
        <el-form-item label="ACOS上限">
          <el-input-number v-model="state.form.maxAcosPct" :min="0" :max="500" :precision="0" />
          <span style="margin-left:8px;color:#909399">%（0=不限）</span>
        </el-form-item>
        <el-form-item label="回看天数">
          <el-input-number v-model="state.form.lookbackDays" :min="1" :max="90" />
        </el-form-item>
        <el-form-item label="竞价">
          <el-input-number v-model="state.form.defaultBid" :min="0.01" :max="100" :precision="2" :step="0.05" />
        </el-form-item>
        <el-form-item label="单次最多加词">
          <el-input-number v-model="state.form.maxAddPerRun" :min="1" :max="200" />
        </el-form-item>
        <el-form-item label="定时表达式">
          <el-input v-model="state.form.cron" placeholder="0 0 6 * * ? （默认每天6点，由系统总调度执行）" />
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

    <!-- 执行日志 -->
    <el-dialog v-model="state.logVisible" title="自动加词执行日志" width="1100px">
      <el-row style="margin-bottom:10px">
        <el-space>
          <el-select v-model="state.logAction" placeholder="动作" clearable style="width:160px">
            <el-option label="已添加" value="ADDED" />
            <el-option label="重复跳过" value="SKIP_DUP" />
            <el-option label="阈值跳过" value="SKIP_THRESHOLD" />
            <el-option label="失败" value="FAILED" />
          </el-select>
          <el-button @click="loadLogs">查询</el-button>
        </el-space>
      </el-row>
      <el-table :data="state.logs" size="small" max-height="520" border>
        <el-table-column prop="execTime" label="执行时间" width="160" />
        <el-table-column prop="ruleId" label="规则" width="80" />
        <el-table-column prop="queryText" label="搜索词" min-width="180" show-overflow-tooltip />
        <el-table-column prop="matchType" label="匹配" width="80" />
        <el-table-column prop="bid" label="竞价" width="80" />
        <el-table-column prop="clicks" label="点击" width="70" />
        <el-table-column prop="conversions" label="转化" width="70" />
        <el-table-column label="ACOS" width="80">
          <template #default="s">{{ s.row.acos == null ? 'N/A' : (s.row.acos*100).toFixed(1)+'%' }}</template>
        </el-table-column>
        <el-table-column prop="action" label="动作" width="110" />
        <el-table-column prop="reason" label="原因" min-width="200" show-overflow-tooltip />
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, toRefs } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AdGroup from '@/components/header/ad_group.vue';
import GlobalTable from "@/components/Table/GlobalTable/index.vue";
import autoKeywordApi from '@/api/amazon/advertisement/autoKeywordApi.js';

const globalTable = ref();
const state = reactive({
  queryParams: { profileid: '', ruleState: '' },
  ruleStateFilter: '',
  tableData: { records: [], total: 0 },
  dialogVisible: false,
  editId: null,
  saving: false,
  logVisible: false,
  logAction: '',
  logs: [],
  form: {
    ruleName: '', profileid: '', campaignid: '', adgroupid: '',
    minClicks: 5, minConversions: 1, maxAcosPct: 0,
    lookbackDays: 30, defaultBid: 0.30, maxAddPerRun: 20,
    cron: '0 0 6 * * ?', enabled: true
  }
});

function changeGroup(data) {
  state.queryParams.profileid = data.profileid;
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
  }).catch(() => { state.tableData.records = []; state.tableData.total = 0; });
}

function resetForm() {
  state.editId = null;
  state.form = {
    ruleName: '', profileid: state.queryParams.profileid || '', campaignid: '', adgroupid: '',
    minClicks: 5, minConversions: 1, maxAcosPct: 0,
    lookbackDays: 30, defaultBid: 0.30, maxAddPerRun: 20,
    cron: '0 0 6 * * ?', enabled: true
  };
}
function openAdd() { resetForm(); state.dialogVisible = true; }
function openEdit(row) {
  state.editId = row.id;
  state.form = {
    ruleName: row.ruleName,
    profileid: String(row.profileid || ''),
    campaignid: row.campaignid ? String(row.campaignid) : '',
    adgroupid: row.adgroupid ? String(row.adgroupid) : '',
    minClicks: row.minClicks, minConversions: row.minConversions,
    maxAcosPct: row.maxAcos == null ? 0 : Number((row.maxAcos*100).toFixed(0)),
    lookbackDays: row.lookbackDays, defaultBid: row.defaultBid,
    maxAddPerRun: row.maxAddPerRun, cron: row.cron || '0 0 6 * * ?',
    enabled: row.ruleState === 'ENABLED'
  };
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
    minClicks: state.form.minClicks,
    minConversions: state.form.minConversions,
    maxAcos: state.form.maxAcosPct > 0 ? Number((state.form.maxAcosPct/100).toFixed(4)) : null,
    lookbackDays: state.form.lookbackDays,
    defaultBid: state.form.defaultBid,
    maxAddPerRun: state.form.maxAddPerRun,
    cron: state.form.cron,
    ruleState: state.form.enabled ? 'ENABLED' : 'DISABLED'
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
  ElMessageBox.confirm('预演扫描规则「' + row.ruleName + '」？（受控只读：不会向亚马逊写入关键词）', '提示', { type: 'info' }).then(() => {
    ElMessage.info('正在扫描，请稍候…');
    autoKeywordApi.execute(row.id).then(res => {
      const d = res.data || {};
      if (d.dryRun) {
        ElMessage.success('预演完成：候选 ' + (d.candidates||0) + ' 个，可加 ' + (d.preview||0) + ' 个，跳过 ' + (d.skipped||0) + ' 个；未写入亚马逊');
      } else {
        ElMessage.success('扫描完成：本次添加 ' + (d.added||0) + ' 个词，跳过 ' + (d.skipped||0) + ' 个');
      }
      handleQuery();
    }).catch(e => ElMessage.error('扫描失败：' + (e.msg || e.message || '')));
  }).catch(() => {});
}
function openLogs(row) {
  state.logs = []; state.logAction = ''; state.logId = row ? row.id : null; state.logVisible = true; loadLogs();
}
function loadLogs() {
  const p = { limit: 200 };
  if (state.logId) p.ruleId = state.logId;
  if (state.logAction) p.action = state.logAction;
  if (state.queryParams.profileid) p.profileid = state.queryParams.profileid;
  autoKeywordApi.logs(p).then(res => { state.logs = res.data || []; });
}

onMounted(() => { handleQuery(); });
</script>

<style scoped>
.main-sty { padding: 10px; }
</style>
