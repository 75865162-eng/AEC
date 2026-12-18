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

  <!-- Phase0 体检状态条：证明"每天定时找到问题"是否成立（最近扫描/失败/停更红条） -->
  <div v-if="lastScan && lastScan.present" class="dq-statusbar"
       :class="lastScan.stale || lastScan.status==='FAILED' ? 'dq-status-bad' : (lastScan.status==='PARTIAL' || lastScan.rulesFailed ? 'dq-status-warn' : 'dq-status-ok')">
    <span class="dq-status-dot"></span>
    <span><b>最近体检：</b>{{ scanStatusText }}</span>
    <span class="dq-status-sep">|</span>
    <span>规则 {{ lastScan.rulesSuccess || 0 }}/{{ lastScan.rulesTotal || 0 }} 成功<span v-if="lastScan.rulesFailed">，<b class="dq-status-err">{{ lastScan.rulesFailed }} 条失败</b></span></span>
    <span class="dq-status-sep">|</span>
    <span>命中 {{ lastScan.issuesFound || 0 }} · 新增 {{ lastScan.issuesOpened || 0 }} · 自动闭环 {{ lastScan.issuesClosed || 0 }}</span>
    <span class="dq-status-sep">|</span>
    <span>耗时 {{ scanDurationText }}</span>
    <span v-if="lastScan.stale" class="dq-status-err">　⚠ 已超过 26 小时无成功扫描（看门狗将生成 SCAN_STALE P0 问题）</span>
    <span v-else-if="lastScan.rulesFailed && lastScan.errorMessage" class="dq-status-err">　{{ lastScan.errorMessage }}</span>
  </div>
  <el-alert v-else-if="lastScan && !lastScan.present" type="info" :closable="false" show-icon style="margin-bottom:12px"
    title="扫描运行记录尚未初始化（迁移未执行）；首次扫描后可在此查看每日体检状态。"/>

  <!-- 公共筛选条件 -->
  <el-card shadow="never" class="dq-filter">
    <el-form :inline="true" size="small">
      <el-form-item label="店铺"><el-input v-model="q.sellerAccountId" placeholder="卖家账号ID" clearable style="width:150px"/></el-form-item>
      <el-form-item label="ASIN"><el-input v-model="q.asin" placeholder="按 ASIN 定位" clearable style="width:150px"/></el-form-item>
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
      <el-form-item><el-button type="primary" @click="search">查询</el-button></el-form-item>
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
          <el-card shadow="never" header="按严重程度分布（点击行下钻；问题数=历史累计，未闭环=当前待处理）">
            <el-table :data="overview.bySeverity||[]" size="small" @row-click="drillSeverity" style="cursor:pointer">
              <el-table-column prop="severity" label="严重程度" width="100"/>
              <el-table-column prop="cnt" label="问题数(累计)" sortable/>
              <el-table-column prop="open_cnt" label="未闭环" sortable/>
            </el-table>
          </el-card>
        </el-col>
        <el-col :span="12">
          <el-card shadow="never" header="按业务域分布（点击行下钻；问题数=历史累计，未闭环=当前待处理）">
            <el-table :data="overview.byDomain||[]" size="small" @row-click="drillDomain" style="cursor:pointer">
              <el-table-column prop="domain_code" label="业务域"/>
              <el-table-column prop="cnt" label="问题数(累计)" sortable/>
              <el-table-column prop="p0_cnt" label="P0(累计)" sortable/>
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
        <el-table-column prop="issueTitle" label="问题" min-width="220" show-overflow-tooltip>
          <template #default="{row}">{{ displayIssueTitle(row) }}</template>
        </el-table-column>
        <el-table-column prop="domainCode" label="模块" width="100"/>
        <el-table-column prop="issueType" label="类型" width="140"/>
        <el-table-column label="图片" width="64" align="center">
          <template #default="{row}"><SkuThumb :row="row" :sku-fields="['asin','objectId','sku']" /></template>
        </el-table-column>
        <el-table-column label="ASIN" width="170" show-overflow-tooltip>
          <template #default="{row}">
            <span>{{ formatSiteLabel(row) }} · </span>
            <el-button v-if="locatableSku(row)" link type="primary" class="dq-sku-link" @click.stop="locateSku(row)">{{ displayAsin(row) }}</el-button>
            <span v-else>{{ displayAsin(row) }}</span>
          </template>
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
        :total="issueTotal" :page-sizes="[50,100,200,500]" v-model:page-size="pageSize" v-model:current-page="page"
        @current-change="loadIssues" @size-change="onSizeChange"/>
    </el-tab-pane>

    <!-- 3. 字段级诊断 -->
    <el-tab-pane label="字段级诊断" name="diagnose">
      <el-alert type="info" show-icon :closable="false" style="margin-bottom:10px"
        title="展示每条问题的 current/expected/来源/是否落库；依据来自证据明细，可追溯到原始业务记录。"/>
      <el-table :data="issues.slice(0,100)" size="small" border max-height="560">
        <el-table-column label="图片" width="64" align="center">
          <template #default="{row}"><SkuThumb :row="row" :sku-fields="['asin','objectId','sku']" /></template>
        </el-table-column>
        <el-table-column prop="issueTitle" label="问题" min-width="200" show-overflow-tooltip>
          <template #default="{row}">{{ displayIssueTitle(row) }}</template>
        </el-table-column>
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
        <span style="margin-left:8px;color:#909399;font-size:12px">快照更新时间：{{ syncUpdatedAt || '未知' }} · 每日 04:35 自动刷新</span>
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
          <el-card shadow="never" class="dq-card" :class="domainRuleCount(d.v)===0 ? 'dq-card-uncovered' : ''"
            @click="domainRuleCount(d.v)===0 ? null : drillDomain({domain_code:d.v})" style="cursor:pointer">
            <div class="dq-card-label">{{d.l}}</div>
            <template v-if="domainRuleCount(d.v)===0">
              <div class="dq-card-num dq-uncovered">未覆盖</div>
              <div class="dq-card-sub">暂无检测规则（不是健康，是还没量）</div>
            </template>
            <template v-else>
              <div class="dq-card-num">{{ domainIssueCount(d.v) }}</div>
              <div class="dq-card-sub">{{ domainRuleCount(d.v) }} 条规则 · 条未闭环问题</div>
            </template>
          </el-card>
        </el-col>
      </el-row>
    </el-tab-pane>

    <!-- 7. 问题修复任务 -->
    <el-tab-pane label="修复任务" name="repair">
      <el-alert type="warning" show-icon :closable="false" style="margin-bottom:10px"
        title="补录直接写入各问题的真实源表（季节权重/本地物料主档成本/商品主数据/广告重拉），仅记录操作人并写审计留痕；采购成本补录后自动重算利润并重建事实层。"/>
      <div style="margin-bottom:10px;display:flex;align-items:center;gap:10px">
        <el-button type="primary" size="small" :disabled="!repairableIssues.length" @click="startRepairLoop">
          逐条补录（{{ repairableIssues.length }} 条待处理）
        </el-button>
        <span style="color:#909399;font-size:12px">按问题对象补录到真实源表；已补录 {{ resolvedCount }} 条</span>
      </div>
      <el-table :data="repairIssues" size="small" border max-height="560">
        <el-table-column label="图片" width="64" align="center">
          <template #default="{row}"><SkuThumb :row="row" :sku-fields="['asin','objectId','sku']" /></template>
        </el-table-column>
        <el-table-column prop="severity" label="级别" width="70" :formatter="sevFmt"/>
        <el-table-column prop="issueTitle" label="问题" min-width="220" show-overflow-tooltip>
          <template #default="{row}">{{ displayIssueTitle(row) }}</template>
        </el-table-column>
        <el-table-column prop="issueStatus" label="状态" width="100"/>
        <el-table-column label="补录" width="110">
          <template #default="{row}">
            <el-tag v-if="repairSupported(row.ruleCode)" type="success" size="small">可补录</el-tag>
            <el-tag v-else type="info" size="small">仅跳转</el-tag>
          </template>
        </el-table-column>
        <el-table-column fixed="right" label="流转" width="220">
          <template #default="{row}">
            <el-button link type="primary" @click="openRepairDrawer(row)">补录</el-button>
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
  <el-drawer v-model="evidenceVisible" :title="'检测依据 · '+(current?displayIssueTitle(current):'')" size="46%">
    <div v-if="current" class="ev-meta">
      <p><b>问题：</b>{{displayIssueTitle(current)}}</p>
      <p><b>描述：</b>{{current.issueDescription||'-'}}</p>
      <p><b>当前值：</b>{{current.currentValue||'-'}}　<b>期望值：</b>{{current.expectedValue||'-'}}</p>
      <p><b>来源规则：</b>{{current.ruleCode}} @ {{current.ruleVersion}}</p>
    </div>
    <el-divider content-position="left">原始受影响记录</el-divider>
    <el-table :data="evRows" size="small" border>
      <el-table-column label="图片" width="64" align="center">
        <template #default="{row}"><SkuThumb :row="row" :sku-fields="['asin','ref_object_id','sku','objectId']" /></template>
      </el-table-column>
      <el-table-column prop="ref_object_id" label="对象" width="150"/>
      <el-table-column prop="raw_source" label="来源" width="180" show-overflow-tooltip/>
      <el-table-column prop="raw_value" label="原始数据" min-width="300" show-overflow-tooltip/>
    </el-table>
    <div v-if="!evRows.length" class="dq-empty">暂无证据明细</div>
  </el-drawer>

  <!-- 补录抽屉：逐条补完缺失内容 -->
  <el-drawer v-model="repairVisible" size="50%" :title="'补录缺失 · '+(repairCurrent?displayIssueTitle(repairCurrent):'')"
    :before-close="onRepairClose">
    <template v-if="repairCurrent">
      <div class="ev-meta">
        <p><b>规则：</b>{{repairCurrent.ruleCode}}　<b>级别：</b>{{repairCurrent.severity}}　<b>ASIN：</b>{{ displayAsin(repairCurrent) }}</p>
        <p><b>当前值：</b>{{repairCurrent.currentValue||'缺失'}}　<b>期望：</b>{{repairCurrent.expectedValue||'-'}}</p>
        <p><b>进度：</b>{{repairIndex+1}} / {{repairLoopList.length}}　<span style="color:#909399">操作人：{{repairOperator||'未填写'}}</span></p>
      </div>
      <el-form :inline="true" size="small" style="margin:10px 0">
        <el-form-item label="操作人"><el-tag type="info" size="small">{{ repairOperator || '当前登录账号' }}</el-tag><span style="color:#909399;margin-left:8px;font-size:12px">自动取当前登录账号，无需填写</span></el-form-item>
      </el-form>

      <el-alert v-if="repairCap && repairCap.mode==='REPULL'" type="info" show-icon :closable="false" style="margin-bottom:10px"
        title="该问题为数据过期，需重新拉取广告报表（异步入库），不是字段补录。"/>
      <el-alert v-else-if="!repairCap || !repairCap.supported" type="warning" show-icon :closable="false" style="margin-bottom:10px"
        title="该类型暂不支持首页补录，请使用「去修复」跳转既有入口。"/>

      <!-- 字段补录表单 -->
      <div v-if="repairCap && repairCap.mode==='FIELD'">
        <el-alert v-if="repairCurrent.ruleCode==='PROFIT_COST_MISSING'" type="warning" show-icon :closable="false" style="margin-bottom:10px"
          title="采购成本写入本地物料主档 t_erp_material.price（按 ASIN），提交后自动重算利润(V2 权威版本)并重建利润事实层；成本须为真实值，禁止补 0 造数。"/>
        <el-form size="small" label-width="90px">
          <template v-if="repairCurrent.ruleCode==='SEASON_WEIGHT_RANGE'">
            <el-form-item v-for="m in 12" :key="m" :label="'w'+m">
              <el-input-number v-model="repairForm['w'+m]" :min="10" :max="100" :controls="false" placeholder="留空不改(10-100)" style="width:200px"/>
            </el-form-item>
            <el-alert type="info" :closable="false" title="仅填写需要修正的月份；留空的月份保持原值。"/>
          </template>
          <template v-else-if="repairCurrent.ruleCode==='PROFIT_COST_MISSING'">
            <el-alert v-if="repairPreviewLoading" type="info" :closable="false" title="正在读取商品主档与本地物料成本…" show-icon style="margin-bottom:10px"/>
            <el-alert v-if="repairPreviewData && repairPreviewData.reason" type="warning" :closable="false" :title="repairPreviewData.reason" show-icon style="margin-bottom:10px"/>
            <template v-if="repairPreviewData && !repairPreviewData.reason">
              <el-form-item label="SKU"><span style="color:#606266;font-size:12px">{{ repairPreviewData.existing.sku || '—' }}</span></el-form-item>
              <el-form-item label="ASIN"><span style="color:#606266;font-size:12px">{{ repairPreviewData.existing.asin || '—' }}</span></el-form-item>
              <el-form-item label="当前物料成本"><span style="color:#909399;font-size:12px">{{ repairPreviewData.existing.purchaseCost || '缺失' }}</span></el-form-item>
            </template>
            <el-form-item label="采购成本"><el-input-number v-model="repairForm.purchaseCost" :min="0.0001" :precision="4" :controls="false" placeholder="真实采购成本(元/件)" style="width:220px"/></el-form-item>
            <el-alert type="info" :closable="false" show-icon title="仅填真实单位采购成本；提交后该 SKU 有销量的销售日自动补齐成本指标，下次扫描不再命中。"/>
          </template>
          <template v-else-if="repairCurrent.ruleCode==='SEASON_WEIGHT_MISSING'">
            <el-alert type="info" :closable="false" show-icon style="margin-bottom:10px"
              title="季节权重缺失：只填需要补的月份（10-100，100=中性），留空保持原值。写入真实权重表并自动关单。"/>
            <el-form-item v-for="m in 12" :key="m" :label="'w'+m">
              <el-input-number v-model="repairForm['w'+m]" :min="10" :max="100" :controls="false"
                :placeholder="repairPreviewData && repairPreviewData.existing['w'+m]!=null ? ('当前:'+repairPreviewData.existing['w'+m]+' 留空不改') : '缺失·请填(10-100)'" style="width:240px"/>
              <span v-if="repairPreviewData && repairPreviewData.existing['w'+m]!=null" style="color:#67c23a;font-size:12px;margin-left:8px">当前 {{repairPreviewData.existing['w'+m]}}</span>
              <span v-else style="color:#f56c6c;font-size:12px;margin-left:8px">缺失</span>
            </el-form-item>
          </template>
          <template v-else-if="repairCurrent.ruleCode==='STRATEGY_GOAL_MISSING'">
            <el-alert v-if="repairPreviewLoading" type="info" :closable="false" title="正在读取经营主档真实数据…" show-icon style="margin-bottom:10px"/>
            <el-alert v-if="repairPreviewData && repairPreviewData.reason" type="warning" :closable="false" :title="repairPreviewData.reason" show-icon style="margin-bottom:10px"/>
            <template v-if="repairPreviewData && !repairPreviewData.reason">
              <el-form-item label="SKU">
                <span style="color:#606266;font-size:12px">{{ repairPreviewData.existing.sku || '—' }}</span>
              </el-form-item>
              <el-form-item label="当前目标">
                <span style="color:#909399;font-size:12px">{{ repairPreviewData.existing.goal || '未配置' }}</span>
              </el-form-item>
              <el-form-item label="经营目标">
                <el-select v-model="repairForm.goal" placeholder="选择经营目标" style="width:240px">
                  <el-option label="GROWTH 增长" value="GROWTH"/>
                  <el-option label="PROFIT 利润" value="PROFIT"/>
                  <el-option label="CLEARANCE 清仓" value="CLEARANCE"/>
                  <el-option label="HOLD 维持" value="HOLD"/>
                </el-select>
              </el-form-item>
              <el-alert type="info" :closable="false" show-icon style="margin-top:4px"
                title="经营目标写入策略主档 goal，驱动 F 维标签与广告/清仓策略；提交后自动关单。"/>
            </template>
          </template>
          <template v-else-if="repairCurrent.ruleCode==='PRODUCT_OPEN_DATE_MISSING'">
            <el-alert v-if="repairPreviewLoading" type="info" :closable="false" title="正在读取商品主档真实数据…" show-icon style="margin-bottom:10px"/>
            <el-alert v-if="repairPreviewData && repairPreviewData.reason" type="warning" :closable="false" :title="repairPreviewData.reason" show-icon style="margin-bottom:10px"/>
            <template v-if="repairPreviewData && !repairPreviewData.reason">
              <el-form-item label="SKU">
                <span style="color:#606266;font-size:12px">{{ repairPreviewData.existing.sku || '—' }}</span>
              </el-form-item>
              <el-form-item label="商品名">
                <span style="color:#606266;font-size:12px">{{ repairPreviewData.existing.name || '—' }}</span>
              </el-form-item>
              <el-form-item label="当前上架日">
                <span style="color:#909399;font-size:12px">{{ repairPreviewData.existing.openDate || '缺失' }}</span>
              </el-form-item>
              <el-form-item label="上架日期">
                <el-date-picker v-model="repairForm.openDate" type="date" value-format="yyyy-MM-dd" placeholder="选择真实上架日期" style="width:240px"/>
              </el-form-item>
              <el-alert type="warning" :closable="false" show-icon style="margin-top:4px"
                title="上架日期影响新品期判定与生命周期标签；请填真实上架日，写入商品主档后自动关单。"/>
            </template>
          </template>
          <template v-else-if="repairCurrent.ruleCode==='PRODUCT_KEY_MISSING'">
            <el-alert v-if="repairPreviewLoading" type="info" :closable="false" title="正在读取商品主档真实数据…" show-icon style="margin-bottom:10px"/>
            <el-alert v-if="repairPreviewData && repairPreviewData.reason" type="warning" :closable="false" :title="repairPreviewData.reason" show-icon style="margin-bottom:10px"/>
            <template v-if="repairPreviewData && !repairPreviewData.reason">
              <el-form-item label="商品名">
                <span style="color:#606266;font-size:12px">{{ repairPreviewData.existing.name || '—' }}</span>
              </el-form-item>
              <el-form-item label="ASIN">
                <el-tag v-if="repairPreviewData.existing.asin" type="success" size="small">{{ repairPreviewData.existing.asin }}（API/主档已有，自动采用）</el-tag>
                <el-input v-else v-model="repairForm.asin" placeholder="主档确实缺失，请补真实ASIN" style="width:260px"/>
              </el-form-item>
              <el-form-item label="站点ID">
                <el-tag v-if="repairPreviewData.existing.marketplaceid" type="success" size="small">{{ repairPreviewData.existing.marketplaceid }}（API/主档已有，自动采用）</el-tag>
                <el-input v-else v-model="repairForm.marketplaceid" placeholder="主档确实缺失，请补 marketplaceid" style="width:260px"/>
              </el-form-item>
              <el-form-item label="SKU">
                <el-input v-model="repairForm.sku" :placeholder="repairPreviewData.existing.sku ? ('主档已有：'+repairPreviewData.existing.sku+'（留空则不改）') : '填写与 ASIN 配对的本地 SKU'" style="width:280px"/>
              </el-form-item>
              <el-alert type="info" :closable="false" show-icon style="margin-top:4px"
                title="SKU 用于与 ASIN 配对本地商品；ASIN 与站点由 API/主档自动带出，无需手填。只提交你填写的字段。"/>
            </template>
          </template>
        </el-form>
      </div>

      <!-- 广告重拉表单 -->
      <div v-else-if="repairCap && repairCap.mode==='REPULL'">
        <el-form size="small" label-width="90px">
          <el-form-item label="广告授权ID"><el-input v-model="repairForm.authid" placeholder="authid（广告授权ID）" style="width:240px"/></el-form-item>
          <el-form-item label="开始日期"><el-input v-model="repairForm.start" placeholder="yyyy-MM-dd（可选）" style="width:200px"/></el-form-item>
          <el-form-item label="结束日期"><el-input v-model="repairForm.end" placeholder="yyyy-MM-dd（可选）" style="width:200px"/></el-form-item>
        </el-form>
      </div>

      <!-- 补录结果 -->
      <el-alert v-if="repairResult" :type="repairResult.ok?'success':'error'" show-icon :closable="false" style="margin:10px 0">
        <template #title>{{ repairResult.ok ? '补录成功' : ('补录失败：'+(repairResult.reason||'未知原因')) }}</template>
        <div v-if="repairResult.ok" style="font-size:12px;margin-top:4px">
          目标：{{repairResult.targetTable||'—'}}<span v-if="repairResult.after">　补录后：{{repairResult.after}}</span>
          <span v-if="repairResult.note">　{{repairResult.note}}</span>
        </div>
      </el-alert>

      <!-- 审计留痕 -->
      <el-divider content-position="left">补录留痕</el-divider>
      <el-table :data="repairLogs" size="small" border v-if="repairLogs.length">
        <el-table-column prop="created_at" label="时间" width="150"/>
        <el-table-column prop="operator" label="操作人" width="100"/>
        <el-table-column prop="result" label="结果" width="80"/>
        <el-table-column prop="before_value" label="前值" min-width="120" show-overflow-tooltip/>
        <el-table-column prop="after_value" label="后值" min-width="120" show-overflow-tooltip/>
      </el-table>
      <div v-else class="dq-empty">暂无留痕</div>
    </template>

    <div style="margin-top:16px;display:flex;justify-content:space-between">
      <el-button :disabled="repairIndex<=0" @click="prevRepair">上一条</el-button>
      <el-space>
        <el-button type="primary" :loading="repairSubmitting"
          :disabled="!repairCap || !repairCap.supported" @click="submitRepair">提交补录</el-button>
        <el-button type="success" :disabled="!repairResult || !repairResult.ok" @click="nextRepair">下一条</el-button>
      </el-space>
    </div>
  </el-drawer>

  <!-- C 类问题「具体修复方案」：系统计算值无手填入口，点修复先弹出可执行方案，再决定是否前往 -->
  <el-dialog v-model="guideVisible" width="600px" :title="'修复方案 · '+(guideRow?displayIssueTitle(guideRow):'')">
    <template v-if="guideRow">
      <el-alert type="warning" show-icon :closable="false" style="margin-bottom:12px"
        :title="guide.title"
        :description="guide.why"/>
      <div style="font-size:13px;line-height:1.9">
        <div style="font-weight:600;margin:6px 0 4px">该问题为什么不能直接填</div>
        <div style="color:#606266">{{ guide.why }}</div>
        <div style="font-weight:600;margin:12px 0 4px">具体修复步骤</div>
        <ol style="margin:0;padding-left:20px;color:#606266">
          <li v-for="(s,i) in guide.steps" :key="i">{{ s }}</li>
        </ol>
        <div style="font-weight:600;margin:12px 0 4px">修复后如何消除</div>
        <div style="color:#606266">{{ guide.close }}</div>
      </div>
      <div style="margin-top:14px;padding:8px 10px;background:var(--el-fill-color-light,#f5f7fa);border-radius:4px;font-size:12px;color:#909399">
        目标页面：{{ guide.routeLabel }}（{{ guide.route }}）· 已按 ASIN/SKU 定位到该记录，进入后请用页面筛选框核对同一 SKU/站点。
      </div>
    </template>
    <template #footer>
      <el-button @click="guideVisible=false">关闭</el-button>
      <el-button type="primary" @click="gotoGuideRoute">前往「{{ guide.routeLabel }}」处理</el-button>
    </template>
  </el-dialog>
