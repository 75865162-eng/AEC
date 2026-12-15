<template>
  <div class="wbv">
    <h3 id="workbook" class="tab-scroll">商品详情工作簿</h3>
    <div class="wbv-tip">以下内容来自产品主档「商品详情工作簿」，为编辑页所填内容的只读展示；未填写的区域显示为空，不补造数据。</div>

    <!-- 区域1：利润试算 -->
    <div class="wbv-card">
      <h4>区域 1：利润试算</h4>
      <div class="wbv-scroll">
        <table class="wbv-tbl">
          <thead><tr><th v-for="h in pricingHeaders" :key="h">{{ h }}</th></tr></thead>
          <tbody>
            <tr v-for="(row,i) in wb.pricingRows" :key="'p'+i">
              <td v-for="(f,j) in pricingFields" :key="j" :class="f==='@profit'||f==='@profitRate'?'wbv-danger':''">{{ cell(row, f) }}</td>
            </tr>
            <tr v-if="!wb.pricingRows.length"><td :colspan="pricingFields.length" class="wbv-empty">暂无数据</td></tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 区域2：竞品分析 -->
    <div class="wbv-card">
      <h4>区域 2：竞品分析</h4>
      <div class="wbv-scroll">
        <table class="wbv-tbl">
          <thead><tr><th v-for="h in competitorHeaders" :key="h">{{ h }}</th></tr></thead>
          <tbody>
            <tr v-for="(row,i) in wb.competitors" :key="'c'+i">
              <td v-for="f in competitorFields" :key="f">{{ cell(row, f) }}</td>
            </tr>
            <tr v-if="!wb.competitors.length"><td :colspan="competitorFields.length" class="wbv-empty">暂无数据</td></tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 区域3：供应商报价 -->
    <div class="wbv-card">
      <h4>区域 3：供应商报价</h4>
      <div class="wbv-scroll">
        <table class="wbv-tbl">
          <thead><tr><th v-for="h in supplierHeaders" :key="h">{{ h }}</th></tr></thead>
          <tbody>
            <tr v-for="(row,i) in wb.suppliers" :key="'s'+i">
              <td v-for="f in supplierFields" :key="f">{{ cell(row, f) }}</td>
            </tr>
            <tr v-if="!wb.suppliers.length"><td :colspan="supplierFields.length" class="wbv-empty">暂无数据</td></tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 区域4：产品改进点（含淡旺季） -->
    <div class="wbv-card">
      <h4>区域 4：产品改进点</h4>
      <el-descriptions :column="2" size="small" border>
        <el-descriptions-item v-for="m in improvementMeta" :key="m.f" :label="m.label">{{ val(wb.improvement[m.f]) }}</el-descriptions-item>
      </el-descriptions>
      <div class="wbv-weight-meta" v-if="weightSource || weightReason">
        <el-tag size="small" :type="weightSource==='MANUAL'?'warning':weightSource==='AGENT_PROPOSAL'?'success':'info'" effect="plain">
          来源：{{ sourceLabel(weightSource) }}
        </el-tag>
        <el-tag size="small" v-if="weightConfidence" effect="plain">置信：{{ weightConfidence }}</el-tag>
        <span class="wbv-weight-reason" v-if="weightReason">{{ weightReason }}</span>
      </div>
      <div class="wbv-season">
        <span class="wbv-subtitle">旺季月份权重</span>
        <div class="wbv-scroll">
          <table class="wbv-tbl wbv-weight">
            <thead><tr><th v-for="m in 12" :key="m">{{ m }}月</th></tr></thead>
            <tbody><tr><td v-for="(w,mi) in monthWeights" :key="mi" :class="w>10?'wbv-cell-sel':''">{{ w }}</td></tr></tbody>
          </table>
        </div>
        <!-- 柱状图容器常驻（v-show 而非 v-if），避免容器重建导致 echarts 初始化拿不到宽高、偶发只显示表格没有图 -->
        <div v-show="monthWeights.length" ref="seasonChartEl" class="wbv-season-chart"></div>
      </div>
      <div class="wbv-scroll wbv-mt">
        <table class="wbv-tbl">
          <thead><tr><th v-for="h in improvementHeaders" :key="h">{{ h }}</th></tr></thead>
          <tbody>
            <tr v-for="(row,i) in wb.improvement.rows" :key="'ir'+i">
              <td v-for="f in improvementFields" :key="f">{{ cell(row, f) }}</td>
            </tr>
            <tr v-if="!wb.improvement.rows.length"><td :colspan="improvementFields.length" class="wbv-empty">暂无数据</td></tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 区域5：关键词 -->
    <div class="wbv-card">
      <h4>区域 5：关键词</h4>
      <div class="wbv-scroll">
        <table class="wbv-tbl">
          <thead><tr><th v-for="h in keywordHeaders" :key="h">{{ h }}</th></tr></thead>
          <tbody>
            <tr v-for="(row,i) in wb.keywords" :key="'k'+i">
              <td v-for="f in keywordFields" :key="f">{{ cell(row, f) }}</td>
            </tr>
            <tr v-if="!wb.keywords.length"><td :colspan="keywordFields.length" class="wbv-empty">暂无数据</td></tr>
          </tbody>
        </table>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, onMounted, onBeforeUnmount, nextTick, watch } from 'vue'
