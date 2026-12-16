<template>
  <div class="wb-detail">
    <!-- ===================== 区域1：利润试算 ===================== -->
    <div class="wb-card">
      <div class="wb-card-head">
        <h3 id="profit" class="tab-scroll wb-title">区域 1：利润试算</h3>
        <div class="wb-head-actions">
          <el-button size="small" @click="showCalcTip">FBA费用测算</el-button>
          <el-button size="small" :icon="Plus" title="增加试算行" @click="addPricing" />
          <el-button size="small" :icon="Minus" title="删除最后一行" :disabled="wb.pricingRows.length<=1" @click="removePricing" />
        </div>
      </div>
      <div class="wb-table-scroll">
        <table class="wb-table">
          <thead>
            <tr>
              <th class="wb-w-name">品名</th>
              <th>长<br><span class="wb-unit" @click="lengthUnit=lengthUnit==='cm'?'in':'cm'">{{ lengthUnit }}</span></th>
              <th>宽<br><span class="wb-unit" @click="lengthUnit=lengthUnit==='cm'?'in':'cm'">{{ lengthUnit }}</span></th>
              <th>高<br><span class="wb-unit" @click="lengthUnit=lengthUnit==='cm'?'in':'cm'">{{ lengthUnit }}</span></th>
              <th>实际重<br><span class="wb-unit" @click="weightUnit=weightUnit==='kg'?'lb':'kg'">{{ weightUnit }}</span></th>
              <th>材积重<br>kg</th>
              <th class="wb-danger">建议售价<br>(USD)</th>
              <th class="wb-danger">采购成本<br>(RMB)</th>
              <th>FBA配送费<br>(USD)</th>
              <th>海运单价<br>(RMB)</th>
              <th>海运头程<br>(RMB)</th>
              <th>汇率</th>
              <th class="wb-danger">海运毛利润<br>(USD)</th>
              <th class="wb-danger">海运毛利润率</th>
              <th class="wb-w-act"></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row,i) in wb.pricingRows" :key="'p'+i">
              <td><el-input v-model="row.name" size="small" class="wb-in name" /></td>
              <td><el-input-number v-model="row.lengthCm" :controls="false" :precision="4" size="small" class="wb-in num" @change="v=>onDim(i,'lengthCm',v)" /></td>
              <td><el-input-number v-model="row.widthCm" :controls="false" :precision="4" size="small" class="wb-in num" @change="v=>onDim(i,'widthCm',v)" /></td>
              <td><el-input-number v-model="row.heightCm" :controls="false" :precision="4" size="small" class="wb-in num" @change="v=>onDim(i,'heightCm',v)" /></td>
              <td><el-input-number v-model="row.actualWeightKg" :controls="false" :precision="4" size="small" class="wb-in num" @change="v=>onWeight(i,v)" /></td>
              <td class="wb-metric">{{ fmt(calc(row).volumeWeightKg) }}</td>
              <td><el-input-number v-model="row.suggestedPrice" :controls="false" :precision="2" size="small" class="wb-in num" /></td>
              <td><el-input-number v-model="row.purchaseCost" :controls="false" :precision="4" size="small" class="wb-in num" /></td>
              <td><el-input-number v-model="row.fbaFee" :controls="false" :precision="2" size="small" class="wb-in num" /></td>
              <td><el-input-number v-model="row.oceanFreightUnitPrice" :controls="false" :precision="4" size="small" class="wb-in num" /></td>
              <td class="wb-metric">{{ fmt(calc(row).oceanFreight) }}</td>
              <td><el-input-number v-model="row.exchangeRate" :controls="false" :precision="4" size="small" class="wb-in num" /></td>
              <td class="wb-metric wb-danger">{{ fmt(calc(row).profit) }}</td>
              <td class="wb-metric wb-danger">{{ pct(calc(row).profitRate) }}</td>
              <td class="wb-w-act"><el-button size="small" link :icon="Copy" title="复制并新增" @click="copyPricing(i)" /></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="wb-tip">公式：材积重=长×宽×高÷6000；海运头程=max(实重,材积重)×海运单价；海运毛利润=售价−[(采购成本+海运头程)÷汇率+售价×15%+FBA费+FBA费×3.5%+月仓储费]，月仓储费=长(in)×宽(in)×高(in)×0.000578×0.87。</div>
    </div>

    <!-- ===================== 区域2：竞品分析 ===================== -->
    <div class="wb-card">
      <div class="wb-card-head">
        <h3 id="competitor" class="tab-scroll wb-title">区域 2：竞品分析</h3>
        <div class="wb-head-actions">
          <el-button size="small" :icon="Plus" title="增加竞品行" @click="addCompetitor" />
          <el-button size="small" :icon="Minus" title="删除最后一行" :disabled="wb.competitors.length<=1" @click="removeCompetitor" />
        </div>
      </div>
      <div class="wb-table-scroll">
        <table class="wb-table wb-table-comp">
          <thead>
            <tr>
              <th v-for="h in competitorHeaders" :key="h">{{ h }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row,i) in wb.competitors" :key="'c'+i">
              <td><el-select v-model="row.type" size="small" class="wb-in"><el-option v-for="t in competitorTypes" :key="t" :label="t" :value="t" /></el-select></td>
              <td><el-input v-model="row.asin" size="small" class="wb-in" /></td>
              <td v-for="f in competitorTextFields" :key="f"><el-input v-model="row[f]" size="small" class="wb-in" /></td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- ===================== 区域3：供应商报价 ===================== -->
    <div class="wb-card">
      <div class="wb-card-head">
        <h3 id="supplier" class="tab-scroll wb-title">区域 3：供应商报价</h3>
        <div class="wb-head-actions">
          <el-button size="small" :icon="Plus" title="增加供应商" @click="addSupplier" />
          <el-button size="small" :icon="Minus" title="删除最后一行" :disabled="wb.suppliers.length<=1" @click="removeSupplier" />
        </div>
      </div>
      <div class="wb-table-scroll">
        <table class="wb-table">
          <thead>
            <tr><th v-for="h in supplierHeaders" :key="h">{{ h }}</th></tr>
          </thead>
          <tbody>
            <tr v-for="(row,i) in wb.suppliers" :key="'s'+i">
              <td v-for="f in supplierFields" :key="f">
                <el-input-number v-if="f==='cost100'||f==='cost300'" v-model="row[f]" :controls="false" :precision="2" size="small" class="wb-in num" />
                <el-input v-else v-model="row[f]" size="small" class="wb-in" />
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- ===================== 区域4：产品改进点（含淡旺季） ===================== -->
    <div class="wb-card">
      <h3 id="improvement" class="tab-scroll wb-title">区域 4：产品改进点</h3>
      <div class="wb-field-grid">
        <div class="wb-field"><label>使用人群</label><el-input v-model="wb.improvement.audience" size="small" /></div>
        <div class="wb-field"><label>主要适用场景</label><el-input v-model="wb.improvement.scenario" size="small" /></div>
        <div class="wb-field"><label>目标销量</label><el-input v-model="wb.improvement.targetSales" size="small" /></div>
        <div class="wb-field"><label>头部旺季平均销量</label><el-input v-model="wb.improvement.peakSales" size="small" /></div>
        <div class="wb-field"><label>头部淡季平均销量</label><el-input v-model="wb.improvement.offSeasonSales" size="small" /></div>
      </div>

      <!-- 旺季月份权重矩阵 -->
      <div class="wb-season">
        <div class="wb-season-head">
          <span class="wb-subtitle">旺季月份</span>
          <el-button size="small" link @click="clearWeights">清除</el-button>
        </div>
        <div class="wb-table-scroll">
          <table class="wb-matrix">
            <tbody>
              <tr v-for="lv in weightLevels" :key="lv">
                <td class="wb-matrix-axis">{{ lv }}</td>
                <td v-for="(w,mi) in wb.improvement.peakSeasonWeights" :key="mi"
                    :class="w>=lv ? (isTopCell(w,lv)?'wb-cell-sel':'wb-cell-on') : 'wb-cell-off'"
                    @click="wb.improvement.peakSeasonWeights[mi]=lv; weightsDirty=true">
                  {{ isTopCell(w,lv) ? w : '' }}
                </td>
              </tr>
              <tr>
                <td class="wb-matrix-axis">权重</td>
                <td v-for="m in 12" :key="'m'+m" class="wb-matrix-month">{{ m }}月</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <!-- 淡旺季推理依据（AI 提案完整 reason/confidence/source，来源自工作簿 seasonEvidence，随产品保存） -->
      <div class="wb-season wb-evidence">
        <div class="wb-season-head">
          <span class="wb-subtitle">淡旺季推理依据 / 数据来源</span>
          <el-button size="small" link @click="clearEvidence">清除</el-button>
        </div>
        <div class="wb-evidence-grid">
          <div class="wb-field"><label>置信度</label>
            <el-select v-model="wb.improvement.seasonEvidence.confidence" size="small" style="width:130px" clearable placeholder="HIGH/MEDIUM/LOW">
              <el-option label="HIGH" value="HIGH" />
              <el-option label="MEDIUM" value="MEDIUM" />
              <el-option label="LOW" value="LOW" />
            </el-select>
          </div>
          <div class="wb-field"><label>来源</label>
            <el-input v-model="wb.improvement.seasonEvidence.source" size="small" placeholder="数据来源 URL / 类目" style="width:360px" />
          </div>
        </div>
        <div class="wb-evidence-reason">
          <label>推理依据</label>
          <el-input v-model="wb.improvement.seasonEvidence.reason" type="textarea" :rows="4" size="small" placeholder="淡旺季判断依据、峰值月、峰谷倍数、真实检索数据等" />
        </div>
        <div v-if="wb.improvement.seasonEvidence.calcTime" class="wb-tip">计算时间：{{ wb.improvement.seasonEvidence.calcTime }}</div>
      </div>

      <!-- 改进点表格 -->
      <div class="wb-table-scroll wb-mt">
        <table class="wb-table">
          <thead><tr><th v-for="h in improvementHeaders" :key="h">{{ h }}</th></tr></thead>
          <tbody>
            <tr v-for="(row,i) in wb.improvement.rows" :key="'ir'+i">
              <td v-for="f in improvementFields" :key="f"><el-input v-model="row[f]" size="small" class="wb-in" /></td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- ===================== 区域5：关键词 ===================== -->
    <div class="wb-card">
      <div class="wb-card-head">
        <h3 id="keyword" class="tab-scroll wb-title">区域 5：关键词</h3>
        <el-button size="small" @click="openBulkKeyword">批量输入关键词</el-button>
      </div>
      <div class="wb-table-scroll">
        <table class="wb-table">
          <thead><tr><th>关键词</th><th>CPC</th><th>月搜索量</th><th>ABA周排名</th></tr></thead>
          <tbody>
            <tr v-for="(row,i) in wb.keywords" :key="'k'+i">
              <td><el-input v-model="row.keyword" size="small" class="wb-in" /></td>
              <td><el-input-number v-model="row.cpc" :controls="false" :precision="4" size="small" class="wb-in num" /></td>
              <td><el-input-number v-model="row.monthlySearches" :controls="false" size="small" class="wb-in num" /></td>
              <td><el-input-number v-model="row.abaRank" :controls="false" size="small" class="wb-in num" /></td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 批量关键词弹窗 -->
    <el-dialog v-model="bulkKwVisible" title="批量输入关键词" width="520px">
      <el-input v-model="bulkKwText" type="textarea" :rows="10" placeholder="每行一个关键词，可用逗号/Tab分隔 CPC、月搜索量、ABA周排名" />
      <template #footer>
        <el-button @click="bulkKwVisible=false">取消</el-button>
        <el-button type="primary" @click="applyBulkKeyword">导入</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { reactive, ref, watch, toRefs, computed } from 'vue'
