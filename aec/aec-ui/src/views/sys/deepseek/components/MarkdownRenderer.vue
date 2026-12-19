<template>
  <div class="markdown-renderer">
    <div
      class="rendered-content"
      v-html="processedContent"
      @click="handleContentClick"
    ></div>
  </div>
</template>

<script setup>
import { computed, onMounted, watch } from 'vue';
import { isDark } from '@/components/composables/dark';
import { renderMarkdown, copyToClipboard, loadTheme } from './markdownParser';
import { getNormalizedLanguage, getLanguageIcon } from './languageParser';

const props = defineProps({
  content: {
    type: String,
    required: true
  }
});

function applyTheme() {
  loadTheme(isDark.value ? 'dark' : 'light');
}

watch(isDark, applyTheme);
onMounted(applyTheme);

// HTML 转义函数（防止 XSS 和语法冲突）
function escapeHtml(unsafe) {
  return String(unsafe)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#039;');
}

const processedContent = computed(() => {
  let content = props.content || '';
  // 代码块加语言标签与复制按钮
  content = content.replace(/```(\w*)\n([\s\S]*?)```/g, (match, lang, code) => {
    const normalizedLang = getNormalizedLanguage(lang);
    const languageIcon = getLanguageIcon(normalizedLang);
    code = code.replace(/^\n+|\n+$/g, '');
    return `\n<div class="code-block-wrapper">
        <div class="code-header">
          <span class="language-tag">${languageIcon} ${normalizedLang}</span>
          <button type="button" class="copy-btn" data-copy="1">复制</button>
        </div>
        <pre><code class="language-${lang || 'text'}">${escapeHtml(code)}</code></pre>
      </div>\n`;
  });
  return renderMarkdown(content);
});

// 复制按钮 / Alt + 点击复制
const handleContentClick = async (event) => {
  const codeWrapper = event.target.closest('.code-block-wrapper');
  if (!codeWrapper) return;
  const isCopyBtn = !!event.target.closest('.copy-btn');
  if (!isCopyBtn && !event.altKey) return;

  const codeElement = codeWrapper.querySelector('code');
  if (!codeElement) return;
  const success = await copyToClipboard(codeElement.textContent);
  if (success) {
    showCopyFeedback(codeWrapper, isCopyBtn ? event.target.closest('.copy-btn') : null);
  }
  event.preventDefault();
};

function showCopyFeedback(wrapper, btn) {
  if (btn) {
    const original = btn.textContent;
    btn.textContent = '已复制';
    btn.classList.add('done');
    setTimeout(() => {
      if (btn.isConnected) {
        btn.textContent = original;
        btn.classList.remove('done');
      }
    }, 1600);
    return;
  }
  const feedback = document.createElement('div');
  feedback.textContent = '已复制';
  feedback.className = 'copy-feedback';
  wrapper.appendChild(feedback);
  setTimeout(() => {
    if (wrapper.contains(feedback)) wrapper.removeChild(feedback);
  }, 1600);
}
</script>

<style scoped>
.markdown-renderer {
  max-width: 100%;
  line-height: 1.7;
}
.rendered-content {
  font-size: 15px;
  word-break: break-word;
}