import * as echarts from 'echarts'
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi'

// 与编辑页 workbook-detail.vue 保持同一套字段定义，确保只读展示与编辑内容一一对应
const pricingHeaders = ['品名','长(cm)','宽(cm)','高(cm)','实际重(kg)','材积重(kg)','建议售价($)','采购成本(¥)','FBA配送费($)','海运单价(¥)','海运头程(¥)','汇率','海运毛利润($)','海运毛利润率']
// @ 开头为计算列，单元格渲染时走 calc()
const pricingFields = ['name','lengthCm','widthCm','heightCm','actualWeightKg','@volumeWeight','suggestedPrice','purchaseCost','fbaFee','oceanFreightUnitPrice','@oceanFreight','exchangeRate','@profit','@profitRate']
const competitorHeaders = ['竞品类型','ASIN','近30天销量','变体数量','变体类型','热销变体规格','热销变体价格($)','FBA费用($)','近3个月价格变动备注','评论数','评分','差评点1','差评点2','差评点3','差评点4','差评点5','竞品包装尺寸','备注']
const competitorFields = ['type','asin','sales30Days','variantCount','variantType','hotVariantSpec','hotVariantPrice','fbaFee','priceChangeNote','reviewCount','rating','negativePoint1','negativePoint2','negativePoint3','negativePoint4','negativePoint5','packageSize','note']
const supplierHeaders = ['供应商产品链接','厂家名称','配置','起订量','交期','国内物流费','相关认证','专利国家','产品包装方式','报价(20套)','报价(100-500套)','开票信息','备注']
const supplierFields = ['productUrl','factoryName','configuration','moq','leadTime','domesticFreightIncluded','certifications','patentCountry','packagingMethod','cost100','cost300','taxPoint','invoiceRegion']
const improvementMeta = [
  { f:'audience', label:'使用人群' }, { f:'scenario', label:'主要适用场景' },
  { f:'targetSales', label:'目标销量' }, { f:'peakSales', label:'头部旺季平均销量' },
  { f:'offSeasonSales', label:'头部淡季平均销量' }
]
const improvementHeaders = ['差评','数量','材质改进','尺寸改进','功能改进','外观（款式）','配件（搭配）','包装改进','说明书','文案/主图附图建议','备注']
const improvementFields = ['painPoint','count','material','size','functionImprovement','appearance','accessories','packaging','manual','imageCopySuggestion','remark']
const keywordHeaders = ['关键词','CPC','月搜索量','ABA周排名']
const keywordFields = ['keyword','cpc','monthlySearches','abaRank']

const props = defineProps({ raw: { type: [String, Object], default: null }, sku: { type: String, default: '' } })