import { Plus, Minus, Copy } from '@icon-park/vue-next'
import { ElMessage } from 'element-plus'
import p1StrategyApi from '@/api/amazon/profit/p1StrategyApi'

const props = defineProps({ dataForms: Object })

// ===== 统一事实源：区域4淡旺季矩阵读写 product_seasonality_weights（补货引擎真正消费的表）=====
// 载入：打开编辑页时按 SKU 读权重表，有权重则覆盖矩阵显示；无记录则保留工作簿原值（不臆造）。
// 回写：仅当用户显式改动过矩阵（weightsDirty=true）才写回权重表，避免默认全10污染补货。
const weightsDirty = ref(false)
const weightSource = ref('')       // MANUAL / AGENT_PROPOSAL / SYSTEM
const weightReason = ref('')
function loadWeightsFromServer() {
  const sku = props.dataForms && (props.dataForms.sku || (props.dataForms.material && props.dataForms.material.sku))
  if (!sku) return
  p1StrategyApi.queryWeight(sku).then(res => {
    // 后端 /weight 返回 ProductSeasonalityWeights 对象（含 w1~w12、source、reason），不是数组。
    const w = res && res.data
    const im = props.dataForms.workbookDetail && props.dataForms.workbookDetail.improvement
    // 统一口径：有权重用权重表值（NULL=中性100不放大）；无记录用中性100覆盖，
    // 避免工作簿默认全10被误当成"全年淡季"污染补货。读取失败才保留原值。
    if (!w || typeof w !== 'object') {
      if (im) im.peakSeasonWeights = Array(12).fill(100)
      return
    }
    // 从对象取 w1~w12（兼容历史数组返回），NULL 月份按中性100
    let arr
    if (Array.isArray(w)) {
      arr = w.slice(0, 12).map(v => v == null ? 100 : v)
    } else {
      arr = []
      for (let i = 1; i <= 12; i++) { const v = w['w' + i]; arr.push(v == null ? 100 : v) }
    }
    while (arr.length < 12) arr.push(100)
    if (im) im.peakSeasonWeights = arr
    weightSource.value = w.source || ''
    weightReason.value = w.reason || ''
    weightsDirty.value = false
  }).catch(() => { /* 读取失败不影响编辑 */ })
}
// 供编辑页保存产品后调用：仅 dirty 时才写回权重表
function syncWeightsToServer(sku, marketplaceid) {
  if (!weightsDirty.value || !sku) return Promise.resolve({ skipped: true })
  const wbDetail = props.dataForms && props.dataForms.workbookDetail
  const arr = wbDetail && wbDetail.improvement && wbDetail.improvement.peakSeasonWeights || []
  const w = { sku: sku, marketplaceid: marketplaceid || '', source: 'MANUAL',
    reason: '本地产品编辑页淡旺季矩阵人工调整' }
  const keys = ['w1','w2','w3','w4','w5','w6','w7','w8','w9','w10','w11','w12']
  keys.forEach((k, i) => { w[k] = arr[i] == null ? null : arr[i] })
  return p1StrategyApi.saveWeight(w).then(res => {
    weightsDirty.value = false
    weightSource.value = 'MANUAL'
    return res && res.data
  })
}
defineExpose({ syncWeightsToServer, loadWeightsFromServer })
// workbookDetail 挂在产品主档 baseforms 上，随 infostr 一起保存
const lengthUnit = ref('cm')
const weightUnit = ref('kg')
const showCalc = ref(false)
const bulkKwVisible = ref(false)
const bulkKwText = ref('')

