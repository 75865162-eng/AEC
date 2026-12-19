<template>
  <div class="deepseek-app ai-assistant" :class="{ 'drawer-mode': drawerMode, 'product-mode': isProduct, 'side-open': sideOpen }">
    <!-- 顶部栏 -->
    <header v-if="!isProduct" class="ai-head">
      <div class="head-left">
        <div class="brand">
          <div class="brand-mark"><span>AI</span></div>
          <div class="brand-text">
            <div class="brand-title">AI 运营助手</div>
            <div class="brand-sub">
              <span class="live-dot" :class="{ off: !agentMode }"></span>
              {{ agentMode ? 'Agent 就绪 · 可查业务数据' : '问答模式 · 基于页面帮助文档' }}
            </div>
          </div>
        </div>
      </div>
      <div class="head-right">
        <span v-if="pageTitle" class="page-chip" :title="pageTitle">{{ pageTitle }}</span>
        <button v-if="drawerMode || narrow" class="icon-btn" title="历史会话" @click="sideOpen = !sideOpen">
          <el-icon><Clock /></el-icon>
        </button>
        <button class="icon-btn" title="新对话" @click="newSession">
          <el-icon><Plus /></el-icon>
        </button>
        <button v-if="drawerMode" class="icon-btn" title="关闭" @click="emit('close')">
          <el-icon><Close /></el-icon>
        </button>
      </div>
    </header>

    <div class="ai-body">
      <!-- 会话侧栏 -->
      <aside v-if="!isProduct" class="ai-side" :class="{ 'is-open': sideOpen }">
        <div class="side-head">
          <span class="side-title">历史会话</span>
          <button class="icon-btn sm" title="新对话" @click="newSession">
            <el-icon><Plus /></el-icon>
          </button>
        </div>
        <el-input
          v-model="sessionKeyword"
          class="side-search"
          size="small"
          clearable
          placeholder="搜索会话标题"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <div v-loading="sidebarLoading" class="side-list">
          <div v-for="g in groupedSessions" :key="g.key" class="side-group">
            <div class="side-group-title">{{ g.label }}</div>
            <button
              v-for="s in g.items"
              :key="s.id"
              class="side-item"
              :class="{ active: s.id === sessionid }"
              @click="openSession(s)"
            >
              <span class="side-item-title">{{ s.title }}</span>
              <span class="side-item-meta">
                <span>{{ s.count }} 条</span>
                <span>{{ s.timeText }}</span>
              </span>
              <span class="side-del" title="删除会话" @click.stop="removeSession(s)">
                <el-icon><Delete /></el-icon>
              </span>
            </button>
          </div>
          <div v-if="!groupedSessions.length" class="side-empty">
            <el-icon><ChatDotRound /></el-icon>
            <span>{{ sessionKeyword ? '没有匹配的会话' : '暂无历史会话' }}</span>
          </div>
        </div>
        <div class="side-foot">
          <button class="side-new" @click="newSession">
            <el-icon><Plus /></el-icon>
            <span>新建对话</span>
          </button>
        </div>
      </aside>

      <div class="ai-col">
        <!-- 聊天区 -->
        <main
          ref="scrollRef"
          class="messages-wrapper ai-main"
          :class="{ 'product-messages-wrapper': isProduct }"
          @scroll="onScroll"
        >
          <div class="ai-scroll">
            <!-- 欢迎页 -->
            <section v-if="showWelcome && !isProduct" class="welcome">
              <div class="welcome-mark"><span>AI</span></div>
              <h1 class="welcome-title">你好，我是 AEC 运营助手</h1>
              <p class="welcome-sub">用一句话查库存、看销量、诊断广告、核算利润，也能解释当前页面的用法与字段含义。</p>
              <div v-if="pageTitle" class="ctx-line">
                <el-icon><Link /></el-icon>
                <span>已关联当前页面 <b>{{ pageTitle }}</b></span>
              </div>

              <div class="cards">
                <button v-for="c in capabilities" :key="c.title" class="card" @click="usePrompt(c.prompt)">
                  <span class="card-ico"><el-icon><component :is="c.icon" /></el-icon></span>
                  <span class="card-body">
                    <span class="card-title">{{ c.title }}</span>
                    <span class="card-desc">{{ c.desc }}</span>
                    <span class="card-q">{{ c.prompt }}</span>
                  </span>
                </button>
              </div>

              <div class="chips-label">试试这样问</div>
              <div class="chips">
                <button v-for="q in suggestions" :key="q" class="chip" @click="usePrompt(q)">{{ q }}</button>
              </div>

              <template v-if="quickPhrases.length">
                <div class="chips-label">常用问题</div>
                <div class="chips">
                  <button
                    v-for="k in quickPhrases"
                    :key="k.id || k.content"
                    class="chip ghost"
                    @click="usePrompt(k.content)"
                  >{{ k.content }}</button>
                </div>
              </template>
            </section>

            <div v-if="showWelcome && isProduct" class="product-empty">
              <span class="typing"><span></span><span></span><span></span></span>
              <span>正在准备商品数据…</span>
            </div>

            <!-- 历史消息 -->
            <article v-for="item in messages" :key="item.id" class="msg" :class="item.role">
              <div v-if="item.role === 'assistant'" class="msg-avatar ai"><span>AI</span></div>
              <div class="msg-main">
                <div class="msg-head">
                  <span v-if="item.role !== 'user'" class="msg-who">AEC 助手</span>
                  <span class="msg-time">{{ timeText(item.created_time) }}</span>
                  <span v-if="item.elapsedMs" class="msg-time">· {{ durationText(item.elapsedMs) }}</span>
                  <span v-if="item.stopped" class="msg-tag">已停止</span>
                  <span v-if="item.error" class="msg-tag error">失败</span>
                </div>

                <div v-if="item.role === 'user'" class="user-bubble">{{ item.content }}</div>

                <template v-else>
                  <div v-if="item.reasoning" class="reason">
                    <button class="reason-head" @click="item.showReasoning = !item.showReasoning">
                      <el-icon><MagicStick /></el-icon>
                      <span>思考过程</span>
                      <span class="reason-meta">{{ item.reasoning.length }} 字</span>
                      <el-icon class="chev" :class="{ rot: item.showReasoning }"><ArrowDown /></el-icon>
                    </button>
                    <div v-if="item.showReasoning" class="reason-body">
                      <MarkdownRenderer :content="item.reasoning" />
                    </div>
                  </div>

                  <AgentProcess
                    v-if="item.steps && item.steps.length"
                    :steps="item.steps"
                    :status="item.procStatus"
                    :tool-count="item.toolCount"
                    :elapsed="item.elapsedMs"
                    :open="item.panelOpen"
                    @toggle="item.panelOpen = !item.panelOpen"
                  />

                  <div class="answer" :class="{ error: item.error }">
                    <MarkdownRenderer :content="item.content" />
                  </div>

                  <div class="msg-actions">
                    <button @click="copyText(item.content, '回答')">
                      <el-icon><CopyDocument /></el-icon><span>复制全文</span>
                    </button>
                  </div>
                </template>
              </div>
              <div v-if="item.role === 'user'" class="msg-avatar me"><span>我</span></div>
            </article>

            <!-- 实时消息 -->
            <article v-if="live.active" class="msg assistant live">
              <div class="msg-avatar ai"><span>AI</span></div>
              <div class="msg-main">
                <div class="msg-head">
                  <span class="msg-who">AEC 助手</span>
                  <span class="msg-time">{{ live.phase || '正在处理' }}</span>
                  <span v-if="live.elapsed" class="msg-time">· {{ durationText(live.elapsed) }}</span>
                </div>

                <div v-if="live.reasoning" class="reason">
                  <button class="reason-head" @click="live.showReasoning = !live.showReasoning">
                    <el-icon><MagicStick /></el-icon>
                    <span>思考过程</span>
                    <span class="reason-meta">{{ live.reasoning.length }} 字</span>
                    <el-icon class="chev" :class="{ rot: live.showReasoning }"><ArrowDown /></el-icon>
                  </button>
                  <div v-if="live.showReasoning" class="reason-body">
                    <MarkdownRenderer :content="live.reasoning" />
                  </div>
                </div>

                <AgentProcess
                  v-if="live.steps.length"
                  :steps="live.steps"
                  :status="live.error ? 'error' : 'running'"
                  :tool-count="live.toolCount"
                  :elapsed="live.elapsed"
                  :open="live.panelOpen"
                  @toggle="live.panelOpen = !live.panelOpen"
                />

                <div v-if="live.content" class="answer">
                  <MarkdownRenderer :content="live.content" />
                  <span class="caret"></span>
                </div>
                <div v-else-if="!live.steps.length" class="typing">
                  <span></span><span></span><span></span>
                </div>
                <div v-if="live.error" class="live-error">{{ live.error }}</div>
              </div>
            </article>
          </div>
        </main>

        <button v-if="showScrollBtn" class="to-bottom" title="回到最新" @click="scrollToBottom(true)">
          <el-icon><ArrowDown /></el-icon>
        </button>

        <!-- 输入区 -->
      <footer class="composer-zone" :class="{ 'product-input-area': isProduct }">
        <div class="composer" :class="{ focused: composerFocus, busy: isLoading }">
          <textarea
            ref="textareaRef"
            v-model="message"
            class="composer-input"
            rows="1"
            :placeholder="placeholder"
            :disabled="isProduct && isLoading"
            @focus="composerFocus = true"
            @blur="composerFocus = false"
            @keydown.enter.exact="onEnter"
          ></textarea>

          <div class="composer-bar">
            <div class="bar-left">
              <div v-if="!isProduct" class="seg">
                <button :class="{ on: agentMode }" @click="setAgent(true)">
                  <el-icon><MagicStick /></el-icon><span>Agent</span>
                </button>
                <button :class="{ on: !agentMode }" @click="setAgent(false)">
                  <span>问答</span>
                </button>
              </div>
              <el-select v-model="search_model" size="small" class="model-select" popper-class="ai-model-pop">
                <el-option label="GPT-6.1 Terra" value="gpt-6.1-terra" />
              </el-select>
              <label v-if="!agentMode && !isProduct" class="stream-toggle" title="流式读取：边生成边显示">
                <el-switch v-model="streamEnabled" size="small" />
                <span>流式</span>
              </label>
            </div>

            <div class="bar-right">
              <span class="kbd-hint">Enter 发送 · Shift + Enter 换行</span>
              <button
                v-if="isProduct"
                class="ghost-btn"
                :disabled="!messages.length || isLoading"
                title="清空历史消息"
                @click="handleClearHistory"
              >
                <el-icon><Delete /></el-icon><span>清空</span>
              </button>
              <button v-if="isLoading" class="send-btn stop" @click="handleStop">
                <el-icon><VideoPause /></el-icon><span>停止</span>
              </button>
              <button v-else class="send-btn" :disabled="!message.trim()" @click="handleSubmit">
                <el-icon><Promotion /></el-icon><span>发送</span>
              </button>
            </div>
          </div>
        </div>
        <div class="composer-note">AI 生成内容仅供参考，涉及金额、库存与权限请以系统实际数据为准。</div>
      </footer>

      <div v-if="sideOpen && (drawerMode || narrow)" class="side-mask" @click="sideOpen = false"></div>
      </div>
    </div>
  </div>