// 淡旺季权重来源（补货唯一事实源）：只读展示 source/confidence/reason
const weightSource = ref('')
const weightConfidence = ref('')
const weightReason = ref('')
function sourceLabel(s) {
  return ({ MANUAL: '人工锁定', AGENT_PROPOSAL: 'AI 提案', SYSTEM: '系统默认' })[s] || s || '未知'
}
function loadWeightMeta() {
  if (!props.sku) return
  p1StrategyApi.queryWeight(props.sku).then(res => {
    const w = res && res.data
    if (!w) return
    weightSource.value = w.source || ''
    weightConfidence.value = w.confidence || ''
    weightReason.value = w.reason || ''
  }).catch(() => {})
}

const wb = computed(() => {
  let d = props.raw
  if (typeof d === 'string') { try { d = JSON.parse(d) } catch (e) { d = null } }
  if (!d || typeof d !== 'object') d = {}
  return {
    pricingRows: Array.isArray(d.pricingRows) ? d.pricingRows : [],
    competitors: Array.isArray(d.competitors) ? d.competitors : [],
    suppliers: Array.isArray(d.suppliers) ? d.suppliers : [],
    keywords: Array.isArray(d.keywords) ? d.keywords : [],
    // improvement 可能是空模板(缺 rows)或缺字段,必须补 rows:[] 兜底,
    // 否则模板里 wb.improvement.rows.length 读 undefined.length 抛错,导致整个工作簿(区域1-5)不渲染
    improvement: Object.assign({ rows: [] }, (d.improvement && typeof d.improvement === 'object') ? d.improvement : {})
  }
})

// 12个月权重：非数字按中性10处理，长度不足补10，仅取前12项；无权重数组时返回空（不补造柱状图）
const monthWeights = computed(() => {
  const arr = wb.value.improvement.peakSeasonWeights
  if (!Array.isArray(arr) || !arr.length) return []
  const out = []
  for (let i = 0; i < 12; i++) {
    const v = Number(arr[i])
    out.push(isFinite(v) ? v : 10)
  }
  return out
})

function val(v) { return (v === null || v === undefined || v === '') ? '-' : String(v) }
function cell(row, f) {
  if (f === '@volumeWeight' || f === '@oceanFreight' || f === '@profit' || f === '@profitRate') {
    const r = calc(row)
    const map = { '@volumeWeight': fmt(r.volumeWeightKg), '@oceanFreight': fmt(r.oceanFreight), '@profit': fmt(r.profit), '@profitRate': pct(r.profitRate) }
    return map[f] || '-'
  }
  return val(row ? row[f] : null)
}

// 移植自编辑页 calc()，公式保持一致；缺关键输入返回 null，保持 NEEDS_DATA，不补零伪造利润
function calc(row) {
  if (!row || typeof row !== 'object') row = {}
  const num = v => (typeof v === 'number' && isFinite(v)) ? v : null
  const L = num(row.lengthCm), W = num(row.widthCm), H = num(row.heightCm), AW = num(row.actualWeightKg)
  const SP = num(row.suggestedPrice), PC = num(row.purchaseCost), OF = num(row.oceanFreightUnitPrice), EX = num(row.exchangeRate)
  const fba = num(row.fbaFee)
  const r = { volumeWeightKg: null, oceanFreight: null, profit: null, profitRate: null }
  if ([L,W,H,AW,SP,PC,OF,EX,fba].some(v => v == null) || EX === 0) return r
  const vol = L*W*H/6000
  const lin = L/2.54, win = W/2.54, hin = H/2.54
  const actualLb = AW*2.2, volLbFromCm = vol*2.2
  const ocean = (Math.max(actualLb, volLbFromCm)/2.2)*OF
  const commission = SP*0.15
  const fuel = fba*0.035
  const storage = lin*win*hin*0.000578*0.87
  const breakEven = (PC+ocean)/EX + commission + fba + fuel + storage
  const profit = SP-breakEven
  r.volumeWeightKg = Number(vol.toPrecision(4))
  r.oceanFreight = ocean
  r.profit = profit
  r.profitRate = SP ? profit/SP : 0
  return r
}
function fmt(v) { return (v == null || !isFinite(v)) ? '-' : (Math.round(v*100)/100).toString() }
function pct(v) { return (v == null || !isFinite(v)) ? '-' : (v*100).toFixed(1)+'%' }