const competitorHeaders = ['竞品类型','ASIN','近30天销量','变体数量','变体类型','热销变体规格','热销变体价格($)','FBA费用($)','近3个月价格变动备注','评论数','评分','差评点1','差评点2','差评点3','差评点4','差评点5','竞品包装尺寸','备注']
const competitorTypes = ['头部竞品','直接竞品','参考竞品']
const competitorTextFields = ['sales30Days','variantCount','variantType','hotVariantSpec','hotVariantPrice','fbaFee','priceChangeNote','reviewCount','rating','negativePoint1','negativePoint2','negativePoint3','negativePoint4','negativePoint5','packageSize','note']
const supplierHeaders = ['供应商产品链接','厂家名称','配置','起订量','交期','国内物流费','相关认证','专利国家','产品包装方式','报价(20套)','报价(100-500套)','开票信息','备注']
const supplierFields = ['productUrl','factoryName','configuration','moq','leadTime','domesticFreightIncluded','certifications','patentCountry','packagingMethod','cost100','cost300','taxPoint','invoiceRegion']
const improvementHeaders = ['差评','数量','材质改进','尺寸改进','功能改进','外观（款式）','配件（搭配）','包装改进','说明书','文案/主图附图建议','备注']
const improvementFields = ['painPoint','count','material','size','functionImprovement','appearance','accessories','packaging','manual','imageCopySuggestion','remark']
const weightLevels = [100,90,80,70,60,50,40,30,20,10]
// 该格是否为某月柱子的"顶端格"：权重达到本行刻度，且低于上一档刻度（即最高点亮行）。
// 顶端格才显示该月实际权重值（含非整十，如 65），避免非整十值所有行都不 === 导致顶部空白。
function isTopCell(w, lv){
  const v = Number(w)
  if (!isFinite(v)) return false
  const idx = weightLevels.indexOf(lv)
  const higher = idx > 0 ? weightLevels[idx-1] : Infinity // 上一档（更高的刻度）
  return v >= lv && v < higher
}