</template>
<script setup>
import { ref, reactive, computed, watch, nextTick, onMounted, onBeforeUnmount } from 'vue';
import { useRoute } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import {
  Plus, Promotion, Delete, Search, Clock, ChatDotRound, DataAnalysis, TrendCharts,
  QuestionFilled, CopyDocument, VideoPause, ArrowDown, MagicStick, Close, Coin, Link
} from '@element-plus/icons-vue';
import deepseekApi from '@/api/sys/tool/deepseekApi.js';
import { listDictsByCode } from '@/api/sys/admin/dict.js';
import { getHelpDocByPath } from '@/api/sys/admin/helpDoc.js';
import MarkdownRenderer from './components/MarkdownRenderer.vue';
import AgentProcess from './components/AgentProcess.vue';

const emit = defineEmits(['change', 'close']);
const props = defineProps({
  innerType: { type: String, default: 'deepseek' },
  drawerMode: { type: Boolean, default: false }
});

const route = useRoute();
const isProduct = computed(() => props.innerType === 'product');

/* ---------------- 基础状态 ---------------- */
const message = ref('');
const messages = ref([]);
const sessionid = ref(null);
const search_model = ref(localStorage.getItem('aec.ai.model') || 'gpt-6.1-terra');
const isLoading = ref(false);
const sessions = ref([]);
const searchKeys = ref([]);
const streamEnabled = ref(true);
const agentMode = ref(localStorage.getItem('aec.ai.agent') !== '0');
const sideOpen = ref(false);
const sessionKeyword = ref('');
const sidebarLoading = ref(false);
const composerFocus = ref(false);
const textareaRef = ref(null);
const scrollRef = ref(null);
const stickToBottom = ref(true);
const showScrollBtn = ref(false);
const narrow = ref(false);
let narrowMq = null;
const onNarrowChange = (e) => { narrow.value = e.matches; };

// 实时回答（流式渲染，结束后落为一条消息）
const live = reactive({
  active: false,
  content: '',
  reasoning: '',
  steps: [],
  toolCount: 0,
  startedAt: 0,
  elapsed: 0,
  phase: '',
  error: '',
  hasContent: false,
  panelOpen: true,
  showReasoning: false
});

let abortController = null;
let ticker = null;
let helpDocLibrary = null;
let runSeq = 0;

const pageTitle = computed(() => route?.meta?.title || '');
const showWelcome = computed(() => !messages.value.length && !live.active);
const placeholder = computed(() => {
  if (isProduct.value) return '输入你的问题，AI 将结合商品数据给出分析…';
  return agentMode.value
    ? '问问库存、销量、广告、利润，或当前页面怎么操作…'
    : '输入问题，AI 将基于当前页面帮助文档回答…';
});

