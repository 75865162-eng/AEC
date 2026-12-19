<template>
  <div class="proc" :class="status">
    <button type="button" class="proc-head" @click="$emit('toggle')">
      <span class="proc-state" :class="status">
        <span v-if="status === 'running'" class="ring"></span>
        <el-icon v-else-if="status === 'error'"><WarningFilled /></el-icon>
        <el-icon v-else-if="status === 'stopped'"><VideoPause /></el-icon>
        <el-icon v-else><Check /></el-icon>
      </span>
      <span class="proc-title">{{ title || fallbackTitle }}</span>
      <span v-if="toolCount" class="proc-chip">{{ toolCount }} 个工具</span>
      <span v-if="elapsed" class="proc-chip ghost">{{ durationText(elapsed) }}</span>
      <el-icon class="proc-chev" :class="{ rot: open }"><ArrowDown /></el-icon>
    </button>

    <div v-show="open" class="proc-body">
      <ol class="steps">
        <li v-for="(s, i) in steps" :key="s.id || i" class="step" :class="s.status">
          <span class="step-dot"></span>
          <div class="step-main">
            <div class="step-row">
              <span class="step-text" :title="s.meta && s.meta.name ? s.meta.name : ''">{{ s.title }}</span>
              <span v-if="s.meta && s.meta.method" class="m" :class="String(s.meta.method).toLowerCase()">{{ s.meta.method }}</span>
              <span v-if="s.detail" class="step-detail">{{ s.detail }}</span>
              <span v-if="s.ts" class="step-time">{{ s.ts }}</span>
            </div>
            <div v-if="s.args" class="step-io">
              <button type="button" class="io-toggle" @click="s.openArgs = !s.openArgs">
                <el-icon :class="{ rot: s.openArgs }"><CaretRight /></el-icon>
                <span>调用参数</span>
              </button>
              <pre v-show="s.openArgs">{{ s.args }}</pre>
            </div>
            <div v-if="s.result" class="step-io">
              <button type="button" class="io-toggle" @click="s.openResult = !s.openResult">
                <el-icon :class="{ rot: s.openResult }"><CaretRight /></el-icon>
                <span>返回结果</span>
                <span v-if="s.resultSummary" class="io-sum">· {{ s.resultSummary }}</span>
              </button>
              <pre v-show="s.openResult">{{ s.result }}</pre>
            </div>
          </div>
        </li>
      </ol>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue';
import { ArrowDown, CaretRight, Check, WarningFilled, VideoPause } from '@element-plus/icons-vue';

const props = defineProps({
  steps: { type: Array, default: () => [] },
  title: { type: String, default: '' },
  status: { type: String, default: 'done' }, // running | done | error | stopped
  toolCount: { type: Number, default: 0 },
  elapsed: { type: Number, default: 0 },
  open: { type: Boolean, default: false },
});
defineEmits(['toggle']);

const fallbackTitle = computed(() => {
  if (props.status === 'running') return '执行过程';
  if (props.status === 'error') return '执行出错';
  if (props.status === 'stopped') return '已停止';
  return '执行完成';
});

function durationText(ms) {
  if (!ms || ms < 0) return '';
  if (ms < 1000) return `${ms}ms`;
  if (ms < 60000) return `${(ms / 1000).toFixed(1)}s`;
  const m = Math.floor(ms / 60000);
  const s = Math.round((ms % 60000) / 1000);
  return `${m}m${s ? ' ' + s + 's' : ''}`;
}
</script>