/* 代码块 */
.rendered-content :deep(.code-block-wrapper) {
  position: relative;
  margin: 1em 0;
  border-radius: 10px;
  overflow: hidden;
  border: 1px solid #e8eaee;
  background: #fbfbfc;
}
.rendered-content :deep(.code-header) {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 6px 10px 6px 12px;
  border-bottom: 1px solid #e8eaee;
  font-size: 11.5px;
  background: #f6f7f9;
}
.rendered-content :deep(.language-tag) {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
  color: #5f6672;
  font-family: 'SF Mono', 'Monaco', 'Menlo', monospace;
}
.rendered-content :deep(.copy-btn) {
  border: 0;
  background: transparent;
  color: #8b929e;
  font-size: 11.5px;
  cursor: pointer;
  padding: 2px 8px;
  border-radius: 5px;
  font-family: inherit;
}
.rendered-content :deep(.copy-btn:hover) { color: #ff7315; background: #fff3e9; }
.rendered-content :deep(.copy-btn.done) { color: #16a34a; }
.rendered-content :deep(.code-block-wrapper pre) {
  margin: 0;
  padding: 12px 14px;
  overflow-x: auto;
  background: #fbfbfc;
}
.rendered-content :deep(.code-block-wrapper code) {
  font-family: 'SF Mono', 'Monaco', 'Menlo', Consolas, monospace;
  font-size: 12.5px;
  line-height: 1.65;
}
.rendered-content :deep(.copy-feedback) {
  position: absolute;
  top: 8px;
  right: 12px;
  background: rgba(22, 163, 74, 0.92);
  color: #fff;
  padding: 3px 10px;
  border-radius: 6px;
  font-size: 11.5px;
  animation: fadeInOut 1.6s ease;
}

/* 正文 */
.rendered-content :deep(h1) {
  font-size: 1.45em;
  margin: 1em 0 0.5em;
  font-weight: 650;
  border-bottom: 1px solid #eaecef;
  padding-bottom: 0.3em;
}
.rendered-content :deep(h2) {
  font-size: 1.22em;
  margin: 0.9em 0 0.4em;
  font-weight: 650;
}
.rendered-content :deep(h3) {
  font-size: 1.06em;
  margin: 0.8em 0 0.35em;
  font-weight: 650;
}
.rendered-content :deep(p) {
  margin: 0.6em 0;
  line-height: 1.78;
}
.rendered-content :deep(ul),
.rendered-content :deep(ol) {
  padding-left: 1.35em;
  margin: 0.5em 0;
}
.rendered-content :deep(table) {
  display: block;
  width: 100%;
  overflow-x: auto;
  border-collapse: collapse;
  margin: 0.8em 0;
  font-size: 12.5px;
}
.rendered-content :deep(th),
.rendered-content :deep(td) {
  border: 1px solid #e8eaee;
  padding: 6px 10px;
  text-align: left;
  white-space: nowrap;
}
.rendered-content :deep(th) { background: #f6f7f9; font-weight: 600; }
.rendered-content :deep(blockquote) {
  margin: 0.6em 0;
  padding: 0.2em 0 0.2em 12px;
  border-left: 3px solid #ffe0c7;
  color: #5f6672;
}
.rendered-content :deep(a) { color: #ff7315; text-decoration: none; }
.rendered-content :deep(a:hover) { text-decoration: underline; }
.rendered-content :deep(hr) { border: 0; border-top: 1px solid #e8eaee; margin: 1em 0; }
.rendered-content :deep(:not(pre) > code) {
  background: #f4f5f7;
  padding: 0.15em 0.4em;
  border-radius: 4px;
  border: 1px solid #e8eaee;
  font-family: 'SF Mono', 'Monaco', 'Menlo', monospace;
  font-size: 0.88em;
  color: #c2410c;
}
.rendered-content :deep(img) { max-width: 100%; border-radius: 8px; }

@media (max-width: 768px) {
  .rendered-content :deep(.code-header) { padding: 6px 8px 6px 10px; }
}

/* 暗黑模式 */
:global(html.dark) .rendered-content :deep(.code-block-wrapper) {
  border-color: #262c37;
  background: #11141a;
}
:global(html.dark) .rendered-content :deep(.code-header) {
  border-color: #262c37;
  background: #161920;
}
:global(html.dark) .rendered-content :deep(.code-block-wrapper pre) { background: #11141a; }
:global(html.dark) .rendered-content :deep(.language-tag) { color: #a9b0bd; }
:global(html.dark) .rendered-content :deep(.copy-btn) { color: #7d8595; }
:global(html.dark) .rendered-content :deep(.copy-btn:hover) { color: #ffb27a; background: #2a1b10; }
:global(html.dark) .rendered-content :deep(h1) { border-color: #262c37; }
:global(html.dark) .rendered-content :deep(:not(pre) > code) {
  background: #1c212a;
  border-color: #262c37;
  color: #ffb27a;
}
:global(html.dark) .rendered-content :deep(th),
:global(html.dark) .rendered-content :deep(td) { border-color: #262c37; }
:global(html.dark) .rendered-content :deep(th) { background: #1c212a; }
:global(html.dark) .rendered-content :deep(blockquote) { border-color: #4a2c16; color: #a9b0bd; }
:global(html.dark) .rendered-content :deep(hr) { border-color: #262c37; }
</style>