/* ---------------- 工具函数 ---------------- */
function uid() {
  return Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
}
function nowClock() {
  const d = new Date();
  return [d.getHours(), d.getMinutes(), d.getSeconds()].map(n => String(n).padStart(2, '0')).join(':');
}
// 后端时间为 `yyyy-MM-dd HH:mm:ss`，Safari 对空格分隔解析不稳，统一转 ISO
function toDate(value) {
  if (!value) return null;
  if (value instanceof Date) return isNaN(value.getTime()) ? null : value;
  if (typeof value === 'number') return new Date(value);
  let str = String(value);
  if (/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}/.test(str)) str = str.replace(' ', 'T');
  const d = new Date(str);
  return isNaN(d.getTime()) ? null : d;
}
function timeText(value) {
  const d = toDate(value);
  if (!d) return '';
  const now = new Date();
  const sameDay = d.toDateString() === now.toDateString();
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
  if (sameDay) return hm;
  const md = `${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  return d.getFullYear() === now.getFullYear() ? `${md} ${hm}` : `${d.getFullYear()}-${md}`;
}
function shortTime(value) {
  const d = toDate(value);
  if (!d) return '';
  const now = new Date();
  if (d.toDateString() === now.toDateString()) {
    return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
  }
  return `${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}
function durationText(ms) {
  if (!ms || ms < 0) return '';
  if (ms < 1000) return `${ms}ms`;
  if (ms < 60000) return `${(ms / 1000).toFixed(1)}s`;
  const m = Math.floor(ms / 60000);
  const s = Math.round((ms % 60000) / 1000);
  return `${m}m${s ? ' ' + s + 's' : ''}`;
}
function prettyJson(raw) {
  if (raw == null || raw === '') return '';
  try {
    const obj = typeof raw === 'string' ? JSON.parse(raw) : raw;
    return JSON.stringify(obj, null, 2);
  } catch (e) {
    return String(raw);
  }
}
// 工具返回结果：同时给出「摘要」与可展开的明细
function summarizeToolResult(raw) {
  if (raw == null || raw === '') return { ok: true, summary: '无返回内容', text: '' };
  let parsed = null;
  try {
    parsed = typeof raw === 'string' ? JSON.parse(raw) : raw;
  } catch (e) {
    parsed = null;
  }
  if (parsed && typeof parsed === 'object') {
    const ok = parsed.success !== false && !parsed.error;
    const data = parsed.data !== undefined ? parsed.data : parsed;
    let summary = ok ? '查询成功' : (parsed.error || parsed.message || '执行失败');
    if (data && Array.isArray(data.records)) {
      summary = `共 ${data.total != null ? data.total : data.records.length} 条记录`;
    } else if (Array.isArray(data)) {
      summary = `共 ${data.length} 条记录`;
    } else if (parsed.message) {
      summary = parsed.message;
    }
    let text = typeof data === 'string' ? data : JSON.stringify(data, null, 2);
    if (text && text.length > 4000) text = text.slice(0, 4000) + '\n…（已截断）';
    return { ok, summary: String(summary).slice(0, 60), text: text || '' };
  }
  const text = String(raw);
  return {
    ok: true,
    summary: text.length > 60 ? text.slice(0, 60) + '…' : text,
    text: text.length > 4000 ? text.slice(0, 4000) + '\n…（已截断）' : text
  };
}

/* ---------------- 欢迎页内容 ---------------- */
const capabilities = computed(() => {
  const page = pageTitle.value;
  return [
    {
      icon: DataAnalysis,
      title: '经营数据',
      desc: '库存 · 销量 · 订单',
      prompt: '帮我盘点当前库存预警的 SKU，并按补货优先级排序'
    },
    {
      icon: TrendCharts,
      title: '广告诊断',
      desc: '花费 · ACOS · 投放',
      prompt: '本月广告 ACOS 最高的 5 个 SKU 是哪些？给出优化建议'
    },
    {
      icon: Coin,
      title: '利润核算',
      desc: 'SKU 利润 · 结算差异',
      prompt: '哪些 SKU 最近 30 天利润率为负？列出主要原因'
    },
    {
      icon: QuestionFilled,
      title: '系统操作',
      desc: '页面用法 · 字段答疑',
      prompt: page ? `「${page}」这个页面怎么操作？关键字段分别代表什么？` : '这个系统的商品和库存应该怎么维护？'
    }
  ];
});

// 后端 getKey 返回的是最近提问，过滤掉测试脏数据/过短内容，避免「234」「你是谁」混进常用问题
const quickPhrases = computed(() => {
  const seen = new Set();
  return searchKeys.value.filter((k) => {
    const text = String(k.content || '').trim();
    if (text.length < 4 || /^\d+$/.test(text) || seen.has(text)) return false;
    seen.add(text);
    return true;
  }).slice(0, 6);
});

const suggestions = computed(() => {
  const base = [
    '今天有哪些 SKU 库存低于安全水位？',
    '近 7 天销量趋势怎么样？',
    '哪些广告活动在花钱但没有转化？',
    '帮我总结本周需要重点关注的经营异常'
  ];
  if (pageTitle.value) base.unshift(`「${pageTitle.value}」页面怎么用？`);
  return base.slice(0, 5);
});

/* ---------------- 会话列表 ---------------- */
function normalizeSession(s) {
  const msgs = Array.isArray(s.messages) ? s.messages : [];
  return {
    ...s,
    title: s.title || '新会话',
    messages: msgs,
    count: msgs.length,
    _time: s.opttime || s.createtime,
    timeText: shortTime(s.opttime || s.createtime)
  };
}

function loadSessions() {
  sidebarLoading.value = true;
  return deepseekApi.getSession()
    .then(res => {
      sessions.value = (res.data || []).map(normalizeSession);
    })
    .catch(() => {})
    .finally(() => { sidebarLoading.value = false; });
}

const groupedSessions = computed(() => {
  const kw = sessionKeyword.value.trim().toLowerCase();
  const now = new Date();
  const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const buckets = [
    { key: 'today', label: '今天', items: [] },
    { key: 'yesterday', label: '昨天', items: [] },
    { key: 'week', label: '近 7 天', items: [] },
    { key: 'older', label: '更早', items: [] }
  ];
  const sorted = [...sessions.value].sort((a, b) => (toDate(b._time)?.getTime() || 0) - (toDate(a._time)?.getTime() || 0));
  for (const s of sorted) {
    if (kw && !String(s.title).toLowerCase().includes(kw)) continue;
    const t = toDate(s._time)?.getTime() || 0;
    const idx = t >= startOfToday ? 0
      : t >= startOfToday - 86400000 ? 1
        : t >= startOfToday - 7 * 86400000 ? 2 : 3;
    buckets[idx].items.push(s);
  }
  return buckets.filter(b => b.items.length);
});

function toMessage(m) {
  const role = m.role === 'system' ? 'user' : (m.role || 'assistant');
  return {
    id: m.message_id || m.id || uid(),
    role,
    content: m.content || '',
    reasoning: m.reasoning_content || m.reasoningContent || m.reasoning || '',
    created_time: m.createtime || m.created_time || m.createTime || new Date(),
    showReasoning: false,
    steps: null,
    panelOpen: false
  };
}

function openSession(s) {
  runSeq += 1;
  if (abortController) {
    abortController.abort();
    abortController = null;
  }
  stopTicker();
  isLoading.value = false;
  resetLive();
  sessionid.value = s.id;
  messages.value = (s.messages || []).map(toMessage).filter(m => m.content);
  sideOpen.value = false;
  nextTick(() => scrollToBottom(true));
}

function newSession() {
  runSeq += 1;
  if (abortController) {
    abortController.abort();
    abortController = null;
  }
  stopTicker();
  resetLive();
  isLoading.value = false;
  messages.value = [];
  sessionid.value = null;
  sideOpen.value = false;
  nextTick(() => {
    autosize();
    textareaRef.value?.focus();
  });
}

function removeSession(s) {
  ElMessageBox.confirm('删除后该会话的历史消息将无法恢复，确定删除？', '删除会话', {
    type: 'warning',
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    confirmButtonClass: 'el-button--danger'
  }).then(() => {
    deepseekApi.deleteSession(s.id).then(() => {
      sessions.value = sessions.value.filter(item => item.id !== s.id);
      if (sessionid.value === s.id) newSession();
      ElMessage.success('会话已删除');
    }).catch(() => ElMessage.error('删除失败，请稍后重试'));
  }).catch(() => {});
}

/* ---------------- 发送与流式处理 ---------------- */
function usePrompt(text) {
  if (!text) return;
  sendMessage(text);
}

function onEnter(e) {
  if (!e) return;
  // 中文输入法确认候选词时不发送，也不阻止默认行为
  if (e.isComposing || e.keyCode === 229) return;
  e.preventDefault();
  handleSubmit();
}

function handleSubmit() {
  if (isLoading.value) return;
  const text = message.value.trim();
  if (!text) return;
  sendMessage(text);
}

function sendMessage(text, opts = {}) {
  if (isLoading.value) return;
  if (opts.pushUser !== false) {
    messages.value.push({ id: uid(), role: 'user', content: text, created_time: new Date() });
  }
  message.value = '';
  stickToBottom.value = true;
  isLoading.value = true;
  const seq = ++runSeq;
  nextTick(() => {
    autosize();
    scrollToBottom(true);
  });

  const payload = { messages: [] };
  if (!sessionid.value) {
    const history = messages.value.filter(m => m.role === 'user' || (m.role === 'assistant' && m.content && !m.error));
    payload.messages = history.map(m => ({ role: m.role, content: m.content }));
  } else {
    // 会话已存在：后端会从库里加载历史，只发送本轮新消息，避免上下文重复
    payload.messages = [{ role: 'user', content: text }];
  }

  applyDefaults(payload);
  buildContext(payload).then(() => {
    if (seq !== runSeq) return;
    if (agentMode.value && !isProduct.value) {
      runAgent(payload);
    } else if (streamEnabled.value) {
      runStream(payload);
    } else {
      runSync(payload);
    }
  });
}

// 与后端 DTO 对齐的公共参数（原实现散落在各 submit 中）
function applyDefaults(payload) {
  Object.assign(payload, {
    model: search_model.value,
    frequencyPenalty: 0,
    maxTokens: 4096,
    presencePenalty: 0,
    responseFormat: { type: 'json_object' },
    stop: null,
    stream: true,
    streamOptions: null,
    temperature: 1,
    topP: 1,
    tools: null,
    toolChoice: 'none',
    logprobs: false,
    topLogprobs: null,
    sessionId: payload.sessionId || sessionid.value || null
  });
  return payload;
}

async function buildContext(payload) {
  const currentPath = window.location.hash ? window.location.hash.substring(1) : window.location.pathname;
  const title = pageTitle.value;
  payload.currentPage = currentPath;
  payload.pageTitle = title;
  try {
    const [helpDocs, currentHelpDoc] = await Promise.all([
      loadHelpDocLibrary(),
      loadCurrentPageHelpDoc(currentPath)
    ]);
    if (helpDocs) {
      payload.helpDocLibrary = JSON.stringify(helpDocs);
      const currentHelp = helpDocs.find(d => d.name === title);
      if (currentHelp && currentHelp.value) payload.helpDocUrl = currentHelp.value;
    }
    if (currentHelpDoc) payload.currentHelpDoc = JSON.stringify(currentHelpDoc);
  } catch (e) {
    console.warn('[AI助手] 页面帮助文档加载失败', e);
  }
  return payload;
}

function resetLive() {
  live.active = false;
  live.content = '';
  live.reasoning = '';
  live.steps = [];
  live.toolCount = 0;
  live.startedAt = 0;
  live.elapsed = 0;
  live.phase = '';
  live.error = '';
  live.hasContent = false;
  live.panelOpen = true;
  live.showReasoning = false;
}

function startTicker() {
  stopTicker();
  ticker = setInterval(() => {
    if (live.active && live.startedAt) live.elapsed = Date.now() - live.startedAt;
  }, 500);
}
function stopTicker() {
  if (ticker) {
    clearInterval(ticker);
    ticker = null;
  }
}

function pushStep(step) {
  const last = live.steps[live.steps.length - 1];
  if (last && step.dedupeKey && last.dedupeKey === step.dedupeKey) {
    if (step.ts) last.ts = step.ts;
    if (step.detail) last.detail = step.detail;
    return last;
  }
  const item = { id: uid(), status: 'done', ts: nowClock(), ...step };
  live.steps.push(item);
  if (live.steps.length > 60) live.steps.shift();
  return item;
}

function cleanAiResponse(message) {
  const raw = String(message || '').replace(/^第\d+轮:\s*/, '').trim();
  if (!raw) return '';
  if (/无内容/.test(raw)) return /包含工具调用/.test(raw) ? '已发起工具调用' : '';
  const len = /内容\s*(\d+)\s*字/.exec(raw);
  if (len) return `输出 ${len[1]} 字`;
  return raw.length > 48 ? raw.slice(0, 48) + '…' : raw;
}

function handleAgentEvent(p) {
  if (!p || typeof p !== 'object') return;
  if (p.id) sessionid.value = p.id;

  // 状态事件：只更新阶段文案 + 关键里程碑，避免把同一句话重复堆进时间线
  if (p.type === 'status') {
    const msg = String(p.message || '').replace(/[.。]+$/, '').trim();
    if (msg) live.phase = msg;
    if (p.status === 'selecting_tools') {
      pushStep({ kind: 'status', title: '分析问题，选择可用工具', dedupeKey: 'selecting_tools' });
    } else if (p.status === 'thinking') {
      pushStep({ kind: 'status', title: msg || '模型思考中', dedupeKey: 'thinking:' + msg });
    }
    return;
  }

  if (p.type === 'ai_calling') {
    const raw = String(p.message || '');
    const round = /第(\d+)轮/.exec(raw);
    pushStep({
      kind: 'model',
      title: round ? `第 ${round[1]} 轮 · 调用模型` : '调用模型',
      detail: search_model.value,
      status: 'running',
      dedupeKey: round ? 'model:' + round[1] : 'model:' + Date.now()
    });
    live.phase = '模型推理中';
    return;
  }

  if (p.type === 'ai_response') {
    const last = [...live.steps].reverse().find(s => s.kind === 'model' && s.status === 'running');
    if (last) {
      last.status = 'done';
      last.detail = cleanAiResponse(p.message) || last.detail;
    }
    return;
  }

  if (p.type === 'tool_call') {
    live.toolCount += 1;
    const name = p.function_description || p.function_name || '工具';
    pushStep({
      kind: 'tool',
      title: `调用 · ${name}`,
      detail: p.endpoint || p.function_name,
      meta: { method: p.method, endpoint: p.endpoint, service: p.service, module: p.module, name: p.function_name },
      args: prettyJson(p.arguments),
      status: 'running',
      dedupeKey: 'tool:' + uid()
    });
    live.phase = `正在执行：${name}`;
    return;
  }

  if (p.type === 'tool_result') {
    let step = [...live.steps].reverse().find(s => s.kind === 'tool' && s.status === 'running');
    if (!step) {
      step = pushStep({
        kind: 'tool',
        title: `调用 · ${p.function_name || '工具'}`,
        detail: p.endpoint || p.function_name,
        meta: { endpoint: p.endpoint, name: p.function_name },
        status: 'running',
        dedupeKey: 'tool:' + uid()
      });
    }
    const r = summarizeToolResult(p.result);
    step.status = r.ok ? 'done' : 'error';
    step.result = r.text;
    step.resultSummary = r.summary;
    return;
  }

  if (p.type === 'error') {
    const detail = p.detail ? `：${p.detail}` : '';
    live.error = `${p.message || 'AI 调用失败'}${detail}`;
    pushStep({ kind: 'error', title: live.error, status: 'error', dedupeKey: 'error:' + uid() });
    live.phase = '执行出错';
    return;
  }

  if (p.reasoning) {
    live.reasoning += p.reasoning;
    return;
  }

  if (p.content && p.content !== '[DONE]') {
    if (!live.hasContent) {
      live.hasContent = true;
      live.panelOpen = false;
      live.phase = '正在生成回答';
      pushStep({ kind: 'done', title: '开始生成回答', status: 'done', dedupeKey: 'answer' });
    }
    live.content += p.content;
  }
}

function runAgent(payload) {
  payload.agentMode = true;
  resetLive();
  live.active = true;
  live.startedAt = Date.now();
  live.phase = '正在连接 AI 服务';
  isLoading.value = true;
  startTicker();

  const controller = new AbortController();
  abortController = controller;
  const seq = ++runSeq;
  let first = false;
  let finished = false;
  let flushTimer = null;

  const finish = (opts) => {
    if (finished || seq !== runSeq) return;
    finished = true;
    if (flushTimer) {
      clearTimeout(flushTimer);
      flushTimer = null;
    }
    finalizeLive(opts);
  };

  deepseekApi.searchAgentStream(payload, {
    signal: controller.signal,
    onMessage: (p) => {
      if (!first) {
        first = true;
        emit('change');
      }
      handleAgentEvent(p);
      if (live.active && stickToBottom.value && !flushTimer) {
        flushTimer = setTimeout(() => {
          flushTimer = null;
          scrollToBottom();
        }, 90);
      }
    },
    onError: (err) => finish({ error: err?.message || '网络异常，请稍后重试' }),
    onComplete: (sid) => {
      if (sid) sessionid.value = sid;
      finish({});
    },
    onAbort: () => finish({ stopped: true })
  });
}

function runStream(payload, cb) {
  resetLive();
  live.active = true;
  live.startedAt = Date.now();
  live.phase = '正在生成回答';
  live.panelOpen = false;
  isLoading.value = true;
  startTicker();

  const controller = new AbortController();
  abortController = controller;
  const seq = ++runSeq;
  let first = false;
  let finished = false;
  let flushTimer = null;

  const finish = (opts) => {
    if (finished || seq !== runSeq) return;
    finished = true;
    if (flushTimer) {
      clearTimeout(flushTimer);
      flushTimer = null;
    }
    finalizeLive(opts, cb);
  };

  deepseekApi.searchStream(payload, {
    signal: controller.signal,
    onMessage: (p) => {
      if (!first) {
        first = true;
        emit('change');
      }
      if (p.id) sessionid.value = p.id;
      if (p.reasoning) live.reasoning += p.reasoning;
      if (p.content && p.content !== '[DONE]') live.content += p.content;
      if (!flushTimer && stickToBottom.value) {
        flushTimer = setTimeout(() => {
          flushTimer = null;
          scrollToBottom();
        }, 90);
      }
    },
    onError: (err) => finish({ error: err?.message || '网络异常，请稍后重试' }),
    onComplete: (sid) => {
      if (sid) sessionid.value = sid;
      finish({});
    },
    onAbort: () => finish({ stopped: true })
  });
}

function runSync(payload) {
  payload.stream = false;
  isLoading.value = true;
  deepseekApi.search(payload).then(res => {
    const data = res.data;
    if (data?.messages?.length) {
      const last = data.messages[data.messages.length - 1];
      messages.value.push(toMessage({ ...last, created_time: new Date() }));
    }
    if (data?.id) sessionid.value = data.id;
    emit('change');
  }).catch(err => {
    messages.value.push({
      id: uid(),
      role: 'assistant',
      content: `请求失败：${err?.message || '未知错误'}`,
      created_time: new Date(),
      error: true,
      procStatus: 'error',
      panelOpen: false
    });
  }).finally(() => {
    isLoading.value = false;
    scrollToBottom(true);
  });
}

function finalizeLive({ stopped = false, error = '' } = {}, cb) {
  stopTicker();
  isLoading.value = false;
  abortController = null;

  const hasPayload = live.content || live.reasoning || live.steps.length;
  if (!hasPayload && !error && !stopped) {
    resetLive();
    return;
  }

  const content = live.content
    || (error ? `请求失败：${error}` : stopped ? '已停止生成。' : '（模型未返回内容，请重试）');
  const status = error ? 'error' : stopped ? 'stopped' : 'done';
  const msg = {
    id: uid(),
    role: 'assistant',
    content,
    reasoning: live.reasoning,
    created_time: new Date(),
    showReasoning: false,
    steps: live.steps.map(s => ({
      ...s,
      status: s.status === 'running' ? (error ? 'error' : 'done') : s.status,
      openArgs: false,
      openResult: false
    })),
    toolCount: live.toolCount,
    elapsedMs: live.startedAt ? Date.now() - live.startedAt : 0,
    stopped,
    error,
    procStatus: status,
    panelOpen: false
  };
  messages.value.push(msg);
  resetLive();
  emit('change');
  scrollToBottom(true);
  if (cb) cb(msg);
  if (!isProduct.value) loadSessions();
}

function handleStop() {
  if (abortController) {
    abortController.abort();
    abortController = null;
  } else if (isLoading.value) {
    runSeq += 1;
    isLoading.value = false;
    stopTicker();
    resetLive();
  }
}

/* ---------------- 产品分析弹窗兼容 ---------------- */
function show(dataRow, ftype, callback) {
  if (!dataRow) return;
  if (ftype === 'addMsg') {
    const text = typeof dataRow === 'string' ? dataRow : dataRow.content;
    if (!text) return;
    messages.value.push({ id: uid(), role: 'user', content: text, created_time: new Date() });
    const payload = applyDefaults({
      messages: sessionid.value
        ? [{ role: 'user', content: text }]
        : [{ role: 'system', content: String(dataRow.title || '商品数据分析') }, { role: 'user', content: text }]
    });
    nextTick(() => scrollToBottom(true));
    runStream(payload, callback);
    return;
  }
  if (ftype === 'initMsg') {
    const targetTitle = dataRow.title || '商品分析';
    loadSessions().then(() => {
      const existing = sessions.value.find(s => s.title === targetTitle && (s.messages?.length || 0) < 60);
      if (existing) {
        sessionid.value = existing.id;
        const userMessage = { id: uid(), role: 'user', content: dataRow.content, created_time: new Date() };
        messages.value = [...(existing.messages || []).map(toMessage).filter(m => m.content), userMessage];
        const payload = applyDefaults({
          messages: [{ role: 'user', content: dataRow.content }],
          sessionId: existing.id
        });
        nextTick(() => scrollToBottom(true));
        runStream(payload, callback);
      } else {
        sessionid.value = null;
        messages.value = [{ id: uid(), role: 'user', content: dataRow.content, created_time: new Date() }];
        const payload = applyDefaults({
          messages: [
            { role: 'system', content: targetTitle },
            { role: 'system', content: dataRow.content }
          ]
        });
        nextTick(() => scrollToBottom(true));
        runStream(payload, callback);
      }
    });
  }
}

function handleClearHistory() {
  const current = sessionid.value;
  if (current) {
    deepseekApi.deleteSession(current).catch(err => console.error('删除会话失败:', err));
  }
  runSeq += 1;
  if (abortController) {
    abortController.abort();
    abortController = null;
  }
  stopTicker();
  isLoading.value = false;
  messages.value = [];
  sessionid.value = null;
  resetLive();
  if (!isProduct.value) loadSessions();
}

/* ---------------- 帮助文档 ---------------- */
async function loadHelpDocLibrary() {
  if (helpDocLibrary !== null) return helpDocLibrary;
  try {
    const res = await listDictsByCode('helppage');
    if (res.data && Array.isArray(res.data)) {
      helpDocLibrary = res.data
        .filter(d => d.name && d.value)
        .map(d => ({ name: d.name, value: d.value }));
      return helpDocLibrary;
    }
  } catch (e) {
    console.warn('[AI助手] 获取帮助文档库失败:', e);
  }
  return null;
}

async function loadCurrentPageHelpDoc(path) {
  try {
    const res = await getHelpDocByPath(path);
    if (res.data) {
      return {
        docKey: res.data.docKey,
        title: res.data.title,
        content: res.data.content,
        category: res.data.category
      };
    }
  } catch (e) {
    console.warn('[AI助手] 获取当前页面帮助文档失败:', e);
  }
  return null;
}

/* ---------------- 交互与滚动 ---------------- */
function setAgent(value) {
  agentMode.value = value;
}

function autosize() {
  const el = textareaRef.value;
  if (!el) return;
  el.style.height = 'auto';
  el.style.height = Math.min(el.scrollHeight, 168) + 'px';
}

function onScroll() {
  const el = scrollRef.value;
  if (!el) return;
  stickToBottom.value = el.scrollHeight - el.scrollTop - el.clientHeight < 80;
  showScrollBtn.value = !stickToBottom.value && el.scrollHeight > el.clientHeight + 120;
}

function scrollToBottom(force = false) {
  nextTick(() => {
    const el = scrollRef.value;
    if (!el) return;
    if (force || stickToBottom.value) el.scrollTop = el.scrollHeight;
  });
}

async function copyText(text, label = '内容') {
  if (!text) return;
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text);
    } else {
      const ta = document.createElement('textarea');
      ta.value = text;
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      ta.remove();
    }
    ElMessage.success(`${label}已复制`);
  } catch (e) {
    ElMessage.error('复制失败，请手动选择文本');
  }
}

