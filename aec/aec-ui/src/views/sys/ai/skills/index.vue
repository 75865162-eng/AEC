<template>
  <div class="ai-page">
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <div>
            <span class="title">Lili 技能中心</span>
            <span class="subtitle">来自 AEC-AI 真实技能目录（Catalog）</span>
          </div>
          <el-button type="primary" :loading="loading" @click="load">刷新</el-button>
        </div>
      </template>

      <el-alert v-if="error" type="error" :closable="false" show-icon>{{ error }}</el-alert>

      <div class="stats" v-if="health">
        <el-statistic title="技能数" :value="health.skills" />
        <el-statistic title="工具数" :value="health.tools" />
        <el-statistic title="工作流数" :value="health.workflows" />
        <el-statistic title="版本" :value="health.liliVersion || '-'" />
      </div>

      <el-tabs v-model="tab" class="tabs">
        <el-tab-pane label="技能 Skills" name="skills">
          <el-input v-model="keyword" placeholder="搜索技能名称/slug" clearable class="search" />
          <el-table :data="filteredSkills" v-loading="loading" stripe size="small" max-height="520">
            <el-table-column prop="slug" label="Slug" min-width="180" />
            <el-table-column label="名称" min-width="160">
              <template #default="{ row }">{{ row.nameZh || row.nameEn || row.name || '-' }}</template>
            </el-table-column>
            <el-table-column prop="category" label="分类" width="150" />
            <el-table-column label="说明" min-width="300" show-overflow-tooltip>
              <template #default="{ row }">{{ row.summaryZh || row.summaryEn || row.summary || '-' }}</template>
            </el-table-column>
            <el-table-column label="操作" width="120" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" :loading="copyingSlug === row.slug" @click="copySkill(row)">复制</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="工具 Tools" name="tools">
          <el-table :data="tools" v-loading="loading" stripe size="small" max-height="520">
            <el-table-column prop="name" label="工具名" min-width="220" />
            <el-table-column label="分类" width="140">
              <template #default="{ row }">{{ row.category || row.provider || '-' }}</template>
            </el-table-column>
            <el-table-column label="说明" min-width="360" show-overflow-tooltip>
              <template #default="{ row }">{{ row.descriptionZh || row.description || '-' }}</template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="工作流 Workflows" name="workflows">
          <el-table :data="workflows" v-loading="loading" stripe size="small" max-height="520">
            <el-table-column label="工作流" min-width="220">
              <template #default="{ row }">{{ row.titleZh || row.titleEn || row.name || '-' }}</template>
            </el-table-column>
            <el-table-column label="说明" min-width="420" show-overflow-tooltip>
              <template #default="{ row }">{{ row.summaryZh || row.summaryEn || row.description || '-' }}</template>
            </el-table-column>
            <el-table-column label="操作" width="120" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" :loading="copyingIndex === row.index" @click="copyWorkflow(row)">复制</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { aiApi } from '@/api/sys/tool/aiApi.js'

const loading = ref(false)
const error = ref('')
const health = ref(null)
const skills = ref([])
const tools = ref([])
const workflows = ref([])
const tab = ref('skills')
const keyword = ref('')
const copyingSlug = ref('')
const copyingIndex = ref(null)

// 写入剪贴板：优先 Clipboard API，失败时回退到临时 textarea + execCommand
async function writeClipboard(text) {
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text)
      return true
    }
  } catch (e) { /* 回退 */ }
  try {
    const ta = document.createElement('textarea')
    ta.value = text
    ta.style.position = 'fixed'
    ta.style.opacity = '0'
    document.body.appendChild(ta)
    ta.select()
    const ok = document.execCommand('copy')
    document.body.removeChild(ta)
    return ok
  } catch (e) {
    return false
  }
}

async function copySkill(row) {
  copyingSlug.value = row.slug
  try {
    const res = await aiApi.skillContent(row.slug)
    const content = res?.content || ''
    if (!res?.found || !content) {
      ElMessage.warning('该技能暂无可复制的正文')
      return
    }
    const ok = await writeClipboard(content)
    ElMessage[ok ? 'success' : 'error'](ok ? `已复制：${row.slug}` : '复制失败，请检查浏览器剪贴板权限')
  } catch (e) {
    ElMessage.error('复制失败：' + (e?.message || e))
  } finally {
    copyingSlug.value = ''
  }
}

async function copyWorkflow(row) {
  copyingIndex.value = row.index
  try {
    const res = await aiApi.workflowContent(row.index)
    const content = res?.content || ''
    if (!res?.found || !content) {
      ElMessage.warning('该工作流暂无可复制的正文')
      return
    }
    const ok = await writeClipboard(content)
    ElMessage[ok ? 'success' : 'error'](ok ? `已复制：${row.titleZh || row.titleEn || row.name || row.index}` : '复制失败，请检查浏览器剪贴板权限')
  } catch (e) {
    ElMessage.error('复制失败：' + (e?.message || e))
  } finally {
    copyingIndex.value = null
  }
}

const filteredSkills = computed(() => {
  if (!keyword.value) return skills.value
  const k = keyword.value.toLowerCase()
  return skills.value.filter(s =>
    (s.slug || '').toLowerCase().includes(k) ||
    (s.nameZh || '').toLowerCase().includes(k) ||
    (s.nameEn || '').toLowerCase().includes(k) ||
    (s.name || '').toLowerCase().includes(k))
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [h, s, t, w] = await Promise.all([
      aiApi.health(), aiApi.skills(), aiApi.tools(), aiApi.workflows()
    ])
    health.value = h
    skills.value = Array.isArray(s) ? s : []
    tools.value = Array.isArray(t) ? t : []
    workflows.value = Array.isArray(w) ? w : []
  } catch (e) {
    error.value = '加载失败：' + (e?.message || e)
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.ai-page { padding: 16px; }
.card-header { display: flex; align-items: center; justify-content: space-between; }
.title { font-size: 16px; font-weight: 600; margin-right: 12px; }
.subtitle { font-size: 12px; color: #909399; }
.stats { display: flex; gap: 40px; padding: 12px 0 20px; }
.tabs { margin-top: 8px; }
.search { width: 320px; margin-bottom: 12px; }
</style>
