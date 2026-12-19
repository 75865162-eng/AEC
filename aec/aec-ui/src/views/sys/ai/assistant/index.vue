<template>
  <div class="ai-assistant-page">
    <el-tabs v-model="activeTab" class="assistant-tabs">
      <el-tab-pane name="aec">
        <template #label>
          <span class="tab-label"><el-icon><ChatDotRound /></el-icon>AEC 智能问答</span>
        </template>
        <AiChat v-if="activeTab === 'aec'" />
      </el-tab-pane>
      <el-tab-pane name="classic">
        <template #label>
          <span class="tab-label"><el-icon><Service /></el-icon>经典问答</span>
        </template>
        <DeepSeek v-if="activeTab === 'classic'" />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { ChatDotRound, Service } from '@element-plus/icons-vue'
import AiChat from '@/views/sys/ai/chat/index.vue'
import DeepSeek from '@/views/sys/deepseek/index.vue'

// 默认进入 AEC 智能问答；切 Tab 时惰性渲染，避免同时初始化两套会话/API。
const activeTab = ref('aec')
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