watch(message, () => nextTick(autosize));
watch(agentMode, (v) => localStorage.setItem('aec.ai.agent', v ? '1' : '0'));
watch(search_model, (v) => localStorage.setItem('aec.ai.model', v));

onMounted(() => {
  narrowMq = window.matchMedia('(max-width: 960px)');
  narrow.value = narrowMq.matches;
  narrowMq.addEventListener('change', onNarrowChange);
  autosize();
  loadSessions();
  deepseekApi.getKey()
    .then(res => { searchKeys.value = res.data || []; })
    .catch(() => {});
});

onBeforeUnmount(() => {
  if (abortController) abortController.abort();
  stopTicker();
  if (narrowMq) narrowMq.removeEventListener('change', onNarrowChange);
});

defineExpose({ show, reset: newSession, stop: handleStop });
</script>

<style scoped>
.deepseek-app.ai-assistant {
  --ai-brand: #ff7315;
  --ai-brand-2: #ff9a3d;
  --ai-brand-soft: #fff3e9;
  --ai-brand-line: #ffe0c7;
  --ai-text: #1f2329;
  --ai-text-2: #5f6672;
  --ai-text-3: #8b929e;
  --ai-line: #e8eaee;
  --ai-bg: #f6f7f9;
  --ai-surface: #ffffff;
  --ai-code-bg: #f6f7f9;
  display: flex;
  flex-direction: column;
  height: calc(100vh - 48px);
  min-height: 0;
  background: var(--ai-bg);
  color: var(--ai-text);
  position: relative;
  overflow: hidden;
  font-size: 14px;
}
.ai-assistant.drawer-mode,
.ai-assistant.product-mode {
  height: 100%;
}
.ai-assistant,
.ai-assistant *,
.ai-assistant *::before,
.ai-assistant *::after {
  box-sizing: border-box;
}