</div>
</template>

<script>
import dqApi from '@/api/amazon/dq/dqApi';
import useUserStore from '@/hooks/store/useUserStore';

export default {
  name: 'DataHealthCenter',
  data() {
    return {
      activeTab: 'overview',
      scanning: false,
      loading: false,
      page: 1,
      pageSize: 100,
      issueTotal: 0,
      repairIssues: [],
      // 问题工作台默认只看未闭环：已 RESOLVED/IGNORED 的问题（如已补齐真实成本的成本缺失项）
      // 不再占据工作台首屏——"没问题就不展示"。需要追溯历史时用上方「状态」下拉切到 RESOLVED/全部。
      q: { sellerAccountId:'', asin:'', marketplace:'', domainCode:'', issueType:'', severity:'', issueStatus:'OPEN', assignedUserId:'' },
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
      evRows: [],
      // 补录闭环
      repairVisible: false,
      repairIndex: 0,
      repairCurrent: null,
      repairCap: null,
      repairPreviewData: null,
      repairPreviewLoading: false,
      repairForm: {},
      // 操作人默认取当前登录账号，不要求手填（谁修复就是谁）
      repairOperator: (useUserStore.name && useUserStore.name.value) || '',
      repairResult: null,
      repairLogs: [],
      repairSubmitting: false,
      repairCapCache: {},
      repairLoopList: [],
      // 兜底路由表：即便 issue.repair_route 为空(历史存量/新扫描未写库)，
      // 也按规则码直达生产在册的补录页面，绝不弹"暂不支持"卡死用户。
      // 与后端 t_dq_rule.repair_route 保持一致（2026-12-17 生产实测口径）。
      repairRouteFallback: {
        PRODUCT_OPEN_DATE_MISSING: '/erp/product/localproduct',
        INVENTORY_HEALTH_NEEDS_DATA: '/amazon/sales/replenish',
        TAG_NEEDS_DATA: '/erp/product/localproduct',
        STRATEGY_GOAL_MISSING: '/erp/product/localproduct',
        PRODUCT_KEY_MISSING: '/erp/product/localproduct',
        FORECAST_NO_BASE: '/amazon/sales/replenish',
        REPLENISH_SALES_MISSING: '/amazon/sales/replenish',
        SEASON_WEIGHT_MISSING: '/amazon/sales/replenish',
        SEASON_WEIGHT_RANGE: '/amazon/sales/replenish',
        AD_REPORT_DATA_MISSING: '/amazon/a/download',
        AD_REPORT_STALE: '/amazon/a/download',
        PROFIT_COST_MISSING: '/amazon/profit/v2',
        PROFIT_DATA_INCOMPLETE: '/amazon/profit/v2'
      },
      // C 类：系统计算值，无手填入口。点修复弹出具体方案再前往，不让用户跳过去干瞪眼。
      guideVisible: false,
      guideRow: null,
      guide: { title:'', why:'', steps:[], close:'', route:'', routeLabel:'' },
      repairGuides: {
        REPLENISH_SALES_MISSING: {
          title: '补货销量基准缺失 —— 系统计算值，需在补货建议重算',
          why: '近30天销量(sales_month)由「订单/销量报表同步 → 汇总 → 补货引擎」自动算出，页面没有手填销量的入口。加拿大/墨西哥从未发货且无历史销量的库存（多为美国镜像库存）已按规则排除，仅保留有真实销量/发货记录的站点。',
          steps: [
            '进入补货建议后，用筛选框按该 SKU/站点定位到这条补货结果。',
            '先在「数据链路监测」确认该 SKU 的订单/销量报表是否成功同步、落库（若 API 未返回或映射失败，重算也不会有数据）。',
            '若上游有销量数据但未同步：先重拉对应站点的订单/销量报表，等数据落库。',
            '回到补货建议，点「正式重算写库」，系统用真实销量重算 sales_month 与补货量。',
            '重算完成后回到本工作台点「增量检测」，该问题自动闭环。'
          ],
          close: '销量由真实订单数据重算补齐，不手工造数；重算后下次扫描此问题自动消失。',
          route: '/amazon/sales/replenish', routeLabel: '补货建议'
        },
        FORECAST_NO_BASE: {
          title: '需求预测无基准 —— 系统计算值，需在补货建议重算预测',
          why: 'forecast_30 由需求预测引擎基于多窗口销量算出，无有效月销量则整行判 NEEDS_DATA，页面没有手填入口。',
          steps: [
            '进入补货建议，切到「需求预测」页签，按该 SKU/站点定位。',
            '确认该 SKU 近30/15/7天销量是否已同步（在页面的诊断面板可直接看到各窗口销量与缺失项）。',
            '若销量缺失：先补齐订单/销量报表同步，再点「正式重算写库」重算需求预测。',
            '低基数/断货导致的，先补齐断货期销量与库存数据再重算。',
            '重算完成后回本工作台点「增量检测」，问题自动闭环。'
          ],
          close: '预测值随真实销量重算生成；数据齐备后下次扫描自动消失。',
          route: '/amazon/sales/replenish', routeLabel: '补货建议', tab: 'forecast'
        },
        INVENTORY_HEALTH_NEEDS_DATA: {
          title: '库存健康分档缺数据 —— 系统计算值，需在补货建议重算',
          why: '库存健康分档由引擎按当前库存(可售/在途)+近30天销量自动给每个 SKU 打标(B/A/C/F 标签)，无有效销量即判 NEEDS_DATA，页面没有手填分档的入口。系统每日 08:45 自动重算一次（补货/预测重算之后），也可手动点「正式重算写库」。',
          steps: [
            '进入补货建议，按该 SKU/站点定位到库存健康记录。',
            '确认该 SKU 的销量基准与 FBA 库存/在途数据是否同步完整。',
            '补齐后点「正式重算写库」，系统按真实销量与库存重新计算健康分档与覆盖天数。',
            '重算完成后回本工作台点「增量检测」，问题自动闭环。'
          ],
          close: '健康分档随真实销量与库存重算生成；数据齐备后下次扫描自动消失。',
          route: '/amazon/sales/replenish', routeLabel: '补货建议'
        },
        AD_REPORT_DATA_MISSING: {
          title: '广告报表关键数据缺失 —— 需在广告报表下载页重新拉取',
          why: '广告销量/花费来自亚马逊广告报表同步，不是手填字段；缺数据时需重新拉取报表（异步入库）。',
          steps: [
            '进入广告报表下载页，选择对应站点与日期范围。',
            '使用对应店铺授权(authid)重新拉取广告报表，等待异步入库完成。',
            '入库后广告决策引擎用真实报表数据重算，不再判 BLOCKED/NEEDS_DATA。',
            '回本工作台点「增量检测」，问题自动闭环。'
          ],
          close: '广告数据由真实报表重拉补齐；入库后下次扫描自动消失。',
          route: '/amazon/a/download', routeLabel: '广告报表下载'
        },
        TAG_NEEDS_DATA: {
          title: '经营标签数据不足(NEEDS_DATA) —— 标签是算出来的，要补的是上游数据',
          why: 'A/B/C/D/F 五维经营标签由标签引擎基于销量、库存、季节权重、主档目标自动计算；任一维上游数据缺失即 NEEDS_DATA，标签本身没有手填入口。',
          steps: [
            '进入本地产品页后，用筛选框按该 SKU 定位，打开该商品的工作簿/标签面板，查看是哪一维（销量/库存/权重/目标）显示 NEEDS_DATA。',
            '若为销量不足：到补货建议核对销量同步并重算；若为季节权重：在权重面板补齐 12 个月权重；若为经营目标：在策略主档配置 goal。',
            '上游数据补齐后，标签引擎会在下次重算时自动把该维从 NEEDS_DATA 更新为真实标签。',
            '回本工作台点「增量检测」，问题自动闭环。'
          ],
          close: '标签随上游数据重算自动生成；数据齐备后下次扫描自动消失。',
          route: '/erp/product/localproduct', routeLabel: '本地产品'
        },
        PROFIT_DATA_INCOMPLETE: {
          title: '利润数据不完整 —— 依赖成本/费用源数据补齐后重算',
          why: '利润为派生计算结果（收入减采购成本、头程、广告费等），data_completeness 不足时判不完整；需在利润中心核对缺失的源数据项，利润值本身不能手填。',
          steps: [
            '进入利润中心 V2，按该 SKU/站点定位到利润结果行，查看 missing_items 指向哪个缺失项。',
            '若为采购成本/头程缺失：系统会自动按本地产品主档价格与本地产地包装尺寸(pkgdimensions)计费重×海运单价兜底，并按站点汇率折算；仍缺失说明主档无真实价格/尺寸/运费单价，需在本地产品页补齐。',
            '若为广告费缺失：确认对应结算/广告报表是否已同步该 SKU 数据，缺失则先重拉对应报表。',
            '系统每日 08:50 自动重算统一利润 v2（写权威版本），源数据补齐后也会在补齐流程中即时重算。',
            '回本工作台点「增量检测」，问题自动闭环。'
          ],
          close: '利润随真实源数据重算补齐；数据齐备后下次扫描自动消失。',
          route: '/amazon/profit/v2', routeLabel: '利润中心'
        }
      }
    };
  },
  computed: {
    lastScan() {
      return (this.overview && this.overview.lastScan) || {};
    },
    scanStatusText() {
      const s = this.lastScan || {};
      const map = { SUCCESS:'成功', PARTIAL:'部分成功', FAILED:'失败', RUNNING:'执行中' };
      const st = map[s.status] || s.status || '未知';
      return (s.startedAt || '未知时间') + ' · ' + st;
    },
    scanDurationText() {
      const ms = Number(this.lastScan.durationMs || 0);
      if (!ms) return '-';
      return ms >= 1000 ? (ms / 1000).toFixed(1) + 's' : ms + 'ms';
    },
    syncUpdatedAt() {
      let max = '';
      (this.syncChain || []).forEach(r => {
        const v = String(r.updated_at || r.updatedAt || '');
        if (v && v > max) max = v;
      });
      return max;
    },
    statCards() {
      const o = this.overview || {};
      return [
        {label:'健康评分', value: (o.healthScore!=null?o.healthScore:'--'), cls:'', sub:'参考值，非门禁依据'},
        {label:'问题总数', value: o.totalIssues||0, cls:'', sub:'跨全站业务域'},
        {label:'未闭环', value: o.openIssues||0, cls:'dq-warn', sub:'OPEN 状态'},
        {label:'P0 严重', value: o.p0Issues||0, cls:'dq-danger', sub:'未闭环·影响财务/利润/链路'}
      ];
    },
    // 待补录问题（未闭环；修复任务页独立加载，不受问题列表分页影响）
    repairableIssues() {
      return (this.repairIssues || []).filter(r => r.issueStatus !== 'RESOLVED');
    },
    resolvedCount() {
      return (this.issues || []).filter(r => r.issueStatus === 'RESOLVED').length;
    }
  },
  async created() {
    this.loadAll();
    // 操作人自动取当前登录账号：若用户信息尚未加载，触发加载后回填。
    try {
      if (!useUserStore.name.value) {
        await useUserStore.loadUserInfo();
      }
      const nm = useUserStore.name.value || (useUserStore.userInfo.value && (useUserStore.userInfo.value.name || useUserStore.userInfo.value.userName));
      if (nm) this.repairOperator = nm;
    } catch (e) { /* 取不到时用空串，提交由后端记 unknown，不阻断页面 */ }
  },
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
      this.loadIssues();
      this.loadRepairIssues();
      dqApi.rules({}).then(r => { this.rules = r.data || []; }).catch(()=>{});
      dqApi.formulas({}).then(r => { this.formulas = r.data || []; }).catch(()=>{});
      dqApi.syncChain({}).then(r => { this.syncChain = r.data || []; }).catch(()=>{});
    },
    search() {
      this.page = 1;
      this.loadAll();
    },
    // 问题列表：服务端分页（total 与筛选同口径，1937+ 条全部可达，不再被 LIMIT 500 截断）
    loadIssues() {
      const q = Object.assign(this.buildQuery(), { page: this.page, pageSize: this.pageSize });
      delete q.limit;
      this.loading = true;
      dqApi.issuesPage(q).then(r => {
        const d = r.data || {};
        this.issues = d.rows || [];
        this.issueTotal = d.total || 0;
      }).catch(()=>{ this.issues = []; this.issueTotal = 0; }).finally(()=>{ this.loading = false; });
    },
    onSizeChange() {
      this.page = 1;
      this.loadIssues();
    },
    // 修复任务页：未闭环队列独立加载（最多 500 条），避免分页导致"逐条补录"只覆盖当前页
    loadRepairIssues() {
      const q = Object.assign(this.buildQuery(), { issueStatus: 'OPEN', limit: 500 });
      dqApi.issues(q).then(r => { this.repairIssues = r.data || []; }).catch(()=>{ this.repairIssues = []; });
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
      if (n === 'issues' || n === 'diagnose') {
        this.loadIssues();
      } else if (n === 'repair') {
        this.loadRepairIssues();
      }
    },
    runScan(type) {
      this.scanning = true;
      dqApi.scan({ scanType: type }).then(r => {
        const s = r.data || {};
        this.$message.success('扫描完成：命中 '+(s.issuesFound||0)+' 条，自动闭环 '+(s.issuesClosed||0)+' 条，执行规则 '+(s.rulesRan||0)+' 条，失败 '+(s.rulesFailed||0)+' 条');
        this.page = 1;
        this.loadAll();
      }).catch(e => { this.$message.error('扫描失败：'+(e.message||'未知错误')); }).finally(()=>{ this.scanning=false; });
    },
    drillDomain(row) {
      // 从健康总览按业务域下钻：清空默认 OPEN 筛选，展示该域历史全量
      // （PROFIT 域 146 条多为已闭环 RESOLVED，若沿用默认 OPEN 会查不到，看似"显示146点进去没数据"）。
      this.q.domainCode = row.domain_code;
      this.q.issueStatus = '';
      this.q.severity = '';
      this.page = 1;
      this.activeTab = 'issues';
      this.loadIssues();
    },
    drillSeverity(row) {
      // 从健康总览下钻：按级别查看。清空默认 OPEN 筛选，展示该级别历史全量
      // （P0 的 146 条多为已闭环 RESOLVED，若沿用默认 OPEN 会空白，看似与总览矛盾）。
      this.q.severity = row.severity;
      this.q.issueStatus = '';
      this.q.domainCode = '';
      this.page = 1;
      this.activeTab = 'issues';
      this.loadIssues();
    },
    domainRuleCount(domain) {
      return (this.rules || []).filter(r => (r.domainCode || r.domain_code) === domain && Number(r.enabled) === 1).length;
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
    // ===== 展示统一为 ASIN：不展示 SKU/FNSKU（X00），无对应 ASIN 则留空提示缺失 =====
    displayAsin(row) {
      if (!row) return '-';
      const asin = String(row.asin || '').trim();
      return asin || '-';
    },
    // 问题标题里后端常拼入 FNSKU（如"… · X002C7STJT"），展示层统一替换为 ASIN，不裸展示 FNSKU。
    displayIssueTitle(row) {
      if (!row) return '';
      let title = String(row.issueTitle || '');
      const asin = String(row.asin || '').trim();
      // 去掉标题末尾的 FNSKU/SKU 标识后缀（· 后的 X00… / B0… / 纯 SKU）
      title = title.replace(/\s*[·•]\s*(X0[0-9A-Za-z]{6,}|B0[0-9A-Za-z]{6,})$/i, '');
      // 用真实 ASIN 追加，保持"问题 · 标识"的可读结构
      if (/^B0/i.test(asin)) title = title + ' · ' + asin;
      return title;
    },
    // ===== 问题数据定位：点击 ASIN 跳商品分析页按 ASIN 定位 =====
    // 仅真实 ASIN 可定位（B0 开头）；无 ASIN（如缺映射的历史问题）不跳转，避免跳过去查无结果。
    locatableSku(row) {
      const asin = String((row && row.asin) || '').trim();
      return /^B0/i.test(asin);
    },
    locateSku(row) {
      if (!this.locatableSku(row)) return;
      const asin = String(row.asin).trim();
      this.$router.push({
        path: '/amazon/listing/analysis',
        query: { title: '商品分析', path: '/amazon/listing/analysis', ftype: 'asin', sku: asin }
      });
    },
    openRepair(row) {
      // 已做补录闭环的规则直接打开补录抽屉（写真实源表+审计留痕），
      // 不再弹第一阶段的“仅记录与跳转”提示；不支持补录的走既有入口直达该 SKU。
      if (this.repairSupported(row.ruleCode)) {
        this.openRepairDrawer(row);
        return;
      }
      // C 类：系统计算值，页面无手填入口。先弹出「具体修复方案」，让用户明确去哪/做什么/怎么消除，
      // 不再跳过去干瞪眼；用户点「前往」才跳转（跳过去仍按 SKU 定位）。
      if (this.repairGuides[row.ruleCode]) {
        this.guideRow = row;
        this.guide = Object.assign({}, this.repairGuides[row.ruleCode]);
        this.guideVisible = true;
        return;
      }
      // 路由取值优先级：issue 自带 repair_route(后端 Mapper 已修为会写库) > 前端兜底映射表。
      // 兜底表按规则码给出生产在册真实路径，覆盖历史存量 issue(repair_route 为 NULL)与
      // 任何漏写场景，杜绝"该类型暂不支持首页补录"把用户卡死、不知道去哪补录的问题。
      const route = row.repairRoute || this.repairRouteFallback[row.ruleCode];
      if (!route) {
        this.$message.warning('该类型暂未配置补录入口，请联系管理员补充规则 ' + row.ruleCode);
        return;
      }
      this.gotoRoute(route, row);
    },
    // 携带问题对象定位参数跳转：目标页 mounted 读取后预填查询框并自动查询，
    // 用户跳转后直接看到该 SKU，不再需要自己在整站列表里找。
    gotoRoute(route, row) {
      const query = {};
      const sku = String((row && (row.objectId || row.sku)) || '').trim();
      const asin = String((row && row.asin) || '').trim();
      const marketplace = String((row && row.marketplace) || '').trim();
      if (sku && !/^B0/i.test(sku)) query.sku = sku;
      else if (asin) query.sku = asin;
      if (asin) query.asin = asin;
      if (marketplace) query.marketplaceid = marketplace;
      if (this.guide && this.guide.tab) query.tab = this.guide.tab;
      this.guideVisible = false;
      this.$router.push({
        path: route,
        query: Object.assign({ title: this.displayIssueTitle(row) }, query)
      });
    },
    gotoGuideRoute() {
      if (!this.guideRow) return;
      const route = this.guide.route || (this.guideRow.repairRoute || this.repairRouteFallback[this.guideRow.ruleCode]);
      if (route) this.gotoRoute(route, this.guideRow);
    },
    changeStatus(row, status) {
      dqApi.updateStatus(row.issueKey || row.issue_key, status, row.assignedUserId).then(()=>{
        this.$message.success('状态已更新为 '+status);
        this.loadAll();
      }).catch(e => this.$message.error(e.message||'更新失败'));
    },
    // ===== 补录闭环 =====
    repairSupported(ruleCode) {
      if (this.repairCapCache[ruleCode] != null) return this.repairCapCache[ruleCode];
      // 首页可直接补录的规则（真实源表 + 审计 + 自动关单）：
      // 原有4条 + B类三条(季节权重缺失/经营目标缺失/上架日期缺失)。
      return ['SEASON_WEIGHT_RANGE','SEASON_WEIGHT_MISSING','PROFIT_COST_MISSING',
              'PRODUCT_KEY_MISSING','PRODUCT_OPEN_DATE_MISSING','STRATEGY_GOAL_MISSING',
              'AD_REPORT_STALE'].indexOf(ruleCode) >= 0;
    },
    startRepairLoop() {
      if (!this.repairableIssues.length) return;
      // 固化本次补录队列，避免提交后 loadAll 刷新导致索引漂移
      this.repairLoopList = this.repairableIssues.slice();
      this.repairIndex = 0;
      this.openRepairDrawer(this.repairLoopList[0], 0);
    },
    openRepairDrawer(row, forceIndex) {
      const list = this.repairableIssues;
      if (!this.repairLoopList.length) this.repairLoopList = list.slice();
      let idx = (forceIndex != null) ? forceIndex
              : list.findIndex(r => (r.issueKey||r.issue_key) === (row.issueKey||row.issue_key));
      if (idx < 0) idx = 0;
      this.repairIndex = idx;
      this.repairCurrent = row;
      this.repairResult = null;
      this.repairLogs = [];
      this.repairForm = {};
      this.repairPreviewData = null;
      this.repairVisible = true;
      this.loadRepairCap(row);
      this.loadRepairPreview(row);
    },
    loadRepairPreview(row) {
      const previewRules = ['PRODUCT_KEY_MISSING','PRODUCT_OPEN_DATE_MISSING','STRATEGY_GOAL_MISSING','SEASON_WEIGHT_MISSING','PROFIT_COST_MISSING'];
      if (previewRules.indexOf(row.ruleCode) < 0) { this.repairPreviewData = null; return; }
      this.repairPreviewLoading = true;
      const key = row.issueKey || row.issue_key;
      dqApi.repairPreview(key).then(r => {
        this.repairPreviewData = r.data || {};
      }).catch(() => {
        this.repairPreviewData = { reason: '读取商品主档失败，请稍后重试或走既有修复入口' };
      }).finally(() => { this.repairPreviewLoading = false; });
    },
    loadRepairCap(row) {
      const rule = row.ruleCode;
      if (this.repairCapCache[rule] != null) {
        // 缓存里只存 supported 布尔，能力详情仍拉取
      }
      dqApi.repairCapability(rule).then(r => {
        const cap = r.data || {};
        this.repairCap = cap;
        this.repairCapCache[rule] = !!cap.supported;
      }).catch(()=>{ this.repairCap = { supported:false, mode:'REDIRECT' }; });
      dqApi.repairLog(row.issueKey || row.issue_key).then(r => { this.repairLogs = r.data || []; }).catch(()=>{});
    },
    submitRepair() {
      if (!this.repairCurrent) return;
      const key = this.repairCurrent.issueKey || this.repairCurrent.issue_key;
      // 清理空值（el-input-number 空为 null，后端白名单已过滤，这里再过滤一次）
      const values = {};
      Object.keys(this.repairForm || {}).forEach(k => {
        const v = this.repairForm[k];
        if (v !== null && v !== undefined && v !== '') values[k] = v;
      });
      // 商品主数据补录：ASIN/站点由 API/主档真实带出，用户无需手填，自动采用预检真实值；
      // 仅当用户确实手填了才用输入值覆盖（主档该字段真缺的场景）。
      if (this.repairCurrent.ruleCode === 'PRODUCT_KEY_MISSING' && this.repairPreviewData && !this.repairPreviewData.reason) {
        const ex = this.repairPreviewData.existing || {};
        if (ex.asin && !values.asin) values.asin = ex.asin;
        if (ex.marketplaceid && !values.marketplaceid) values.marketplaceid = ex.marketplaceid;
      }
      this.repairSubmitting = true;
      this.repairResult = null;
      dqApi.repair(key, values, this.repairOperator).then(r => {
        this.repairResult = r.data || {};
        if (this.repairResult.ok) {
          this.$message.success('补录成功');
          this.loadAll();
        } else {
          this.$message.error(this.repairResult.reason || '补录失败');
        }
        return dqApi.repairLog(key);
      }).then(r => { this.repairLogs = r.data || []; }).catch(e => {
        this.$message.error((e && e.message) || '补录失败');
      }).finally(()=>{ this.repairSubmitting = false; });
    },
    nextRepair() {
      const list = this.repairLoopList;
      if (this.repairIndex < list.length - 1) {
        this.repairIndex += 1;
        this.openRepairDrawer(list[this.repairIndex], this.repairIndex);
      } else {
        this.$message.success('已补完本轮待处理问题');
        this.repairVisible = false;
      }
    },
    prevRepair() {
      const list = this.repairLoopList;
      if (this.repairIndex > 0) {
        this.repairIndex -= 1;
        this.openRepairDrawer(list[this.repairIndex], this.repairIndex);
      }
    },
    onRepairClose(done) {
      this.repairVisible = false;
      if (typeof done === 'function') done();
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
/* Phase0 体检状态条 */
.dq-statusbar { display:flex; align-items:center; flex-wrap:wrap; gap:6px; padding:8px 12px; margin-bottom:12px;
  border-radius:4px; font-size:12px; border:1px solid #e4e7ed; background:#f5f7fa; color:#606266; }
.dq-status-ok { border-color:#c2e7b0; background:#f0f9eb; color:#529b2e; }
.dq-status-warn { border-color:#f3d19e; background:#fdf6ec; color:#b88230; }
.dq-status-bad { border-color:#fab6b6; background:#fef0f0; color:#c45656; }
.dq-status-dot { width:8px; height:8px; border-radius:50%; background:currentColor; display:inline-block; }
.dq-status-sep { color:#dcdfe6; }
.dq-status-err { color:#f56c6c; }
.dq-card-uncovered { opacity:.75; background:#fafafa; }
.dq-uncovered { font-size:18px !important; color:#909399 !important; }
.dq-sku-link { padding:0; height:auto; font-weight:600; }
.dq-sku-link:hover { text-decoration:underline; }
.ev-meta p { margin:6px 0; font-size:13px; }
</style>
