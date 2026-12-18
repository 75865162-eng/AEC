<template>
  <div class="cge">
    <div class="cge-headline">当满足以下【{{ dsl.groupLogic === 'AND' ? '所有' : '任一' }}】条件组时，执行多次</div>

    <div v-for="(g, gi) in dsl.groups" :key="g.id" class="cge-group">
      <div class="cge-group-bar">
        <span class="cge-group-title">条件组{{ gi + 1 }}</span>
        <el-button link size="small" title="复制条件组" @click="copyGroup(gi)"><el-icon><CopyDocument /></el-icon></el-button>
        <el-button link size="small" type="danger" title="删除条件组" :disabled="dsl.groups.length <= 1" @click="removeGroup(gi)"><el-icon><Delete /></el-icon></el-button>
      </div>

      <div class="cge-group-body">
        <div class="cge-conditions">
          <div v-for="(c, ci) in g.conditions" :key="ci" class="cge-cond-row">
            <!-- 组内逻辑（竖排，首行占位） -->
            <div class="cge-logic">
              <template v-if="ci > 0">
                <el-radio-group v-model="g.logic" size="small" direction="vertical">
                  <el-radio value="AND">且</el-radio>
                  <el-radio value="OR">或</el-radio>
                </el-radio-group>
              </template>
            </div>

            <div class="cge-fields">
              <el-select v-model="c.timeBasis" size="small" style="width:110px">
                <el-option v-for="o in dict.TIME_BASIS" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <el-select v-model="c.window" size="small" style="width:100px">
                <el-option v-for="o in dict.WINDOWS" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <el-checkbox v-model="c.excludeEnabled" size="small" @change="v => onExcludeToggle(c, v)">排除近</el-checkbox>
              <el-select v-model="c.excludeRecentDays" size="small" style="width:90px" :disabled="!c.excludeEnabled">
                <el-option v-for="n in 11" :key="n" :label="'近' + n + '天'" :value="n" />
              </el-select>
              <el-select v-model="c.metric" size="small" style="width:120px" @change="v => onMetricChange(c, v)">
                <el-option v-for="o in dict.METRICS" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <el-select v-model="c.agg" size="small" style="width:90px">
                <el-option v-for="o in dict.AGGS" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <el-select v-model="c.op" size="small" style="width:80px">
                <el-option v-for="o in dict.OPS" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <el-select v-model="c.valueType" size="small" style="width:100px">
                <el-option v-for="o in dict.VALUE_TYPES" :key="o.value" :label="o.label" :value="o.value" />
              </el-select>
              <template v-if="c.valueType === 'DYNAMIC'">
                <el-select v-model="c.dynamicMetric" size="small" style="width:120px" placeholder="参照指标">
                  <el-option v-for="o in dict.METRICS" :key="o.value" :label="o.label" :value="o.value" />
                </el-select>
              </template>
              <template v-else-if="c.op === 'BETWEEN'">
                <el-input-number v-model="c.value" size="small" :controls="false" :precision="4" style="width:92px" :placeholder="ph(c.metric)"
                  :formatter="v => fmt(c.metric, v)" :parser="v => parse(c.metric, v)" />
                <span>~</span>
                <el-input-number v-model="c.value2" size="small" :controls="false" :precision="4" style="width:92px" :placeholder="ph(c.metric)"
                  :formatter="v => fmt(c.metric, v)" :parser="v => parse(c.metric, v)" />
              </template>
              <template v-else>
                <el-input-number v-model="c.value" size="small" :controls="false" :precision="4" style="width:110px" :placeholder="ph(c.metric)"
                  :formatter="v => fmt(c.metric, v)" :parser="v => parse(c.metric, v)" />
              </template>
              <el-button link size="small" type="danger" title="删除条件" :disabled="g.conditions.length <= 1" @click="removeCondition(gi, ci)"><el-icon><Remove /></el-icon></el-button>
            </div>
          </div>
          <el-button link type="primary" size="small" @click="addCondition(gi)">+ 添加条件</el-button>
        </div>

        <!-- 实时摘要 -->
        <div class="cge-summary">
          <div class="cge-summary-title">条件组{{ gi + 1 }}</div>
          <div v-for="(line, li) in groupLines(gi)" :key="li" class="cge-summary-line">{{ line }}</div>
        </div>
      </div>
    </div>

    <el-button size="small" @click="addGroup">+ 添加条件组</el-button>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { CopyDocument, Delete, Remove } from '@element-plus/icons-vue'