function emptyPricing(){ return { name:'', lengthCm:null, widthCm:null, heightCm:null, actualWeightKg:null, suggestedPrice:null, purchaseCost:null, oceanFreightUnitPrice:null, fbaFee:null, exchangeRate:6.7 } }
function emptyCompetitor(){ const r={type:'直接竞品',asin:''}; competitorTextFields.forEach(f=>r[f]=''); return r }
function emptySupplier(){ const r={}; supplierFields.forEach(f=>r[f]=(f==='cost100'||f==='cost300')?0:''); return r }
function emptyImprovementRow(){ const r={}; improvementFields.forEach(f=>r[f]=''); return r }
function emptyKeyword(){ return {keyword:'',cpc:null,monthlySearches:null,abaRank:null} }
function defaultWorkbook(){
  return {
    title:'', remark:'', remarkImages:[],
    pricingRows:[emptyPricing()],
    competitors:[emptyCompetitor()],
    suppliers:[emptySupplier()],
    improvement:{
      audience:'',scenario:'',painPoint1:'',painPoint2:'',painPoint3:'',
      material:'',size:'',functionImprovement:'',appearance:'',accessories:'',packaging:'',manual:'',imageCopySuggestion:'',certification:'',
      peakSales:'',offSeasonSales:'',targetSales:'',infringement:'',
      peakSeasonWeights:Array(12).fill(10),
      seasonEvidence:{ reason:'', confidence:'', source:'', calcTime:'' },
      rows:[emptyImprovementRow()]
    },
    keywords:[emptyKeyword()]
  }
}

