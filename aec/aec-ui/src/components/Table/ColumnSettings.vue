<template>
  <span class="column-settings">
    <el-button class="ic-btn column-settings-trigger" title="自定义列设置" @click="open">
      <el-icon><Setting /></el-icon>
      <span>自定义列</span>
    </el-button>

    <el-dialog v-model="visible" title="自定义列设置" width="480px" append-to-body :close-on-click-modal="false">
      <div class="column-settings-tip">勾选要显示的列；拖动左侧手柄或使用上下箭头调整列顺序。也可直接拖动表头右侧分隔线调整列宽，松开即保存到当前账号。</div>
      <div class="column-settings-summary">
        <el-checkbox v-model="allChecked" :indeterminate="partChecked">全选</el-checkbox>
        <span>已显示 {{ visibleCount }} / {{ draft.length }} 列</span>
      </div>
      <el-scrollbar max-height="min(55vh, 520px)">
        <draggable class="column-list" :list="draft" item-key="key" handle=".column-drag-handle" :animation="150">
          <template #item="{ element, index }">
            <div class="column-row" :class="{ 'is-hidden': !element.visible }">
              <span class="column-drag-handle" title="拖动排序">⋮⋮</span>
              <el-checkbox v-model="element.visible">{{ element.label }}</el-checkbox>
              <div class="column-actions">
                <el-button text :disabled="index === 0" title="上移" @click="move(index, -1)">↑</el-button>
                <el-button text :disabled="index === draft.length - 1" title="下移" @click="move(index, 1)">↓</el-button>
              </div>
            </div>
          </template>
        </draggable>
      </el-scrollbar>
      <template #footer>
        <el-button @click="resetDefault">恢复默认</el-button>
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </span>
</template>

<script setup>
import { computed, ref } from 'vue'
import { Setting } from '@element-plus/icons-vue'
import draggable from 'vuedraggable'

const props = defineProps({
  modelValue: { type: Array, required: true },
  defaults: { type: Array, required: true }
})
const emit = defineEmits(['update:modelValue'])
const visible = ref(false)
const draft = ref([])

const visibleCount = computed(() => draft.value.filter(column => column.visible).length)
const allChecked = computed({
  get: () => draft.value.length > 0 && draft.value.every(column => column.visible),
  set: value => draft.value.forEach(column => { column.visible = value })
})
const partChecked = computed(() => visibleCount.value > 0 && visibleCount.value < draft.value.length)

function open() {
  draft.value = props.modelValue.map(column => ({ ...column }))
  visible.value = true
}

function move(index, direction) {
  const target = index + direction
  if (target < 0 || target >= draft.value.length) return
  const next = [...draft.value]
  ;[next[index], next[target]] = [next[target], next[index]]
  draft.value = next
}

function resetDefault() {
  draft.value = props.defaults.map(column => ({ ...column, visible: true }))
}

function save() {
  emit('update:modelValue', draft.value.map(column => ({ ...column })))
  visible.value = false
}
</script>

<style scoped>
.column-settings { display: inline-flex; margin-right: 8px; }
.column-settings-trigger .el-icon { margin-right: 4px; }
.column-settings-tip { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.6; margin-bottom: 10px; }
.column-settings-summary { display: flex; justify-content: space-between; align-items: center; padding: 0 10px 8px; color: var(--el-text-color-secondary); font-size: 12px; }
.column-list { border: 1px solid var(--el-border-color-lighter); border-radius: 4px; }
.column-row { display: flex; align-items: center; min-height: 40px; padding: 0 10px; border-bottom: 1px solid var(--el-border-color-lighter); }
.column-row:last-child { border-bottom: none; }
.column-row.is-hidden { opacity: .6; }
.column-drag-handle { cursor: move; color: var(--el-text-color-secondary); margin-right: 10px; user-select: none; }
.column-actions { margin-left: auto; display: flex; }
.column-actions .el-button { margin-left: 2px; }
</style>