<style scoped>
.proc {
  border: 1px solid var(--ai-line, #e8eaee);
  border-radius: 12px;
  background: var(--ai-surface, #fff);
  margin-bottom: 10px;
  overflow: hidden;
}
.proc-head {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 12px;
  background: none;
  border: 0;
  cursor: pointer;
  text-align: left;
  font-size: 12.5px;
  color: var(--ai-text-2, #5f6672);
  transition: background 0.15s;
}
.proc-head:hover { background: var(--ai-bg, #f6f7f9); }
.proc-state {
  width: 16px;
  height: 16px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 16px;
  border-radius: 50%;
  font-size: 12px;
}
.proc-state.done { color: #16a34a; }
.proc-state.error { color: #dc2626; }
.proc-state.stopped { color: #b45309; }
.proc-state.running { color: var(--ai-brand, #ff7315); }
.ring {
  width: 12px;
  height: 12px;
  border-radius: 50%;
  border: 2px solid rgba(255, 115, 21, 0.22);
  border-top-color: var(--ai-brand, #ff7315);
  animation: spin 0.8s linear infinite;
}
.proc-title {
  font-weight: 500;
  color: var(--ai-text, #1f2329);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.proc-chip {
  flex: 0 0 auto;
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--ai-brand-soft, #fff3e9);
  color: #c2410c;
  font-variant-numeric: tabular-nums;
}
.proc-chip.ghost { background: transparent; color: var(--ai-text-3, #8b929e); border: 1px solid var(--ai-line, #e8eaee); }
.proc-chev { margin-left: auto; color: var(--ai-text-3, #8b929e); transition: transform 0.2s; }
.proc-chev.rot { transform: rotate(180deg); }

.proc-body {
  border-top: 1px solid var(--ai-line, #e8eaee);
  padding: 10px 12px 8px 14px;
  background: linear-gradient(180deg, rgba(246, 247, 249, 0.65), rgba(255, 255, 255, 0));
  max-height: 320px;
  overflow: auto;
}
html.dark .proc-body { background: linear-gradient(180deg, rgba(255, 255, 255, 0.02), transparent); }

.steps { list-style: none; margin: 0; padding: 0; }
.step {
  position: relative;
  display: flex;
  gap: 10px;
  padding: 0 0 12px 0;
}
.step:last-child { padding-bottom: 0; }
.step::before {
  content: '';
  position: absolute;
  left: 4px;
  top: 12px;
  bottom: 0;
  width: 1px;
  background: var(--ai-line, #e8eaee);
}
.step:last-child::before { display: none; }
.step-dot {
  width: 9px;
  height: 9px;
  margin-top: 5px;
  flex: 0 0 9px;
  border-radius: 50%;
  background: #c8ccd4;
  box-shadow: 0 0 0 3px var(--ai-surface, #fff);
  z-index: 1;
}
.step.running .step-dot { background: var(--ai-brand, #ff7315); animation: pulse 1.1s ease-in-out infinite; }
.step.done .step-dot { background: #22c55e; }
.step.error .step-dot { background: #ef4444; }
.step-main { min-width: 0; flex: 1; }
.step-row { display: flex; align-items: baseline; flex-wrap: wrap; gap: 6px; font-size: 12.5px; line-height: 1.55; }
.step-text { color: var(--ai-text, #1f2329); word-break: break-word; }
.step-detail { color: var(--ai-text-3, #8b929e); font-size: 11.5px; }
.step-time { margin-left: auto; color: var(--ai-text-3, #8b929e); font-size: 11px; font-variant-numeric: tabular-nums; }
.m {
  font-size: 10.5px;
  font-weight: 700;
  letter-spacing: 0.4px;
  padding: 0 5px;
  border-radius: 4px;
  color: #0369a1;
  background: #e0f2fe;
}
.m.post, .m.put, .m.patch { color: #a16207; background: #fef3c7; }
.m.delete { color: #b91c1c; background: #fee2e2; }
.step-io { margin-top: 4px; }
.io-toggle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: none;
  padding: 1px 0;
  font-size: 11.5px;
  color: var(--ai-text-3, #8b929e);
  cursor: pointer;
}
.io-toggle:hover { color: var(--ai-brand, #ff7315); }
.io-toggle .el-icon { transition: transform 0.16s; font-size: 11px; }
.io-toggle .el-icon.rot { transform: rotate(90deg); }
.io-sum { color: var(--ai-text-2, #5f6672); }
.step-io pre {
  margin: 4px 0 0;
  padding: 8px 10px;
  background: var(--ai-code-bg, #f6f7f9);
  border: 1px solid var(--ai-line, #e8eaee);
  border-radius: 8px;
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--ai-text-2, #5f6672);
  max-height: 180px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
  font-family: 'SF Mono', Menlo, Consolas, monospace;
}

@keyframes spin { to { transform: rotate(360deg); } }
@keyframes pulse { 0%, 100% { box-shadow: 0 0 0 3px rgba(255, 115, 21, 0.14); } 50% { box-shadow: 0 0 0 5px rgba(255, 115, 21, 0.05); } }
@media (prefers-reduced-motion: reduce) {
  .ring, .step.running .step-dot { animation: none; }
}
</style>
