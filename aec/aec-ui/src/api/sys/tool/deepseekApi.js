import request from "@/utils/request.js";

function search(data) {
  return request.post('/admin/api/v1/deepseek/search', data);
}

function getSession() {
  return request.get('/admin/api/v1/deepseek/getSession');
}

function deleteSession(sessionId) {
  return request.delete(`/admin/api/v1/deepseek/deleteSession/${sessionId}`);
}

function getKey() {
  return request.get('/admin/api/v1/deepseek/getKey');
}

function getTools() {
  return request.get('/admin/api/v1/deepseek/getTools');
}

/**
 * 统一 SSE 读取：后端逐条推送 `data: {json}`，结束时推送 `[DONE]`。
 * handlers: { onMessage, onError, onComplete(sessionId), onAbort, signal }
 * signal 用于「停止生成」，abort 后不再触发 onError / onComplete。
 */
async function readSse(url, data, handlers = {}) {
  const { onMessage, onError, onComplete, onAbort, signal } = handlers;
  const baseURL = import.meta.env.VITE_APP_BASE_API || '';
  let sessionId = null;

  try {
    const response = await fetch(`${baseURL}${url}`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'jsessionid': localStorage.getItem('jsessionid') || ''
      },
      body: JSON.stringify(data),
      signal
    });

    if (!response.ok) {
      throw new Error(`HTTP error! status: ${response.status}`);
    }

    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = '';

    while (true) {
      const { done, value } = await reader.read();

      if (done) {
        if (onComplete) onComplete(sessionId);
        return;
      }

      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split('\n');
      buffer = lines.pop() || '';

      for (const line of lines) {
        const trimmedLine = line.trim();
        if (!trimmedLine || trimmedLine.startsWith('id:')) continue;
        if (!trimmedLine.startsWith('data:')) continue;

        const content = trimmedLine.slice(5).trim();
        if (!content) continue;

        let parsed;
        try {
          parsed = JSON.parse(content);
          if (typeof parsed === 'string') parsed = JSON.parse(parsed);
        } catch (e) {
          if (content === '[DONE]') {
            if (onComplete) onComplete(sessionId);
            return;
          }
          if (onMessage) onMessage({ content });
          continue;
        }

        if (parsed.content === '[DONE]') {
          if (parsed.id) sessionId = parsed.id;
          if (onComplete) onComplete(sessionId);
          return;
        }

        if (parsed.id) sessionId = parsed.id;
        if (onMessage) onMessage(parsed);
      }
    }
  } catch (error) {
    if (signal && signal.aborted) {
      if (onAbort) onAbort();
      return;
    }
    console.error('流式请求错误:', error);
    if (onError) onError(error);
  }
}

// 普通流式对话
function searchStream(data, handlers) {
  return readSse('/admin/api/v1/deepseek/search/stream', data, handlers);
}

// Agent 模式流式对话（支持工具调用事件）
function searchAgentStream(data, handlers) {
  return readSse('/admin/api/v1/deepseek/search/agent/stream', data, handlers);
}

export default {
  search, getSession, deleteSession, getKey, getTools, searchStream, searchAgentStream
}
