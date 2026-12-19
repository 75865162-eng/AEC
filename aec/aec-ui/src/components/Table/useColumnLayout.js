import { computed, nextTick, ref, watch } from 'vue'
import tableConfigApi from '@/api/sys/tool/tableConfigApi.js'

/**
 * 通用表格列布局：合并默认列、读取账号级配置，并持久化隐藏、顺序和宽度。
 * 用法：const { layout, visibleColumns, loadLayout } = useColumnLayout(columnDefs, 'page-table-key')
 * columnDefs 需含 { key, label, width }。
 */
const MIN_WIDTH = 40
const MAX_WIDTH = 800

function clampWidth(value, fallback) {
  const width = Number(value)
  if (!Number.isFinite(width) || width <= 0) return fallback
  return Math.min(MAX_WIDTH, Math.max(MIN_WIDTH, Math.round(width)))
}

export function normalizeColumnLayout(defaults, saved) {
  const base = defaults.map(column => ({
    key: column.key,
    label: column.label,
    width: clampWidth(column.width, 80),
    visible: true
  }))
  const byKey = new Map(base.map(column => [column.key, column]))
  const result = []
  for (const entry of Array.isArray(saved) ? saved : []) {
    if (!entry || !byKey.has(entry.key) || result.some(item => item.key === entry.key)) continue
    const column = byKey.get(entry.key)
    result.push({ ...column, visible: entry.visible !== false, width: clampWidth(entry.width, column.width) })
  }
  for (const column of base) {
    if (!result.some(item => item.key === column.key)) result.push({ ...column })
  }
  return result
}

export function useColumnLayout(defaults, tableKey) {
  const layout = ref(normalizeColumnLayout(defaults, null))
  const visibleColumns = computed(() => layout.value.filter(column => column.visible !== false))
  let ready = false
  let saveTimer = null

  async function loadLayout() {
    try {
      const res = await tableConfigApi.getMyTableConfig({ tableKey })
      layout.value = normalizeColumnLayout(defaults, res && res.data)
      await nextTick()
    } finally {
      ready = true
    }
  }

  function saveLayout() {
    if (!ready) return Promise.resolve()
    const config = layout.value.map(({ key, visible, width }) => ({ key, visible, width }))
    return tableConfigApi.saveMyTableConfig({ tableKey, config })
  }

  watch(layout, () => {
    if (!ready) return
    clearTimeout(saveTimer)
    saveTimer = setTimeout(() => {
      saveLayout().catch(() => {})
    }, 200)
  }, { deep: true })

  return { layout, visibleColumns, loadLayout, saveLayout }
}