// ---- 旺季月份权重柱状图：容器常驻 + 数据/尺寸变化重绘，修复"只有表格没有图"的偶发问题 ----
const seasonChartEl = ref(null)
let seasonChart = null
let chartObserver = null

function renderSeasonChart() {
  const el = seasonChartEl.value
  if (!el) return
  const weights = monthWeights.value
  if (!weights.length) return
  if (!el.clientWidth) return // 容器尚未布局，等 ResizeObserver 触发
  if (!seasonChart) seasonChart = echarts.init(el)
  seasonChart.setOption({
    animationDuration: 300,
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    grid: { left: 40, right: 12, top: 18, bottom: 24 },
    xAxis: { type: 'category', data: weights.map((_, i) => (i + 1) + '月'), axisLabel: { fontSize: 10 } },
    yAxis: { type: 'value', min: 0, max: 100, splitLine: { lineStyle: { type: 'dashed' } } },
    series: [{
      name: '月份权重',
      type: 'bar',
      barMaxWidth: 24,
      data: weights.map(w => ({ value: w, itemStyle: { color: w > 10 ? '#ff8c1a' : '#c9c9c9', borderRadius: [3, 3, 0, 0] } })),
      label: { show: true, position: 'top', fontSize: 10 }
    }]
  }, true)
  seasonChart.resize()
}

onMounted(() => {
  loadWeightMeta()
  nextTick(renderSeasonChart)
  if (seasonChartEl.value && typeof ResizeObserver !== 'undefined') {
    chartObserver = new ResizeObserver(() => { if (seasonChart) seasonChart.resize(); else renderSeasonChart() })
    chartObserver.observe(seasonChartEl.value)
  }
})
watch(monthWeights, () => nextTick(renderSeasonChart), { deep: true })
onBeforeUnmount(() => {
  if (chartObserver) { chartObserver.disconnect(); chartObserver = null }
  if (seasonChart) { seasonChart.dispose(); seasonChart = null }
})
</script>

<style scoped>
.wbv{ padding:0 0 8px; }
.wbv-tip{ font-size:12px; color:var(--el-text-color-secondary); margin-bottom:12px; }
.wbv-card{ border:1px solid var(--el-border-color); border-radius:6px; padding:12px 14px; margin-bottom:14px; background:var(--el-bg-color); }
.wbv-card h4{ margin:0 0 10px; font-size:14px; font-weight:700; }
.wbv-scroll{ overflow:auto; }
.wbv-tbl{ border-collapse:collapse; width:100%; font-size:12px; }
.wbv-tbl th,.wbv-tbl td{ border:1px solid var(--el-border-color-lighter); padding:5px 6px; vertical-align:top; white-space:nowrap; }
.wbv-tbl th{ background:var(--el-fill-color-light); font-weight:700; text-align:center; }
.wbv-danger{ color:#d03050 !important; }
.wbv-empty{ text-align:center; color:var(--el-text-color-placeholder); padding:10px !important; }
.wbv-season{ margin-top:12px; }
.wbv-subtitle{ font-size:13px; font-weight:600; display:block; margin-bottom:6px; }
.wbv-weight-meta{ display:flex; align-items:center; gap:8px; flex-wrap:wrap; margin-bottom:8px; }
.wbv-weight-reason{ font-size:12px; color:var(--el-text-color-secondary); }
.wbv-weight td{ text-align:center; }
.wbv-cell-sel{ background:#fdf0e3; color:#d03050; font-weight:700; }
.wbv-season-chart{ width:100%; height:180px; margin-top:10px; }
.wbv-mt{ margin-top:12px; }
</style>