/* ---------- 顶部 ---------- */
.ai-head {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 16px;
  background: var(--ai-surface);
  border-bottom: 1px solid var(--ai-line);
}
.head-left,
.head-right {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.brand-mark {
  width: 34px;
  height: 34px;
  flex: 0 0 34px;
  border-radius: 11px;
  background: linear-gradient(140deg, #ff9a3d, #ff5f1f);
  display: grid;
  place-items: center;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.5px;
  box-shadow: 0 6px 14px rgba(255, 115, 21, 0.28);
}
.brand-text { min-width: 0; }
.brand-title {
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 0.2px;
  line-height: 1.3;
}
.brand-sub {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 11.5px;
  color: var(--ai-text-3);
  margin-top: 1px;
  white-space: nowrap;
}
.live-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #22c55e;
  box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.14);
}
.live-dot.off { background: #b8bec9; box-shadow: 0 0 0 3px rgba(139, 146, 158, 0.12); }
.page-chip {
  max-width: 190px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 11.5px;
  color: var(--ai-text-2);
  background: var(--ai-bg);
  border: 1px solid var(--ai-line);
  padding: 3px 9px;
  border-radius: 999px;
}
.icon-btn {
  width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid transparent;
  background: transparent;
  border-radius: 9px;
  color: var(--ai-text-2);
  cursor: pointer;
  transition: all 0.16s;
  font-size: 16px;
}
.icon-btn:hover {
  background: var(--ai-bg);
  border-color: var(--ai-line);
  color: var(--ai-brand);
}
.icon-btn.sm { width: 24px; height: 24px; font-size: 14px; }

/* ---------- 主体 ---------- */
.ai-body {
  flex: 1;
  min-height: 0;
  display: flex;
  position: relative;
}
.ai-col {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  position: relative;
}

/* 会话侧栏 */
.ai-side {
  width: 248px;
  flex: 0 0 248px;
  background: var(--ai-surface);
  border-right: 1px solid var(--ai-line);
  display: flex;
  flex-direction: column;
  min-height: 0;
}
.side-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 14px 6px;
}
.side-title {
  font-size: 12px;
  font-weight: 600;
  color: var(--ai-text-2);
  letter-spacing: 0.3px;
}
.side-search { padding: 0 12px 8px; }
.side-search :deep(.el-input__wrapper) {
  box-shadow: none;
  background: var(--ai-bg);
  border: 1px solid transparent;
  border-radius: 8px;
}
.side-search :deep(.el-input__wrapper.is-focus) {
  border-color: var(--ai-brand-line);
  background: var(--ai-surface);
}
.side-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 2px 8px 8px;
}
.side-group-title {
  font-size: 11px;
  color: var(--ai-text-3);
  padding: 10px 6px 4px;
  letter-spacing: 0.3px;
}
.side-item {
  position: relative;
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 2px;
  text-align: left;
  padding: 8px 10px;
  border: 0;
  background: transparent;
  border-radius: 9px;
  cursor: pointer;
  color: var(--ai-text);
  transition: background 0.15s;
  margin-bottom: 2px;
}
.side-item:hover { background: var(--ai-bg); }
.side-item.active { background: var(--ai-brand-soft); }
.side-item.active .side-item-title { color: #b45309; }
.side-item-title {
  font-size: 12.5px;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding-right: 18px;
}
.side-item-meta {
  display: flex;
  gap: 8px;
  font-size: 11px;
  color: var(--ai-text-3);
  font-variant-numeric: tabular-nums;
}
.side-del {
  position: absolute;
  right: 6px;
  top: 7px;
  width: 22px;
  height: 22px;
  display: none;
  align-items: center;
  justify-content: center;
  border-radius: 6px;
  color: var(--ai-text-3);
}
.side-item:hover .side-del { display: inline-flex; }
.side-del:hover { color: #dc2626; background: #fee2e2; }
.side-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 40px 0;
  color: var(--ai-text-3);
  font-size: 12px;
}
.side-empty .el-icon { font-size: 22px; opacity: 0.6; }
.side-foot {
  padding: 10px 12px 12px;
  border-top: 1px solid var(--ai-line);
}
.side-new {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 8px 0;
  border-radius: 9px;
  border: 1px dashed var(--ai-brand-line);
  background: var(--ai-brand-soft);
  color: #c2410c;
  font-size: 12.5px;
  cursor: pointer;
  transition: all 0.16s;
}
.side-new:hover { background: #ffe9d6; border-style: solid; }
.side-mask {
  position: absolute;
  inset: 0;
  background: rgba(15, 18, 25, 0.3);
  z-index: 15;
  animation: fade 0.18s ease;
}
.drawer-mode .ai-side {
  position: absolute;
  z-index: 20;
  top: 0;
  bottom: 0;
  left: 0;
  transform: translateX(-102%);
  transition: transform 0.24s cubic-bezier(0.22, 0.61, 0.36, 1);
  box-shadow: 12px 0 30px rgba(15, 18, 25, 0.12);
}
.drawer-mode .ai-side.is-open { transform: none; }

/* 聊天滚动区 */
.ai-main {
  flex: 1;
  min-width: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  position: relative;
  background:
    radial-gradient(760px 320px at 12% -8%, rgba(255, 138, 61, 0.09), transparent 62%),
    var(--ai-bg);
}
.ai-scroll {
  max-width: 860px;
  margin: 0 auto;
  padding: 22px 28px 12px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}

/* ---------- 欢迎页 ---------- */
.welcome {
  padding: 18px 0 6px;
  animation: rise 0.3s ease both;
}
.welcome-mark {
  width: 46px;
  height: 46px;
  border-radius: 15px;
  background: linear-gradient(140deg, #ff9a3d, #ff5f1f);
  display: grid;
  place-items: center;
  color: #fff;
  font-size: 14px;
  font-weight: 700;
  box-shadow: 0 10px 22px rgba(255, 115, 21, 0.28);
}
.welcome-title {
  margin: 16px 0 6px;
  font-size: 22px;
  font-weight: 600;
  letter-spacing: 0.2px;
  line-height: 1.35;
}
.welcome-sub {
  margin: 0;
  max-width: 620px;
  font-size: 13.5px;
  line-height: 1.75;
  color: var(--ai-text-2);
}
.ctx-line {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-top: 12px;
  padding: 4px 10px;
  border-radius: 999px;
  background: var(--ai-brand-soft);
  border: 1px solid var(--ai-brand-line);
  color: #b45309;
  font-size: 11.5px;
}
.ctx-line b { font-weight: 600; }
.cards {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  margin-top: 22px;
}
.card {
  display: flex;
  gap: 12px;
  text-align: left;
  padding: 14px;
  border-radius: 14px;
  background: var(--ai-surface);
  border: 1px solid var(--ai-line);
  cursor: pointer;
  transition: transform 0.18s, box-shadow 0.18s, border-color 0.18s;
  font: inherit;
  color: inherit;
}
.card:hover {
  border-color: var(--ai-brand-line);
  box-shadow: 0 8px 22px rgba(255, 115, 21, 0.12);
  transform: translateY(-1px);
}
.card-ico {
  width: 34px;
  height: 34px;
  flex: 0 0 34px;
  border-radius: 10px;
  background: var(--ai-brand-soft);
  color: var(--ai-brand);
  display: grid;
  place-items: center;
  font-size: 17px;
}
.card-body { display: flex; flex-direction: column; min-width: 0; }
.card-title { font-size: 13.5px; font-weight: 600; }
.card-desc { font-size: 11.5px; color: var(--ai-text-3); margin-top: 1px; }
.card-q {
  margin-top: 6px;
  font-size: 12px;
  color: var(--ai-text-2);
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.chips-label {
  margin: 20px 0 8px;
  font-size: 11.5px;
  color: var(--ai-text-3);
  letter-spacing: 0.3px;
}
.chips { display: flex; flex-wrap: wrap; gap: 8px; }
.chip {
  padding: 7px 12px;
  border-radius: 999px;
  border: 1px solid var(--ai-line);
  background: var(--ai-surface);
  font-size: 12.5px;
  color: var(--ai-text-2);
  cursor: pointer;
  transition: all 0.16s;
  font-family: inherit;
}
.chip:hover {
  color: #c2410c;
  border-color: var(--ai-brand-line);
  background: var(--ai-brand-soft);
}
.chip.ghost { background: transparent; }

/* ---------- 消息 ---------- */
.msg {
  display: flex;
  gap: 10px;
  animation: rise 0.24s ease both;
}
.msg.user { flex-direction: row; justify-content: flex-end; }
.msg-avatar {
  width: 30px;
  height: 30px;
  flex: 0 0 30px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  font-size: 11px;
  font-weight: 600;
  margin-top: 2px;
}
.msg-avatar.ai {
  background: linear-gradient(140deg, #ff9a3d, #ff5f1f);
  color: #fff;
  box-shadow: 0 4px 10px rgba(255, 115, 21, 0.24);
}
.msg-avatar.me {
  background: var(--ai-surface);
  border: 1px solid var(--ai-line);
  color: var(--ai-text-2);
}
.msg-main {
  flex: 1 1 0;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.msg.user .msg-main {
  flex: 0 1 auto;
  max-width: calc(100% - 46px);
  align-items: flex-end;
}
.msg-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
  color: var(--ai-text-3);
  margin-bottom: 5px;
  font-variant-numeric: tabular-nums;
}
.msg.user .msg-head { justify-content: flex-end; }
.msg-who { font-weight: 600; color: var(--ai-text-2); }
.msg-tag {
  font-size: 10px;
  padding: 0 6px;
  border-radius: 999px;
  background: #fef3c7;
  color: #a16207;
}
.msg-tag.error { background: #fee2e2; color: #b91c1c; }
.user-bubble {
  max-width: 100%;
  padding: 10px 14px;
  border-radius: 16px 16px 4px 16px;
  background: linear-gradient(135deg, #ff9a3d, #ff6a1f);
  color: #fff;
  font-size: 14px;
  line-height: 1.65;
  white-space: pre-wrap;
  word-break: break-word;
  box-shadow: 0 6px 16px rgba(255, 115, 21, 0.22);
}
.answer {
  min-width: 0;
  width: 100%;
  font-size: 14px;
  line-height: 1.78;
  color: var(--ai-text);
  word-break: break-word;
}
.answer.error { color: #b91c1c; }
.msg-actions {
  display: flex;
  gap: 4px;
  margin-top: 6px;
  opacity: 0;
  transition: opacity 0.15s;
}
.msg:hover .msg-actions { opacity: 1; }
.msg-actions button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 7px;
  border: 0;
  border-radius: 6px;
  background: none;
  color: var(--ai-text-3);
  font-size: 11.5px;
  cursor: pointer;
}
.msg-actions button:hover { color: var(--ai-brand); background: var(--ai-brand-soft); }

/* 思考过程 */
.reason {
  width: 100%;
  margin-bottom: 8px;
  border: 1px dashed var(--ai-line);
  border-radius: 10px;
  background: var(--ai-surface);
}
.reason-head {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 7px 10px;
  border: 0;
  background: none;
  cursor: pointer;
  font-size: 12px;
  color: var(--ai-text-2);
  font-family: inherit;
}
.reason-head .el-icon:first-child { color: var(--ai-brand); }
.reason-meta { color: var(--ai-text-3); font-size: 11px; }
.reason-head .chev { margin-left: auto; transition: transform 0.18s; font-size: 12px; }
.reason-head .chev.rot { transform: rotate(180deg); }
.reason-body {
  padding: 8px 12px 10px;
  border-top: 1px dashed var(--ai-line);
  font-size: 12.5px;
  color: var(--ai-text-2);
  max-height: 260px;
  overflow: auto;
}

/* 流式光标 / 等待 */
.caret {
  display: inline-block;
  width: 7px;
  height: 15px;
  margin-left: 2px;
  vertical-align: -2px;
  border-radius: 2px;
  background: var(--ai-brand);
  animation: blink 1s steps(2, start) infinite;
}
.typing { display: inline-flex; gap: 4px; padding: 10px 2px; }
.typing span {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #c8ccd4;
  animation: bounce 1.2s ease-in-out infinite;
}
.typing span:nth-child(2) { animation-delay: 0.15s; }
.typing span:nth-child(3) { animation-delay: 0.3s; }
.live-error {
  margin-top: 6px;
  font-size: 12px;
  color: #b91c1c;
  background: #fef2f2;
  border: 1px solid #fecaca;
  border-radius: 8px;
  padding: 6px 10px;
}

.to-bottom {
  position: absolute;
  right: 24px;
  bottom: 152px;
  width: 32px;
  height: 32px;
  border-radius: 50%;
  border: 1px solid var(--ai-line);
  background: var(--ai-surface);
  color: var(--ai-text-2);
  display: grid;
  place-items: center;
  cursor: pointer;
  box-shadow: 0 6px 16px rgba(20, 24, 32, 0.1);
  z-index: 6;
}
.to-bottom:hover { color: var(--ai-brand); border-color: var(--ai-brand-line); }

/* ---------- 输入区 ---------- */
.composer-zone {
  flex: 0 0 auto;
  position: relative;
  z-index: 2;
  background: var(--ai-bg);
  padding: 8px 28px 12px;
  border-top: 1px solid transparent;
}
.composer-zone::before {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  top: -26px;
  height: 26px;
  background: linear-gradient(to top, var(--ai-bg), rgba(246, 247, 249, 0));
  pointer-events: none;
}
.composer {
  max-width: 860px;
  margin: 0 auto;
  background: var(--ai-surface);
  border: 1px solid var(--ai-line);
  border-radius: 16px;
  padding: 5px 8px 7px;
  box-shadow: 0 6px 20px rgba(20, 24, 32, 0.05);
  transition: border-color 0.18s, box-shadow 0.18s;
}
.composer.focused {
  border-color: #ffb27a;
  box-shadow: 0 8px 26px rgba(255, 115, 21, 0.14);
}
.composer.busy { border-color: var(--ai-brand-line); }
.composer-input {
  display: block;
  width: 100%;
  min-height: 40px;
  max-height: 168px;
  padding: 8px 8px 4px;
  border: 0;
  outline: 0;
  resize: none;
  background: transparent;
  font-family: inherit;
  font-size: 14px;
  line-height: 1.65;
  color: var(--ai-text);
}
.composer-input::placeholder { color: var(--ai-text-3); }
.composer-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 2px 2px 0 4px;
}
.bar-left,
.bar-right { display: flex; align-items: center; gap: 8px; min-width: 0; }
.seg {
  display: inline-flex;
  padding: 2px;
  border-radius: 9px;
  background: var(--ai-bg);
}
.seg button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  white-space: nowrap;
  border: 0;
  border-radius: 7px;
  background: none;
  color: var(--ai-text-2);
  font-size: 12px;
  cursor: pointer;
  font-family: inherit;
  transition: all 0.15s;
}
.seg button.on {
  background: var(--ai-surface);
  color: var(--ai-brand);
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.08);
}
.model-select { width: 138px; }
.model-select :deep(.el-select__wrapper) {
  min-height: 28px;
  padding: 0 8px;
  border-radius: 8px;
  box-shadow: none;
  background: transparent;
  border: 1px solid var(--ai-line);
  font-size: 12px;
}
.model-select :deep(.el-select__wrapper.is-focused) { border-color: var(--ai-brand-line); }
.stream-toggle {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--ai-text-3);
  cursor: pointer;
}
.kbd-hint {
  font-size: 11px;
  color: var(--ai-text-3);
  white-space: nowrap;
}
.ghost-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 10px;
  border: 1px solid var(--ai-line);
  border-radius: 9px;
  background: var(--ai-surface);
  color: var(--ai-text-2);
  font-size: 12px;
  cursor: pointer;
}
.ghost-btn:hover:not(:disabled) { color: #dc2626; border-color: #fecaca; }
.ghost-btn:disabled { opacity: 0.5; cursor: not-allowed; }
.send-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex: 0 0 auto;
  white-space: nowrap;
  padding: 7px 16px;
  border: 0;
  border-radius: 10px;
  background: linear-gradient(135deg, #ff9a3d, #ff6a1f);
  color: #fff;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  font-family: inherit;
  box-shadow: 0 6px 14px rgba(255, 115, 21, 0.24);
  transition: all 0.16s;
}
.send-btn:hover:not(:disabled) { filter: brightness(1.04); transform: translateY(-1px); }
.send-btn:disabled {
  background: #e9eaee;
  color: #a8adb8;
  box-shadow: none;
  cursor: not-allowed;
  transform: none;
}
.send-btn.stop {
  background: #fff1e8;
  color: #d9480f;
  box-shadow: inset 0 0 0 1px #ffd8bd;
}
.composer-note {
  max-width: 860px;
  margin: 6px auto 0;
  text-align: center;
  font-size: 10.5px;
  color: var(--ai-text-3);
}

/* ---------- Markdown 排版 ---------- */
.answer :deep(.markdown-renderer) { line-height: 1.78; }
.answer :deep(.rendered-content) {
  font-size: 14px;
  color: var(--ai-text);
  line-height: 1.78;
}
.answer :deep(.rendered-content > *:first-child) { margin-top: 0; }
.answer :deep(.rendered-content > *:last-child) { margin-bottom: 0; }
.answer :deep(.rendered-content p) { margin: 0.55em 0; }
.answer :deep(.rendered-content h1) {
  font-size: 1.32em;
  font-weight: 650;
  border: 0;
  padding: 0;
  margin: 0.9em 0 0.45em;
}
.answer :deep(.rendered-content h2) { font-size: 1.16em; margin: 0.85em 0 0.4em; font-weight: 650; }
.answer :deep(.rendered-content h3) { font-size: 1.04em; margin: 0.75em 0 0.35em; font-weight: 650; }
.answer :deep(.rendered-content ul),
.answer :deep(.rendered-content ol) { padding-left: 1.35em; margin: 0.5em 0; }
.answer :deep(.rendered-content li) { margin: 0.2em 0; }
.answer :deep(.rendered-content li::marker) { color: var(--ai-text-3); }
.answer :deep(.rendered-content table) {
  display: block;
  width: 100%;
  overflow-x: auto;
  border-collapse: collapse;
  margin: 0.7em 0;
  font-size: 12.5px;
}
.answer :deep(.rendered-content th),
.answer :deep(.rendered-content td) {
  border: 1px solid var(--ai-line);
  padding: 6px 10px;
  text-align: left;
  white-space: nowrap;
}
.answer :deep(.rendered-content th) {
  background: var(--ai-code-bg);
  font-weight: 600;
  color: var(--ai-text);
}
.answer :deep(.rendered-content tr:nth-child(even) td) { background: rgba(246, 247, 249, 0.6); }
.answer :deep(.rendered-content blockquote) {
  margin: 0.6em 0;
  padding: 0.2em 0 0.2em 12px;
  border-left: 3px solid var(--ai-brand-line);
  color: var(--ai-text-2);
}
.answer :deep(.rendered-content a) { color: var(--ai-brand); text-decoration: none; }
.answer :deep(.rendered-content a:hover) { text-decoration: underline; }
.answer :deep(.rendered-content hr) {
  border: 0;
  border-top: 1px solid var(--ai-line);
  margin: 1em 0;
}
.answer :deep(.rendered-content strong) { font-weight: 650; }

/* 产品分析弹窗占位 */
.product-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 40px 0;
  color: var(--ai-text-3);
  font-size: 12.5px;
}
.product-empty .typing { padding: 0; }

/* ---------- 响应式 ---------- */
@media (max-width: 640px) {
  .model-select { display: none; }
  .bar-left { flex: 1; min-width: 0; }
  .bar-right { flex: 0 0 auto; }
  .composer-bar { gap: 6px; }
  .seg button { padding: 4px 8px; }
  .send-btn { padding: 7px 12px; }
  .composer-note { font-size: 10px; }
}

@media (max-width: 960px) {
  .ai-side {
    position: absolute;
    z-index: 20;
    top: 0;
    bottom: 0;
    left: 0;
    transform: translateX(-102%);
    transition: transform 0.24s ease;
    box-shadow: 12px 0 30px rgba(15, 18, 25, 0.12);
  }
  .ai-side.is-open { transform: none; }
  .ai-scroll { padding: 18px 18px 10px; }
  .composer-zone { padding: 8px 14px 10px; }
  .cards { grid-template-columns: 1fr; }
  .kbd-hint { display: none; }
  .page-chip { display: none; }
}

@keyframes rise {
  from { opacity: 0; transform: translateY(6px); }
  to { opacity: 1; transform: none; }
}
@keyframes fade { from { opacity: 0; } to { opacity: 1; } }
@keyframes blink { to { visibility: hidden; } }
@keyframes bounce {
  0%, 60%, 100% { transform: translateY(0); opacity: 0.6; }
  30% { transform: translateY(-4px); opacity: 1; }
}
@media (prefers-reduced-motion: reduce) {
  .msg, .welcome, .side-mask { animation: none; }
  .caret, .typing span { animation: none; }
}
</style>

<style>
/* 抽屉与暗色主题：跨 teleport，必须全局 */
.ai-drawer .el-drawer__body {
  padding: 0 !important;
  height: 100%;
  overflow: hidden;
}
.ai-drawer.el-drawer {
  border-radius: 16px 0 0 16px;
  overflow: hidden;
}
.ai-model-pop .el-select-dropdown__item { font-size: 12.5px; }

html.dark .deepseek-app.ai-assistant {
  --ai-text: #e7e9ee;
  --ai-text-2: #a9b0bd;
  --ai-text-3: #7d8595;
  --ai-line: #262c37;
  --ai-bg: #0f1115;
  --ai-surface: #161920;
  --ai-brand-soft: #2a1b10;
  --ai-brand-line: #4a2c16;
  --ai-code-bg: #11141a;
}
html.dark .ai-assistant .composer,
html.dark .ai-assistant .proc,
html.dark .ai-assistant .card,
html.dark .ai-assistant .reason,
html.dark .ai-assistant .chip,
html.dark .ai-assistant .ai-side,
html.dark .ai-assistant .ai-head {
  background: var(--ai-surface);
}
html.dark .ai-assistant .user-bubble {
  box-shadow: 0 6px 16px rgba(255, 115, 21, 0.16);
}
html.dark .ai-assistant .send-btn:disabled {
  background: #262c37;
  color: #6b7280;
}
html.dark .ai-assistant .live-error {
  background: #2a1516;
  border-color: #5b1f1f;
  color: #fca5a5;
}
html.dark .ai-assistant .msg-tag { background: #3a2c10; color: #fbbf24; }
html.dark .ai-assistant .msg-tag.error { background: #3a1516; color: #fca5a5; }
html.dark .ai-assistant .to-bottom { background: var(--ai-surface); }
html.dark .ai-assistant .side-item.active { background: #2a1b10; }
html.dark .ai-assistant .side-item.active .side-item-title { color: #ffb27a; }
html.dark .ai-assistant .side-del:hover { background: #3a1516; }
html.dark .ai-assistant .rendered-content tr:nth-child(even) td { background: rgba(255, 255, 255, 0.02); }
html.dark .ai-assistant .rendered-content th { background: #1c212a; }
html.dark .ai-assistant .rendered-content :not(pre) > code { background: #1c212a; border-color: #2a3240; color: #e7e9ee; }
</style>