// 规范化读入的 workbookDetail（容错：缺字段补默认，不破坏已有数据）
function normalize(raw){
  const d = defaultWorkbook()
  if(!raw || typeof raw!=='object') return d
  const out = { ...d, ...raw }
  out.pricingRows = Array.isArray(raw.pricingRows)&&raw.pricingRows.length ? raw.pricingRows.map(r=>({...emptyPricing(),...r})) : d.pricingRows
  out.competitors = Array.isArray(raw.competitors)&&raw.competitors.length ? raw.competitors.map(r=>({...emptyCompetitor(),...r})) : d.competitors
  out.suppliers = Array.isArray(raw.suppliers)&&raw.suppliers.length ? raw.suppliers.map(r=>({...emptySupplier(),...r})) : d.suppliers
  out.keywords = Array.isArray(raw.keywords)&&raw.keywords.length ? raw.keywords.map(r=>({...emptyKeyword(),...r})) : d.keywords
  const im = raw.improvement||{}
  out.improvement = { ...d.improvement, ...im }
  let w = Array.isArray(im.peakSeasonWeights)?im.peakSeasonWeights.slice(0,12):d.improvement.peakSeasonWeights
  w = w.map(v=>{ const n=Math.round(Number(v)||10); return Math.max(10,Math.min(100,n-(n%10||0))) })
  while(w.length<12) w.push(10)
  out.improvement.peakSeasonWeights = w
  // 淡旺季推理依据：兼容导入写入的 seasonEvidence（长文本），缺字段补默认
  const se = im.seasonEvidence && typeof im.seasonEvidence==='object' ? im.seasonEvidence : {}
  out.improvement.seasonEvidence = {
    reason: se.reason || '', confidence: se.confidence || '',
    source: se.source || '', calcTime: se.calcTime || ''
  }
  out.improvement.rows = Array.isArray(im.rows)&&im.rows.length ? im.rows.map(r=>({...emptyImprovementRow(),...r})) : d.improvement.rows
  return out
}

