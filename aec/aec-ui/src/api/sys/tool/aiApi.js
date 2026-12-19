import request from "@/utils/request.js";

/**
 * AEC-AI 能力模块 API（对接 /ai/api/v1/*，服务端口 8110，经 nginx/vite 代理）。
 * 只读端点无需租户参数；写端点需 org/workspace/user（生产由网关注入鉴权）。
 */
export const aiApi = {
  // 只读：健康检查 / 技能目录 / 工具 / 工作流 / 数据源 / 指标
  health: () => request.get('/ai/api/v1/health'),
  skills: (category) => request.get('/ai/api/v1/skills', { params: category ? { category } : {} }),
  tools: () => request.get('/ai/api/v1/tools'),
  workflows: () => request.get('/ai/api/v1/workflows'),
  dataSources: () => request.get('/ai/api/v1/data-sources'),
  adsMetrics: (params) => request.get('/ai/api/v1/ads/metrics', { params }),
  manifest: (slug) => request.get(`/ai/api/v1/skills/${slug}/manifest`),
  // 正文（供「一键复制」使用）：技能 SKILL.md 全文 / 工作流原始 prompt（已去掉底部通用段落）
  skillContent: (slug) => request.get(`/ai/api/v1/skills/${slug}/content`),
  workflowContent: (index) => request.get(`/ai/api/v1/workflows/${index}/content`),

  // 写端点：对话
  listConversations: (scope) => request.get('/ai/api/v1/conversations', { params: scope }),
  createConversation: (scope, title) => request.post('/ai/api/v1/conversations', { title }, { params: scope }),
  getConversation: (scope, id) => request.get(`/ai/api/v1/conversations/${id}`, { params: scope }),
  renameConversation: (scope, id, title, expectedRevision) =>
    request.patch(`/ai/api/v1/conversations/${id}`, { title, expectedRevision }, { params: scope }),
  deleteConversation: (scope, id) => request.delete(`/ai/api/v1/conversations/${id}`, { params: scope }),
  prepareMessage: (scope, id, payload) =>
    request.post(`/ai/api/v1/conversations/${id}/messages`, payload, { params: scope }),
  createRun: (scope, payload) => request.post('/ai/api/v1/runs', payload, { params: scope }),
  runStatus: (scope, id) => request.get(`/ai/api/v1/runs/${id}`, { params: scope }),
  cancelRun: (scope, id) => request.post(`/ai/api/v1/runs/${id}/cancel`, {}, { params: scope }),

  // AEC AI 问答：一次请求完成 准备消息→建Run→编排器调用模型→落库 全链路
  chat: (scope, payload) => request.post('/ai/api/v1/chat', payload, { params: scope }),

  // MCP 服务端点（Lili MCP，只读）：注册信息 / JSON-RPC / 工具可用性映射
  mcpInfo: () => request.get('/ai/api/v1/mcp'),
  mcpRpc: (payload) => request.post('/ai/api/v1/mcp', payload),
  mcpMappings: () => request.get('/ai/api/v1/tool-config/mappings'),

  // 市场数据源 MCP（卖家精灵 / 西柚 / 任意自定义）：列表 / 配置读写 / 连接测试 / 工具目录 / 删除
  listMarketMcp: () => request.get('/ai/api/v1/market-mcp/list'),
  marketMcpSettings: (provider) => request.get(`/ai/api/v1/market-mcp/${provider}/settings`),
  saveMarketMcpSettings: (provider, payload) => request.put(`/ai/api/v1/market-mcp/${provider}/settings`, payload),
  deleteMarketMcpSettings: (provider) => request.delete(`/ai/api/v1/market-mcp/${provider}/settings`),
  testMarketMcp: (provider) => request.post(`/ai/api/v1/market-mcp/${provider}/test`),
  marketMcpTools: (provider) => request.get(`/ai/api/v1/market-mcp/${provider}/tools`),

  // MCP 调用方 Token（页面生成/吊销）：列表脱敏，明文仅在创建响应中返回一次
  listMcpKeys: () => request.get('/ai/api/v1/mcp-keys'),
  createMcpKey: (payload) => request.post('/ai/api/v1/mcp-keys', payload),
  revokeMcpKey: (keyId) => request.post(`/ai/api/v1/mcp-keys/${encodeURIComponent(keyId)}/revoke`),
  deleteMcpKey: (keyId) => request.delete(`/ai/api/v1/mcp-keys/${encodeURIComponent(keyId)}`),

  // 模型配置（前台配置窗口）：读取为脱敏视图，apiKey 不回传明文
  getLlmSettings: () => request.get('/ai/api/v1/llm/settings'),
  saveLlmSettings: (payload) => request.put('/ai/api/v1/llm/settings', payload),
  llmProbe: (payload) => request.post('/ai/api/v1/llm/probe', payload || {}),

  // 积分
  points: (org, user) => request.get('/ai/api/v1/points', { params: { org, user } }),

  // 选品研究
  createResearch: (org, user, payload) => request.post('/ai/api/v1/research', payload, { params: { org, user } }),
  getResearch: (id) => request.get(`/ai/api/v1/research/${id}`),
};