import * as dict from './conditionDict.js'
import { defaultCondition, defaultGroup, summarizeDSL, formatMetricValue, parseMetricValue, isPercentMetric } from './conditionDict.js'

const props = defineProps({ modelValue: { type: Object, required: true } })
const emit = defineEmits(['update:modelValue'])
// 用 computed 跟随父级替换后的新 DSL 对象：不能缓存初始 props.modelValue 引用，
// 否则点击「快速模板」替换 state.form.conditionGroups 后编辑器仍指向旧对象，触发条件组不刷新。
const dsl = computed(() => props.modelValue)

// el-input-number 的显示/解析：百分比指标显示成 "30%"，编辑值仍以小数(0.3)存在 DSL 中。
// formatter 在渲染/失焦时把小数 ×100 加 %；parser 在输入时把 "30%" ÷100 还原成小数。
function fmt(metric, v) { return formatMetricValue(metric, v); }
function parse(metric, v) { return parseMetricValue(metric, v); }
function ph(metric) { return isPercentMetric(metric) ? '填30表示30%' : '请输入'; }
// 切换指标后旧阈值语义失效（点击数 5 → ACOS 5% 含义完全不同），百分比指标重置为 0，其它重置为 0。
function onMetricChange(c, v) {
  c.value = 0;
  c.value2 = null;
  c.dynamicMetric = null;
  touch();
}

// 原地修改响应式 props（父级 v-model 绑定的是 reactive 深层对象），emit 同引用仅作通知，
// 避免用新对象替换导致组件内缓存的 dsl 引用失效。
function touch() { emit('update:modelValue', dsl.value) }
function onExcludeToggle(c, v) { if (!v) c.excludeRecentDays = 0; else if (!c.excludeRecentDays) c.excludeRecentDays = 7; touch(); }

function addCondition(gi) { dsl.value.groups[gi].conditions.push(defaultCondition()); touch(); }
function removeCondition(gi, ci) { const g = dsl.value.groups[gi]; if (g.conditions.length > 1) { g.conditions.splice(ci, 1); touch(); } }
function copyGroup(gi) {
  const src = dsl.value.groups[gi];
  const copy = { id: 'g' + Date.now() + Math.floor(Math.random() * 1000), logic: src.logic,
    conditions: src.conditions.map(c => ({ ...c })) };
  dsl.value.groups.splice(gi + 1, 0, copy); touch();
}
function removeGroup(gi) { if (dsl.value.groups.length > 1) { dsl.value.groups.splice(gi, 1); touch(); } }
function addGroup() { dsl.value.groups.push(defaultGroup()); touch(); }

function groupLines(gi) {
  const s = summarizeDSL(dsl.value);
  const g = s.groups[gi];
  return g ? g.lines : [];
}
</script>

<style scoped>
.cge { border:1px solid #e4e7ed; border-radius:4px; padding:12px; background:#fafbfc; }
.cge-headline { font-weight:600; margin-bottom:10px; color:#303133; }
.cge-group { border:1px solid #dcdfe6; border-radius:4px; margin-bottom:10px; background:#fff; }
.cge-group-bar { display:flex; align-items:center; gap:4px; padding:6px 10px; background:#f5f7fa; border-bottom:1px solid #e4e7ed; }
.cge-group-title { font-weight:600; margin-right:auto; }
.cge-group-body { display:flex; }
.cge-conditions { flex:1; padding:10px; min-width:0; }
.cge-cond-row { display:flex; align-items:flex-start; gap:6px; margin-bottom:8px; flex-wrap:wrap; }
.cge-logic { width:34px; flex-shrink:0; }
.cge-fields { display:flex; align-items:center; gap:6px; flex-wrap:wrap; flex:1; }
.cge-summary { width:280px; flex-shrink:0; border-left:1px dashed #dcdfe6; padding:10px; background:#fafbfc; }
.cge-summary-title { font-weight:600; margin-bottom:6px; color:#606266; }
.cge-summary-line { font-size:12px; color:#606266; line-height:1.8; }
</style>