// 确保 dataForms.workbookDetail 存在且规范化（首次打开没有该字段）
function ensure(){
  let raw = props.dataForms.workbookDetail
  if(typeof raw==='string'){ try{ raw=JSON.parse(raw) }catch(e){ raw=null } }
  const n = normalize(raw)
  props.dataForms.workbookDetail = n
  // 返回响应式代理（不能直接返回 n 原始对象，否则模板内修改不触发计算列重绘）
  return props.dataForms.workbookDetail
}
// 打开页面即规范化一次；切产品(id变化)再规范化
ensure()
watch(()=>props.dataForms.id, ()=>{ ensure(); loadWeightsFromServer() })
// 首次载入：按 SKU 读权重表覆盖矩阵显示（补货事实源可见）
loadWeightsFromServer()
// wb 始终指向响应式代理对象（每次读取都取最新），避免 let 重引用不触发模板更新
const wb = computed(()=>props.dataForms.workbookDetail)

// ---- 单位切换：把显示值换算回 cm / kg 存储 ----
function onDim(i,field,v){
  if(v==null) return
  const factor = lengthUnit.value==='cm' ? 1 : 2.54
  wb.value.pricingRows[i][field] = Number((v*factor).toFixed(4))
}
function onWeight(i,v){
  if(v==null) return
  const factor = weightUnit.value==='kg' ? 1 : 0.45359237
  wb.value.pricingRows[i].actualWeightKg = Number((v*factor).toFixed(4))
}

