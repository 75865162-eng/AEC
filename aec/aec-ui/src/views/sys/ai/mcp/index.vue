<template>
  <div class="ai-page">
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <div>
            <span class="title">MCP 服务配置</span>
            <span class="subtitle">Lili MCP 服务端点状态与已注册工具（只读能力，服务端代理 ERP 登录态）</span>
          </div>
          <el-button :loading="loading" @click="load">刷新</el-button>
        </div>
      </template>

      <el-alert type="info" :closable="false" show-icon class="tip">
        本页展示 ERP 对外提供的 MCP 服务运行状态，并管理外部 Agent / IDE 的调用方 Token。工具调用由服务端使用系统调度账号代理完成；浏览器登录态可直接使用，外部客户端需在下方「调用方 Token」生成 API Key。广告写工具需读写权限，且仍走 prepare→confirm 闸门。
      </el-alert>

      <div class="stats" v-if="health">
        <el-statistic title="服务状态" :value="health.status || '—'" />
        <el-statistic title="工具数" :value="health.tools ?? 0" />
        <el-statistic title="技能数" :value="health.skills ?? 0" />
        <el-statistic title="工作流数" :value="health.workflows ?? 0" />
        <el-statistic title="Lili 版本" :value="health.liliVersion || '—'" />
      </div>

      <el-descriptions :column="2" border class="desc" size="small">
        <el-descriptions-item label="服务模块">{{ health?.module || '—' }}</el-descriptions-item>
        <el-descriptions-item label="MCP 端点">
          <code>{{ endpoint }}</code>
          <el-button link type="primary" size="small" @click="copy(endpoint)">复制</el-button>
        </el-descriptions-item>
        <el-descriptions-item label="范围">{{ info.scope || '—' }}</el-descriptions-item>
        <el-descriptions-item label="来源">{{ info.source || '—' }}</el-descriptions-item>
        <el-descriptions-item label="协议版本">{{ probe.protocolVersion || '—' }}</el-descriptions-item>
        <el-descriptions-item label="服务标识">{{ probe.serverName || '—' }} {{ probe.serverVersion || '' }}</el-descriptions-item>
      </el-descriptions>

      <div class="actions">
        <el-button type="primary" :loading="probing" @click="testConnection">测试连接</el-button>
        <span class="hint">仅发送 MCP initialize，不执行任何业务工具调用</span>
      </div>
      <el-alert v-if="probeResult" :type="probeResult.ok ? 'success' : 'error'" :closable="false" show-icon class="result">
        <template #title>{{ probeResult.ok ? '连接正常' : '连接失败' }}</template>
        <div class="result-text">{{ probeResult.message }}</div>
        <div v-if="probeResult.instructions" class="result-text instructions">{{ probeResult.instructions }}</div>
      </el-alert>
    </el-card>

    <el-card shadow="never" class="tools-card">
      <template #header>
        <div class="card-header">
          <div>
            <span class="title">调用方 Token（MCP 鉴权）</span>
            <span class="subtitle">给外部 Agent / IDE 调用本 MCP 使用；明文仅创建时显示一次，服务端只存 SHA-256</span>
          </div>
          <div>
            <el-button type="primary" size="small" @click="openCreateKey">生成 Token</el-button>
            <el-button :loading="mcpKeysLoading" size="small" @click="loadMcpKeys">刷新</el-button>
          </div>
        </div>
      </template>
      <el-alert type="info" :closable="false" show-icon class="tip">
        MCP 端点 <code>{{ endpoint }}</code>；客户端 HTTP Header 使用
        <code>Authorization: Bearer &lt;token&gt;</code> 或 <code>X-API-Key: &lt;token&gt;</code>。
        只读 Token 可调用全部只读工具；读写 Token 额外可调用广告写工具（仍受 prepare→confirm 确认闸门保护）。
      </el-alert>
      <el-table v-if="mcpKeys.length" :data="mcpKeys" v-loading="mcpKeysLoading" stripe size="small">
        <el-table-column prop="name" label="名称" min-width="160" show-overflow-tooltip />
        <el-table-column prop="keyId" label="Key ID" min-width="190" />
        <el-table-column label="前缀" width="150">
          <template #default="{ row }"><code>{{ row.tokenPrefix }}…</code></template>
        </el-table-column>
        <el-table-column label="权限" width="100">
          <template #default="{ row }">
            <el-tag :type="(row.scopes || '').includes('write') ? 'warning' : 'success'" size="small">
              {{ (row.scopes || '').includes('write') ? '读写' : '只读' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="160">
          <template #default="{ row }">{{ fmtTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="最近使用" width="160">
          <template #default="{ row }">{{ row.lastUsedAt ? fmtTime(row.lastUsedAt) : '未使用' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.active ? 'success' : 'info'" size="small">{{ row.active ? '启用' : '已吊销' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.active" link type="danger" @click="revokeKey(row)">吊销</el-button>
            <el-button v-else link type="danger" @click="deleteKey(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-else v-loading="mcpKeysLoading" description="暂无调用方 Token，点击右上角「生成 Token」" :image-size="60" />
    </el-card>

    <el-card shadow="never" class="tools-card">
      <template #header>
        <div class="card-header">
          <div>
            <span class="title">市场数据源 MCP</span>
            <span class="subtitle">卖家精灵 / 西柚 / 自定义：配置密钥后可测试连接、查看工具目录，可新增和删除</span>
          </div>
          <div>
            <el-button type="primary" size="small" @click="openAddMarket">新增 MCP</el-button>
            <el-button :loading="marketLoading" @click="loadAllMarket">刷新</el-button>
          </div>
        </div>
      </template>
      <el-empty v-if="!marketProviders.length" description="暂无 MCP 配置，点击右上角「新增 MCP」添加" />
      <el-tabs v-model="marketTab" v-else>
        <el-tab-pane v-for="p in marketProviders" :key="p.key" :label="p.label" :name="p.key">
          <el-alert type="info" :closable="false" show-icon class="tip">
            {{ p.tip }}
          </el-alert>
          <el-form :model="market[p.key]" label-width="120px" class="form" v-loading="marketLoading">
            <el-form-item label="配置状态">
              <el-tag :type="market[p.key].configured ? 'success' : 'warning'" size="small">
                {{ market[p.key].configured ? '已配置，可调用' : '未配置' }}
              </el-tag>
              <span class="hint" v-if="market[p.key].hasApiKey">（密钥已保存）</span>
            </el-form-item>
            <el-form-item label="启用">
              <el-switch v-model="market[p.key].enabled" />
            </el-form-item>
            <el-form-item label="MCP 端点">
              <el-input v-model="market[p.key].serverUrl" :placeholder="p.defaultUrl" clearable />
              <div class="hint">跟随官网配置：{{ p.tip }}</div>
            </el-form-item>
            <el-form-item :label="p.keyLabel">
              <el-input v-model="market[p.key].apiKey" type="password" show-password clearable
                :placeholder="p.keyPlaceholder" style="width:420px" />
            </el-form-item>
            <el-form-item label="默认站点">
              <el-input v-model="market[p.key].marketplace" placeholder="US" style="width:160px" />
            </el-form-item>
            <el-form-item label="超时(秒)">
              <el-input-number v-model="market[p.key].timeoutSeconds" :min="5" :max="180" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="marketSaving[p.key]" @click="saveMarket(p.key)">保存配置</el-button>
              <el-button :loading="marketTesting[p.key]" @click="testMarket(p.key)">测试连接</el-button>
              <el-button :loading="marketToolsLoading[p.key]" @click="loadMarketTools(p.key)">查看工具目录</el-button>
              <el-button type="danger" plain :loading="marketDeleting[p.key]" @click="deleteMarket(p.key)">删除配置</el-button>
            </el-form-item>
          </el-form>
          <el-alert v-if="marketResult[p.key]" :type="marketResult[p.key].ok ? 'success' : 'error'" :closable="false" show-icon class="result">
            <template #title>{{ marketResult[p.key].ok ? '成功' : '失败' }}</template>
            <div class="result-text">{{ marketResult[p.key].message }}</div>
          </el-alert>
          <el-table v-if="marketToolList[p.key]?.length" :data="marketToolList[p.key]" stripe size="small" max-height="360" class="market-tools">
            <el-table-column prop="name" label="工具名" min-width="240" />
            <el-table-column label="只读" width="80">
              <template #default="{ row }">
                <el-tag :type="row.readOnlyHint ? 'success' : 'warning'" size="small">{{ row.readOnlyHint ? '是' : '否' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="description" label="说明" min-width="360" show-overflow-tooltip />
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <el-card shadow="never" class="tools-card">
      <template #header>
        <div class="card-header">
          <div>
            <span class="title">已注册 MCP 工具</span>
            <span class="subtitle">来自 runtime-registry，共 {{ tools.length }} 个</span>
          </div>
          <el-input v-model="keyword" placeholder="搜索工具名/说明" clearable class="search" />
        </div>
      </template>
      <el-table :data="filteredTools" v-loading="loading" stripe size="small" max-height="560">
        <el-table-column prop="name" label="工具名" min-width="240" />
        <el-table-column prop="provider" label="提供方" width="120" />
        <el-table-column prop="permission" label="权限" width="90">
          <template #default="{ row }">
            <el-tag :type="row.permission === 'read' ? 'success' : 'info'" size="small">{{ row.permission || '—' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="只读" width="80">
          <template #default="{ row }">
            <el-tag :type="row.annotations?.readOnlyHint ? 'success' : 'warning'" size="small">
              {{ row.annotations?.readOnlyHint ? '是' : '否' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="可用性" width="100">
          <template #default="{ row }">{{ row.availability || '—' }}</template>
        </el-table-column>
        <el-table-column prop="description" label="说明" min-width="360" show-overflow-tooltip />
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="viewTool(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="toolVisible" :title="'工具详情 · ' + currentTool.name" width="640px">
      <el-descriptions :column="1" border size="small">
        <el-descriptions-item label="说明">{{ currentTool.description || '—' }}</el-descriptions-item>
        <el-descriptions-item label="提供方 / 权限">{{ currentTool.provider || '—' }} / {{ currentTool.permission || '—' }}</el-descriptions-item>
        <el-descriptions-item label="只读标记">{{ currentTool.annotations?.readOnlyHint ? 'true' : 'false' }}</el-descriptions-item>
        <el-descriptions-item label="输入 Schema">
          <pre class="schema">{{ schemaText }}</pre>
        </el-descriptions-item>
      </el-descriptions>
    </el-dialog>

    <el-dialog v-model="addVisible" title="新增 MCP 数据源" width="520px">
      <el-form :model="addForm" label-width="110px" class="form">
        <el-form-item label="provider 标识" required>
          <el-input v-model="addForm.provider" placeholder="小写字母/数字/下划线/中划线，最长 32 位，如 mcp_custom" />
          <div class="hint">唯一标识，保存后不可修改（删除后可重新添加）</div>
        </el-form-item>
        <el-form-item label="显示名称">
          <el-input v-model="addForm.label" placeholder="如：自定义数据源" />
        </el-form-item>
        <el-form-item label="密钥标签">
          <el-input v-model="addForm.keyLabel" placeholder="如：API Key / Token" />
        </el-form-item>
        <el-form-item label="MCP 端点">
          <el-input v-model="addForm.serverUrl" placeholder="https://example.com/mcp" />
        </el-form-item>
        <el-form-item label="提示说明">
          <el-input v-model="addForm.tip" placeholder="选填，配置页展示的说明" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="addVisible = false">取消</el-button>
        <el-button type="primary" :loading="addSaving" @click="addMarket">确定新增</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="keyDialogVisible" title="生成调用方 Token" width="480px">
      <el-form label-width="80px">
        <el-form-item label="名称">
          <el-input v-model="keyForm.name" placeholder="如：竞价分析 Agent" maxlength="100" clearable />
        </el-form-item>
        <el-form-item label="权限">
          <el-select v-model="keyForm.scope" style="width: 240px">
            <el-option label="只读 read（推荐）" value="read" />
            <el-option label="读写 read,write" value="read,write" />
          </el-select>
          <div class="hint">读写 Token 可调用广告写工具（ads_update_keywords 等），仅在需要自动写入时选择。</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="keyDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="keyCreating" @click="submitCreateKey">生成</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="keyResultVisible" title="Token 已生成（仅显示一次）" width="640px">
      <el-alert type="warning" :closable="false" show-icon class="tip"
        title="请立即复制保存"
        description="关闭本窗口后无法再次查看明文；服务端只保存 SHA-256 哈希。" />
      <el-form label-width="80px">
        <el-form-item label="名称">{{ createdKey.name }}</el-form-item>
        <el-form-item label="权限">{{ createdKey.scopes }}</el-form-item>
        <el-form-item label="Token">
          <el-input :model-value="createdKey.token" readonly>
            <template #append>
              <el-button @click="copy(createdKey.token)">复制</el-button>
            </template>
          </el-input>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button type="primary" @click="keyResultVisible = false">我已保存，关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi } from '@/api/sys/tool/aiApi.js'

const loading = ref(false)
const probing = ref(false)
const health = ref(null)
const info = reactive({ scope: '', source: '' })
const probe = reactive({ protocolVersion: '', serverName: '', serverVersion: '' })
const probeResult = ref(null)
const tools = ref([])
const keyword = ref('')
const toolVisible = ref(false)
const currentTool = ref({})
const schemaText = ref('')

const endpoint = typeof window !== 'undefined' ? window.location.origin + '/ai/api/v1/mcp' : '/ai/api/v1/mcp'

const filteredTools = computed(() => {
  if (!keyword.value) return tools.value
  const k = keyword.value.toLowerCase()
  return tools.value.filter(t =>
    (t.name || '').toLowerCase().includes(k) || (t.description || '').toLowerCase().includes(k))
})

async function load() {
  loading.value = true
  try {
    const [h, i, r] = await Promise.all([
      aiApi.health(), aiApi.mcpInfo(),
      aiApi.mcpRpc({ jsonrpc: '2.0', id: 'mcp-ui-init', method: 'initialize',
        params: { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'aec-ui', version: '1.0.0' } } })
    ])
    health.value = h
    info.scope = i?.scope || ''
    info.source = i?.source || ''
    tools.value = Array.isArray(i?.tools) ? i.tools : []
    const result = r?.result || {}
    probe.protocolVersion = result.protocolVersion || ''
    probe.serverName = result.serverInfo?.name || ''
    probe.serverVersion = result.serverInfo?.version || ''
  } catch (e) {
    ElMessage.error('加载失败：' + (e?.message || e))
  } finally {
    loading.value = false
  }
}

async function testConnection() {
  probing.value = true
  probeResult.value = null
  try {
    const r = await aiApi.mcpRpc({ jsonrpc: '2.0', id: 'mcp-ui-probe', method: 'initialize',
      params: { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'aec-ui', version: '1.0.0' } } })
    if (r?.error) {
      probeResult.value = { ok: false, message: 'MCP 返回错误：' + (r.error.message || JSON.stringify(r.error)) }
    } else {
      const result = r?.result || {}
      probeResult.value = {
        ok: true,
        message: '协议 ' + (result.protocolVersion || '—') + ' · ' + (result.serverInfo?.name || 'lili-mcp') + ' ' + (result.serverInfo?.version || ''),
        instructions: result.instructions || ''
      }
    }
  } catch (e) {
    probeResult.value = { ok: false, message: e?.message || String(e) }
  } finally {
    probing.value = false
  }
}

function viewTool(row) {
  currentTool.value = row
  schemaText.value = JSON.stringify(row.inputSchema || {}, null, 2)
  toolVisible.value = true
}

function copy(text) {
  if (navigator?.clipboard?.writeText) {
    navigator.clipboard.writeText(text).then(() => ElMessage.success('已复制')).catch(() => ElMessage.warning('复制失败，请手动复制'))
  } else {
    ElMessage.warning('当前浏览器不支持自动复制')
  }
}

// ---------- 市场数据源 MCP（卖家精灵 / 西柚 / 任意自定义） ----------
// 预设 provider 的展示元数据；自定义 provider 用通用文案兜底
const PRESET_META = {
  sellersprite: { label: '卖家精灵 SellerSprite', keyLabel: 'secret-key',
    defaultUrl: 'https://mcp.sellersprite.com/v2/mcp',
    keyPlaceholder: '填写卖家精灵 MCP 密钥（secret-key）',
    tip: 'header 固定 secret-key；官网 V1 /mcp 将于 2026-12-08 停服，请用 V2 地址。' },
  xiyou: { label: '西柚洞察 XiYou', keyLabel: 'MCP Token',
    defaultUrl: 'https://mcp.xydc.com/mcp',
    keyPlaceholder: '填写西柚 MCP Token（不含 Bearer 前缀）',
    tip: '粘贴 Token 本身，不加 Bearer 前缀。' },
}
function metaFor(key, saved) {
  const preset = PRESET_META[key] || {}
  return {
    key,
    label: preset.label || saved?.label || key,
    keyLabel: preset.keyLabel || 'API Key',
    defaultUrl: preset.defaultUrl || saved?.serverUrl || '',
    keyPlaceholder: preset.keyPlaceholder || '填写密钥',
    tip: preset.tip || saved?.tip || '自定义 MCP 数据源；若服务端要求特定鉴权 header，请联系管理员。',
  }
}

const marketTab = ref('')
const marketProviders = ref([])
const marketLoading = ref(false)
const market = reactive({})
const marketSaving = reactive({})
const marketTesting = reactive({})
const marketToolsLoading = reactive({})
const marketDeleting = reactive({})
const marketResult = reactive({})
const marketToolList = reactive({})

// 新增弹窗
const addVisible = ref(false)
const addSaving = ref(false)
const addForm = reactive({ provider: '', label: '', keyLabel: '', serverUrl: '', tip: '' })

function ensureKey(key) {
  if (!market[key]) market[key] = reactive({ enabled: false, serverUrl: '', apiKey: '', marketplace: 'US', timeoutSeconds: 30, protocolVersion: 'streamableHttp', configured: false, hasApiKey: false })
  for (const bag of [marketSaving, marketTesting, marketToolsLoading, marketDeleting, marketResult, marketToolList]) {
    if (!(key in bag)) bag[key] = (bag === marketResult ? null : bag === marketToolList ? [] : false)
  }
}

function applyMarket(key, v) {
  ensureKey(key)
  Object.assign(market[key], {
    enabled: !!v?.enabled,
    serverUrl: v?.serverUrl || (PRESET_META[key]?.defaultUrl || ''),
    apiKey: '', // 密钥永不回填
    marketplace: v?.marketplace || 'US',
    timeoutSeconds: v?.timeoutSeconds || 30,
    protocolVersion: v?.protocolVersion || 'streamableHttp',
    configured: !!v?.configured,
    hasApiKey: !!v?.hasApiKey,
  })
}

async function loadAllMarket() {
  marketLoading.value = true
  try {
    const rows = await aiApi.listMarketMcp()
    const list = Array.isArray(rows) ? rows : []
    marketProviders.value = list.map(r => metaFor(r.provider, r))
    for (const r of list) ensureKey(r.provider)
    // 逐条读取脱敏视图（含 hasApiKey/configured）；list 接口本身不回传这些
    await Promise.all(list.map(async r => {
      try { applyMarket(r.provider, await aiApi.marketMcpSettings(r.provider)) }
      catch (e) { applyMarket(r.provider, r) }
    }))
    if (!marketProviders.value.find(p => p.key === marketTab.value)) {
      marketTab.value = marketProviders.value[0]?.key || ''
    }
  } catch (e) {
    ElMessage.error('读取市场数据源配置失败：' + (e?.message || e))
  } finally {
    marketLoading.value = false
  }
}

function openAddMarket() {
  Object.assign(addForm, { provider: '', label: '', keyLabel: '', serverUrl: '', tip: '' })
  addVisible.value = true
}

async function addMarket() {
  const key = (addForm.provider || '').trim().toLowerCase()
  if (!/^[a-z0-9_-]{1,32}$/.test(key)) {
    ElMessage.warning('provider 仅允许小写字母、数字、下划线、中划线，长度 1-32')
    return
  }
  if (marketProviders.value.find(p => p.key === key)) {
    ElMessage.warning('该 provider 已存在')
    return
  }
  addSaving.value = true
  try {
    await aiApi.saveMarketMcpSettings(key, {
      enabled: false, serverUrl: addForm.serverUrl || '', apiKey: '',
      marketplace: 'US', timeoutSeconds: 30, protocolVersion: 'streamableHttp',
    })
    addVisible.value = false
    ElMessage.success('已新增 ' + key + '，请填写密钥并保存')
    await loadAllMarket()
    marketTab.value = key
  } catch (e) {
    ElMessage.error('新增失败：' + (e?.message || e))
  } finally {
    addSaving.value = false
  }
}

async function deleteMarket(key) {
  try {
    await ElMessageBox.confirm(`确认删除 MCP「${key}」的配置？删除后不可恢复。`, '删除确认', { type: 'warning' })
  } catch (_) { return }
  marketDeleting[key] = true
  marketResult[key] = null
  try {
    await aiApi.deleteMarketMcpSettings(key)
    ElMessage.success('已删除 ' + key)
    await loadAllMarket()
  } catch (e) {
    marketResult[key] = { ok: false, message: e?.message || String(e) }
    ElMessage.error('删除失败：' + (e?.message || e))
  } finally {
    marketDeleting[key] = false
  }
}

async function saveMarket(key) {
  marketSaving[key] = true
  marketResult[key] = null
  try {
    const v = market[key]
    const v2 = await aiApi.saveMarketMcpSettings(key, {
      enabled: v.enabled, serverUrl: v.serverUrl, apiKey: v.apiKey,
      marketplace: v.marketplace, timeoutSeconds: v.timeoutSeconds, protocolVersion: v.protocolVersion,
    })
    applyMarket(key, v2)
    marketResult[key] = { ok: true, message: '配置已保存（密钥仅存服务端）。' }
    ElMessage.success('配置已保存')
  } catch (e) {
    marketResult[key] = { ok: false, message: e?.message || String(e) }
  } finally {
    marketSaving[key] = false
  }
}

async function testMarket(key) {
  marketTesting[key] = true
  marketResult[key] = null
  try {
    const r = await aiApi.testMarketMcp(key)
    marketResult[key] = { ok: !!r?.ok, message: r?.message || JSON.stringify(r) }
  } catch (e) {
    marketResult[key] = { ok: false, message: e?.message || String(e) }
  } finally {
    marketTesting[key] = false
  }
}

async function loadMarketTools(key) {
  marketToolsLoading[key] = true
  marketResult[key] = null
  try {
    const r = await aiApi.marketMcpTools(key)
    if (r?.ok) {
      marketToolList[key] = Array.isArray(r.tools) ? r.tools : []
      marketResult[key] = { ok: true, message: `发现 ${marketToolList[key].length} 个远程工具。` }
    } else {
      marketResult[key] = { ok: false, message: r?.message || '读取工具目录失败' }
    }
  } catch (e) {
    marketResult[key] = { ok: false, message: e?.message || String(e) }
  } finally {
    marketToolsLoading[key] = false
  }
}

// ---------- 调用方 Token（MCP API Key） ----------
const mcpKeys = ref([])
const mcpKeysLoading = ref(false)
const keyDialogVisible = ref(false)
const keyCreating = ref(false)
const keyForm = reactive({ name: '', scope: 'read' })
const keyResultVisible = ref(false)
const createdKey = ref({})

function fmtTime(ms) {
  if (!ms) return '—'
  const d = new Date(Number(ms))
  if (Number.isNaN(d.getTime())) return '—'
  const p = n => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

async function loadMcpKeys() {
  mcpKeysLoading.value = true
  try {
    const rows = await aiApi.listMcpKeys()
    mcpKeys.value = Array.isArray(rows) ? rows : []
  } catch (e) {
    ElMessage.error('读取调用方 Token 失败：' + (e?.message || e))
  } finally {
    mcpKeysLoading.value = false
  }
}

function openCreateKey() {
  keyForm.name = ''
  keyForm.scope = 'read'
  keyDialogVisible.value = true
}

async function submitCreateKey() {
  keyCreating.value = true
  try {
    const r = await aiApi.createMcpKey({ name: keyForm.name, scope: keyForm.scope })
    createdKey.value = r || {}
    keyDialogVisible.value = false
    keyResultVisible.value = true
    await loadMcpKeys()
  } catch (e) {
    ElMessage.error('生成失败：' + (e?.message || e))
  } finally {
    keyCreating.value = false
  }
}

async function revokeKey(row) {
  try {
    await ElMessageBox.confirm(`确认吊销 Token「${row.name || row.keyId}」？吊销后使用该 Token 的 Agent 将立即无法访问 MCP。`, '吊销确认', { type: 'warning' })
  } catch (_) { return }
  try {
    await aiApi.revokeMcpKey(row.keyId)
    ElMessage.success('已吊销')
    await loadMcpKeys()
  } catch (e) {
    ElMessage.error('吊销失败：' + (e?.message || e))
  }
}

async function deleteKey(row) {
  try {
    await ElMessageBox.confirm(`确认删除已吊销的 Token「${row.name || row.keyId}」记录？`, '删除确认', { type: 'warning' })
  } catch (_) { return }
  try {
    await aiApi.deleteMcpKey(row.keyId)
    ElMessage.success('已删除')
    await loadMcpKeys()
  } catch (e) {
    ElMessage.error('删除失败：' + (e?.message || e))
  }
}

onMounted(() => { load(); loadAllMarket(); loadMcpKeys() })
</script>

<style scoped>
.ai-page { padding: 16px; }
.card-header { display: flex; align-items: center; justify-content: space-between; }
.title { font-size: 16px; font-weight: 600; }
.subtitle { font-size: 12px; color: #909399; margin-left: 12px; }
.tip { margin-bottom: 18px; }
.stats { display: flex; gap: 40px; padding: 4px 0 20px; }
.desc { max-width: 900px; }
.actions { margin-top: 16px; display: flex; align-items: center; gap: 12px; }
.hint { font-size: 12px; color: #909399; }
.result { margin-top: 16px; max-width: 900px; }
.result-text { font-size: 13px; white-space: pre-wrap; word-break: break-all; margin-top: 4px; }
.instructions { color: #909399; font-size: 12px; max-height: 120px; overflow: auto; }
.tools-card { margin-top: 16px; }
.search { width: 300px; }
.form { max-width: 820px; }
.market-tools { margin-top: 12px; max-width: 900px; }
.schema { font-size: 12px; max-height: 360px; overflow: auto; background: #f5f7fa; padding: 12px; border-radius: 4px; margin: 0; }
code { font-size: 12px; background: #f5f7fa; padding: 2px 6px; border-radius: 3px; word-break: break-all; }
</style>
