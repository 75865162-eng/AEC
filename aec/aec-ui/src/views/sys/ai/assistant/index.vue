<template>
  <div class="ai-assistant-page">
    <el-tabs v-model="activeTab" class="assistant-tabs">
      <el-tab-pane name="assistant">
        <template #label>
          <span class="tab-label"><el-icon><MagicStick /></el-icon>AI 运营助手</span>
        </template>
        <DeepSeek v-if="activeTab === 'assistant'" />
      </el-tab-pane>
      <el-tab-pane name="aec">
        <template #label>
          <span class="tab-label"><el-icon><ChatDotRound /></el-icon>AEC 智能问答</span>
        </template>
        <AiChat v-if="activeTab === 'aec'" />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { ChatDotRound, MagicStick } from '@element-plus/icons-vue'
import AiChat from '@/views/sys/ai/chat/index.vue'
import DeepSeek from '@/views/sys/deepseek/index.vue'

// 默认进入重做后的「AI 运营助手」；「AEC 智能问答」保留为第二个 Tab，按需惰性渲染。
const activeTab = ref('assistant')
</script>

<style scoped>
.ai-assistant-page {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 50px);
  background: #fff;
  border-radius: 4px;
  overflow: hidden;
}
.assistant-tabs {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.assistant-tabs :deep(.el-tabs__header) {
  margin: 0;
  padding: 4px 14px 0;
  border-bottom: 1px solid #eef0f3;
}
.assistant-tabs :deep(.el-tabs__nav-wrap::after) {
  display: none;
}
.assistant-tabs :deep(.el-tabs__content) {
  flex: 1;
  min-height: 0;
  padding: 0;
}
.assistant-tabs :deep(.el-tab-pane) {
  height: 100%;
}
.assistant-tabs :deep(.ai-assistant) {
  height: 100%;
}
.tab-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 13px;
}
</style>