// ---- 精确利润公式（移植自参考站 calculateExcelPricing）----
function calc(row){
  const num = v => (typeof v==='number'&&isFinite(v)) ? v : null
  const L=num(row.lengthCm),W=num(row.widthCm),H=num(row.heightCm),AW=num(row.actualWeightKg)
  const SP=num(row.suggestedPrice),PC=num(row.purchaseCost),OF=num(row.oceanFreightUnitPrice),EX=num(row.exchangeRate)
  const fba = num(row.fbaFee)
  const r={volumeWeightKg:null,oceanFreight:null,profit:null,profitRate:null}
  // 缺任一关键输入（含 FBA 费）则不测算，保持 NEEDS_DATA，绝不补零伪造利润
  if([L,W,H,AW,SP,PC,OF,EX,fba].some(v=>v==null)||EX===0) return r
  const vol = L*W*H/6000
  const lin=L/2.54, win=W/2.54, hin=H/2.54
  const actualLb=AW*2.2, volLbFromCm=vol*2.2, volLb=(lin*win*hin)/139
  const ocean = (Math.max(actualLb,volLbFromCm)/2.2)*OF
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
function fmt(v){ return (v==null||!isFinite(v)) ? '' : (Math.round(v*100)/100).toString() }
function pct(v){ return (v==null||!isFinite(v)) ? '' : (v*100).toFixed(1)+'%' }

// ---- 行增删复制 ----
function addPricing(){ wb.value.pricingRows.push(emptyPricing()) }
function removePricing(){ if(wb.value.pricingRows.length>1) wb.value.pricingRows.pop() }
function copyPricing(i){ wb.value.pricingRows.splice(i+1,0,{...wb.value.pricingRows[i]}) }
function addCompetitor(){ wb.value.competitors.push(emptyCompetitor()) }
function removeCompetitor(){ if(wb.value.competitors.length>1) wb.value.competitors.pop() }
function addSupplier(){ wb.value.suppliers.push(emptySupplier()) }
function removeSupplier(){ if(wb.value.suppliers.length>1) wb.value.suppliers.pop() }
function clearWeights(){ wb.value.improvement.peakSeasonWeights = Array(12).fill(10); weightsDirty.value = true }
function clearEvidence(){ wb.value.improvement.seasonEvidence = { reason:'', confidence:'', source:'', calcTime:'' } }
function showCalcTip(){ ElMessage.info('FBA配送费可手动填写；留空时不参与测算（不伪造数据）。如需精确费率请使用 FBA 费用测算工具。') }

function openBulkKeyword(){ bulkKwText.value = wb.value.keywords.map(k=>[k.keyword,k.cpc,k.monthlySearches,k.abaRank].filter(v=>v!=null&&v!=='').join('\t')).join('\n'); bulkKwVisible.value=true }
function applyBulkKeyword(){
  const rows = bulkKwText.value.split('\n').map(s=>s.trim()).filter(Boolean).map(line=>{
    const p = line.split(/[\t,，]/).map(s=>s.trim())
    return { keyword:p[0]||'', cpc:p[1]?Number(p[1]):null, monthlySearches:p[2]?Number(p[2]):null, abaRank:p[3]?Number(p[3]):null }
  }).filter(r=>r.keyword)
  if(rows.length) wb.value.keywords = rows
  bulkKwVisible.value=false
  ElMessage.success('已导入 '+rows.length+' 个关键词')
}
</script>

<style scoped>
.wb-detail{ padding:4px 0; }
.wb-card{ border:1px solid var(--el-border-color); border-radius:6px; padding:14px; margin-bottom:16px; background:var(--el-bg-color); }
.wb-card-head{ display:flex; align-items:center; justify-content:space-between; margin-bottom:10px; }
.wb-head-actions{ display:flex; gap:6px; }
.wb-title{ margin:0 0 10px; font-size:15px; font-weight:700; }
.wb-card-head .wb-title{ margin:0; }
.wb-table-scroll{ overflow:auto; }
.wb-table{ border-collapse:collapse; width:100%; font-size:12px; }
.wb-table th,.wb-table td{ border:1px solid var(--el-border-color-lighter); padding:4px; vertical-align:top; }
.wb-table th{ background:var(--el-fill-color-light); font-weight:700; text-align:center; white-space:nowrap; }
.wb-in{ width:100%; min-width:70px; }
.wb-in.num{ min-width:66px; }
.wb-w-name{ min-width:180px; }
.wb-w-act{ width:36px; }
.wb-table-comp .wb-in{ min-width:96px; }
.wb-metric{ text-align:right; color:var(--el-text-color-secondary); white-space:nowrap; min-width:60px; }
.wb-danger{ color:#d03050 !important; }
.wb-unit{ cursor:pointer; color:var(--el-color-primary); font-size:11px; }
.wb-tip{ margin-top:8px; font-size:11px; color:var(--el-text-color-secondary); line-height:1.6; }
.wb-field-grid{ display:flex; flex-wrap:wrap; gap:12px; margin-bottom:14px; }
.wb-field{ display:flex; align-items:center; gap:8px; }
.wb-field label{ font-size:12px; white-space:nowrap; color:var(--el-text-color-regular); }
.wb-field .el-input{ width:180px; }
.wb-season{ margin:6px 0 4px; }
.wb-season-head{ display:flex; align-items:center; justify-content:space-between; margin-bottom:6px; }
.wb-subtitle{ font-size:13px; font-weight:600; }
.wb-matrix{ border-collapse:collapse; font-size:11px; }
.wb-matrix td{ width:42px; height:26px; border:1px solid var(--el-border-color-lighter); text-align:center; cursor:pointer; }
.wb-matrix-axis{ background:var(--el-fill-color-light); font-weight:700; cursor:default; }
.wb-matrix-month{ background:var(--el-fill-color-light); font-weight:600; cursor:default; }
.wb-cell-on{ background:#fdf0e3; }
.wb-cell-sel{ background:#ff8c1a; color:#fff; font-weight:700; }
.wb-cell-off{ background:var(--el-bg-color); }
.wb-mt{ margin-top:10px; }
.wb-evidence{ border:1px dashed var(--el-border-color); border-radius:5px; padding:10px; margin-top:10px; }
.wb-evidence-grid{ display:flex; flex-wrap:wrap; gap:14px; align-items:center; margin-bottom:8px; }
.wb-evidence-reason label{ display:block; font-size:12px; color:var(--el-text-color-regular); margin-bottom:4px; }
</style>
