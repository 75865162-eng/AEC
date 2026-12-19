package com.aec.ai.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.aec.ai.chat.Billing;
import com.aec.ai.chat.Billing.PointsLedger;
import com.aec.ai.chat.ChatTypes.ChatAnswer;
import com.aec.ai.chat.ChatTypes.ChatScope;
import com.aec.ai.chat.ConversationRepository;
import com.aec.ai.persistence.HttpLlmClient;
import com.aec.ai.persistence.JdbcModelSettingsStore;
import com.aec.ai.persistence.MarketMcpService;
import com.aec.ai.persistence.MarketMcpSettingsStore;
import com.aec.ai.persistence.McpApiKeyStore;
import com.aec.ai.research.ResearchStore;
import com.aec.ai.research.ResearchTypes.ResearchRun;
import com.aec.ai.skill.AiModelSettings;
import com.aec.ai.skill.LlmClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 真实持久化写端点：仅当 ai.persistence=jdbc 时装配真实仓储，否则返回 503（明确告知未启用持久化）。
 *
 * 安全约定：org/workspace/user 三元组由网关/会话鉴权后注入；本层仅做完整性校验与租户隔离，
 * 不信任客户端自称身份。生产部署须在网关注入这些 header 并校验与主会话一致。
 */
@RestController
@RequestMapping("/ai/api/v1")
public class AiWriteController {

    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired(required = false)
    private ConversationRepository conversationRepository;

    @Autowired(required = false)
    private PointsLedger pointsLedger;

    @Autowired(required = false)
    private ResearchStore researchStore;

    @Autowired(required = false)
    private LlmClient llmClient;

    @Autowired(required = false)
    private JdbcModelSettingsStore modelSettingsStore;

    @Autowired(required = false)
    private MarketMcpSettingsStore marketMcpSettingsStore;

    @Autowired(required = false)
    private MarketMcpService marketMcpService;

    @Autowired(required = false)
    private McpApiKeyStore mcpApiKeyStore;

    @Autowired(required = false)
    private com.aec.ai.chat.ChatRunExecutor chatRunExecutor;

    private void requirePersistence() {
        if (conversationRepository == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_PERSISTENCE_DISABLED: 需以 --ai.persistence=jdbc 启动并配置 db_ai");
        }
    }

    private ChatScope scope(String org, String ws, String user) {
        if (org == null || org.isEmpty() || ws == null || ws.isEmpty() || user == null || user.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "MISSING_SCOPE: org/workspace/user 必填");
        }
        return new ChatScope(org, ws, user);
    }

    // ---------- 对话 ----------

    @GetMapping("/conversations")
    public Object listConversations(@RequestParam String org, @RequestParam String ws, @RequestParam String user) {
        requirePersistence();
        return conversationRepository.listConversations(scope(org, ws, user));
    }

    @PostMapping("/conversations")
    public Object createConversation(@RequestParam String org, @RequestParam String ws, @RequestParam String user,
                                     @RequestBody Map<String, String> body) {
        requirePersistence();
        return conversationRepository.createConversation(scope(org, ws, user), body.get("title"));
    }

    @GetMapping("/conversations/{id}")
    public Object getConversation(@RequestParam String org, @RequestParam String ws, @RequestParam String user,
                                  @PathVariable String id) {
        requirePersistence();
        try { return conversationRepository.getConversation(scope(org, ws, user), id); }
        catch (ConversationRepository.ChatAccessError e) {
            throw new ResponseStatusException(HttpStatus.valueOf(e.getStatus()), e.getMessage());
        }
    }

    @PatchMapping("/conversations/{id}")
    public Object renameConversation(@RequestParam String org, @RequestParam String ws, @RequestParam String user,
                                     @PathVariable String id, @RequestBody Map<String, Object> body) {
        requirePersistence();
        int rev = body.get("expectedRevision") == null ? 0 : ((Number) body.get("expectedRevision")).intValue();
        try { return conversationRepository.renameConversation(scope(org, ws, user), id, String.valueOf(body.get("title")), rev); }
        catch (ConversationRepository.ChatAccessError e) {
            throw new ResponseStatusException(HttpStatus.valueOf(e.getStatus()), e.getMessage());
        }
    }

    @DeleteMapping("/conversations/{id}")
    public Object deleteConversation(@RequestParam String org, @RequestParam String ws, @RequestParam String user,
                                     @PathVariable String id) {
        requirePersistence();
        return conversationRepository.deleteConversation(scope(org, ws, user), id);
    }

    @PostMapping("/conversations/{id}/messages")
    public Object prepareMessage(@RequestParam String org, @RequestParam String ws, @RequestParam String user,
                                 @PathVariable String id, @RequestBody Map<String, String> body) {
        requirePersistence();
        try {
            return conversationRepository.prepareUserMessage(scope(org, ws, user), id,
                    body.get("content"), body.get("clientKey"), body.get("idempotencyKey"),
                    body.get("skillSlug"), body.get("skillHash"));
        } catch (ConversationRepository.ChatAccessError e) {
            throw new ResponseStatusException(HttpStatus.valueOf(e.getStatus()), e.getMessage());
        }
    }

    @PostMapping("/runs")
    public Object createRun(@RequestParam String org, @RequestParam String ws, @RequestParam String user,
                            @RequestBody Map<String, String> body) {
        requirePersistence();
        return conversationRepository.createRun(scope(org, ws, user), body.get("conversationId"),
                body.get("messageId"), body.get("requestKey"), body.get("skillSlug"), body.get("skillHash"));
    }

    @GetMapping("/runs/{id}")
    public Object runStatus(@RequestParam String org, @RequestParam String ws, @RequestParam String user,
                            @PathVariable String id) {
        requirePersistence();
        return conversationRepository.getRunStatus(scope(org, ws, user), id);
    }

    @PostMapping("/runs/{id}/cancel")
    public Object cancelRun(@RequestParam String org, @RequestParam String ws, @RequestParam String user,
                            @PathVariable String id) {
        requirePersistence();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("result", conversationRepository.cancelRun(scope(org, ws, user), id).wire());
        return out;
    }

    /**
     * AEC AI 问答统一端点：一次请求完成「准备消息 → 建 run → 编排器调用模型 → 落库」全链路。
     * 前端问答页直接调用本端点即可拿到答案，无需自行轮询 run 状态。
     * 身份三元组 org/ws/user 由网关注入；本层只做完整性校验与租户隔离。
     */
    @PostMapping("/chat")
    public Object chat(@RequestParam String org, @RequestParam String ws, @RequestParam String user,
                       @RequestBody Map<String, String> body) {
        requirePersistence();
        if (chatRunExecutor == null || !chatRunExecutor.isAvailable())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_CHAT_DISABLED");
        ChatScope sc = scope(org, ws, user);
        String question = body.get("question");
        if (question == null || question.trim().isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "MISSING_QUESTION");
        String skillSlug = body.get("skillSlug");
        String clientKey = body.get("clientKey");
        String idempotencyKey = body.get("idempotencyKey");
        String conversationId = body.get("conversationId");

        try {
            // 1) 没有会话就新建一个；有则复用。
            if (conversationId == null || conversationId.isEmpty()) {
                String title = question.length() <= 40 ? question : question.substring(0, 40);
                conversationId = conversationRepository.createConversation(sc, title).getId();
            }
            // 2) 幂等准备用户消息（同一 clientKey/requestKey 不重复调用模型）。
            String ck = (clientKey == null || clientKey.isEmpty()) ? java.util.UUID.randomUUID().toString() : clientKey;
            String ik = (idempotencyKey == null || idempotencyKey.isEmpty()) ? ck : idempotencyKey;
            ConversationRepository.PreparedMessage pm = conversationRepository.prepareUserMessage(
                    sc, conversationId, question, ck, ik, skillSlug, null);
            if (pm.isDuplicate() && pm.getExisting() != null) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("duplicate", true);
                out.put("answer", pm.getExisting());
                out.put("conversationId", conversationId);
                return out;
            }
            // 3) 建 run。
            ConversationRepository.Run run = conversationRepository.createRun(
                    sc, conversationId, pm.getMessageId(), pm.getRequestKey(), skillSlug, null);
            // 4) 触发编排器消费链路（真正调用模型 + 落库）。
            com.aec.ai.chat.ChatTypes.ChatAnswer answer = chatRunExecutor.execute(
                    sc, run.getId(), question, skillSlug, conversationId, pm.getRequestKey());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("duplicate", false);
            out.put("conversationId", conversationId);
            out.put("runId", run.getId());
            out.put("answer", answer);
            return out;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (RuntimeException e) {
            String msg = e.getMessage() == null ? "AI_CHAT_FAILED" : e.getMessage();
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, msg);
        }
    }

    /** 读取已保存的模型配置（脱敏视图：apiKey 不回传明文）。 */
    @GetMapping("/llm/settings")
    public Object getLlmSettings() {
        if (modelSettingsStore == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        return modelSettingsStore.view();
    }

    /** 保存模型配置（apiKey/endpoint/model/provider/wireApi）；前端配置窗口调用。 */
    @PutMapping("/llm/settings")
    public Object putLlmSettings(@RequestBody Map<String, String> body) {
        if (modelSettingsStore == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        AiModelSettings s = new AiModelSettings(body.get("apiKey"), body.get("model"), body.get("provider"),
                body.getOrDefault("wireApi", "chat_completions"), body.get("endpoint"));
        modelSettingsStore.save(s);
        return modelSettingsStore.view();
    }

    /** 真实模型直调（诊断用）：未传 apiKey/endpoint 时回退到已保存的配置；不落库、不编排，仅验证 transport 连通。 */
    @PostMapping("/llm/probe")
    public Object llmProbe(@RequestBody(required = false) Map<String, String> body) {
        if (llmClient == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "LLM_TRANSPORT_DISABLED");
        if (body == null) body = new LinkedHashMap<>();
        AiModelSettings s;
        if ((body.get("apiKey") == null || body.get("apiKey").isEmpty())
                && modelSettingsStore != null) {
            AiModelSettings saved = modelSettingsStore.load();
            s = saved != null ? saved : new AiModelSettings();
        } else {
            s = new AiModelSettings(body.get("apiKey"), body.get("model"), body.get("provider"),
                    body.getOrDefault("wireApi", "chat_completions"), body.get("endpoint"));
        }
        try {
            String text = llmClient.call(s, body.getOrDefault("system", "你是一个助手。"), body.getOrDefault("user", "ping"));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("text", text);
            return out;
        } catch (RuntimeException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", false);
            out.put("error", e.getMessage());
            return out;
        }
    }

    // ---------- 市场数据源 MCP（卖家精灵 / 西柚，AEC 迁移补齐） ----------

    private String validProvider(String provider) {
        String p = provider == null ? "" : provider.trim().toLowerCase();
        // 支持任意 MCP provider（管理页可新增/删除），仅做安全约束：小写字母/数字/下划线/中划线，长度 1-32。
        // 防止路径穿越、SQL 注入及拼接到 header/URL 时引入非法字符。
        if (p.isEmpty() || p.length() > 32 || !p.matches("[a-z0-9_-]+"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_PROVIDER: 仅允许小写字母、数字、下划线、中划线，长度 1-32");
        return p;
    }

    /** 列出全部市场数据源配置（管理页动态渲染；密钥不回传）。 */
    @GetMapping("/market-mcp/list")
    public Object listMarketMcpSettings() {
        if (marketMcpSettingsStore == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        return marketMcpSettingsStore.list();
    }

    /** 删除一条市场数据源配置（幂等）。 */
    @DeleteMapping("/market-mcp/{provider}/settings")
    public Object deleteMarketMcpSettings(@PathVariable String provider) {
        if (marketMcpSettingsStore == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        String p = validProvider(provider);
        marketMcpSettingsStore.delete(p);
        java.util.Map<String, Object> out = new LinkedHashMap<>();
        out.put("provider", p);
        out.put("deleted", true);
        return out;
    }

    /** 读取市场数据源配置（脱敏视图：密钥不回传明文）。 */
    @GetMapping("/market-mcp/{provider}/settings")
    public Object getMarketMcpSettings(@PathVariable String provider) {
        if (marketMcpSettingsStore == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        return marketMcpSettingsStore.view(validProvider(provider));
    }

    /** 保存市场数据源配置（密钥留空表示沿用已保存值）。 */
    @PutMapping("/market-mcp/{provider}/settings")
    public Object putMarketMcpSettings(@PathVariable String provider, @RequestBody Map<String, Object> body) {
        if (marketMcpSettingsStore == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        String p = validProvider(provider);
        Map<String, Object> incoming = body == null ? new LinkedHashMap<>() : body;
        // 密钥留空时保留原值（与AEC 面板一致）
        Object key = incoming.get("apiKey");
        if (key == null || String.valueOf(key).isEmpty()) {
            Map<String, Object> saved = marketMcpSettingsStore.load(p);
            if (saved != null) incoming.put("apiKey", saved.get("apiKey"));
        }
        if (!incoming.containsKey("serverUrl") || String.valueOf(incoming.get("serverUrl")).isEmpty())
            incoming.put("serverUrl", MarketMcpSettingsStore.defaultUrl(p));
        marketMcpSettingsStore.save(p, incoming);
        return marketMcpSettingsStore.view(p);
    }

    /** 测试连接：仅 initialize + tools/list，不执行业务工具。 */
    @PostMapping("/market-mcp/{provider}/test")
    public Object testMarketMcp(@PathVariable String provider) {
        if (marketMcpService == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "MARKET_MCP_DISABLED");
        return marketMcpService.test(validProvider(provider));
    }

    /** 列出远程只读工具目录（供前端展示 / 研究工作流选择）。 */
    @GetMapping("/market-mcp/{provider}/tools")
    public Object listMarketMcpTools(@PathVariable String provider) {
        if (marketMcpService == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "MARKET_MCP_DISABLED");
        return marketMcpService.tools(validProvider(provider));
    }

    // ---------- MCP 调用方 Token（页面生成，仅存哈希） ----------

    private McpApiKeyStore requireMcpKeyStore() {
        if (mcpApiKeyStore == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        return mcpApiKeyStore;
    }

    private static String validKeyId(String keyId) {
        String id = keyId == null ? "" : keyId.trim();
        if (id.isEmpty() || id.length() > 64 || !id.matches("[A-Za-z0-9_-]+"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_KEY_ID");
        return id;
    }

    /** 列出 MCP 调用方 Token（脱敏：仅前缀/权限/时间，不回传明文与哈希）。 */
    @GetMapping("/mcp-keys")
    public Object listMcpKeys() {
        return requireMcpKeyStore().list();
    }

    /** 生成一个新 Token；明文仅在本响应中返回一次。 */
    @PostMapping("/mcp-keys")
    public Object createMcpKey(@RequestBody(required = false) Map<String, Object> body) {
        McpApiKeyStore store = requireMcpKeyStore();
        String name = body == null || body.get("name") == null ? "" : String.valueOf(body.get("name"));
        String scope = body == null || body.get("scope") == null ? "read" : String.valueOf(body.get("scope"));
        try {
            return store.create(name, scope);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /** 吊销 Token（立即失效，保留记录）；重复吊销返回 revoked=false。 */
    @PostMapping("/mcp-keys/{keyId}/revoke")
    public Object revokeMcpKey(@PathVariable String keyId) {
        McpApiKeyStore store = requireMcpKeyStore();
        String id = validKeyId(keyId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keyId", id);
        out.put("revoked", store.revoke(id));
        return out;
    }

    /** 删除一条 Token 记录（清理用）。 */
    @DeleteMapping("/mcp-keys/{keyId}")
    public Object deleteMcpKey(@PathVariable String keyId) {
        McpApiKeyStore store = requireMcpKeyStore();
        String id = validKeyId(keyId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keyId", id);
        out.put("deleted", store.delete(id));
        return out;
    }

    // ---------- 积分 ----------

    @GetMapping("/points")
    public Object points(@RequestParam String org, @RequestParam String user) {
        if (pointsLedger == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("balance", pointsLedger.getBalance());
        out.put("enforce", pointsLedger.isEnforce());
        out.put("entries", pointsLedger.entries());
        return out;
    }

    // ---------- 选品研究 ----------

    @PostMapping("/research")
    public Object createResearch(@RequestParam String org, @RequestParam String user, @RequestBody JsonNode body) {
        if (researchStore == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        try {
            ResearchRun run = mapper.treeToValue(body, ResearchRun.class);
            if (run.id == null || run.id.isEmpty()) throw new IllegalArgumentException("id 必填");
            if (run.scope == null) throw new IllegalArgumentException("scope 必填");
            researchStore.create(run);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", run.id);
            out.put("status", "CREATED");
            return out;
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "RESEARCH_CREATE_FAILED");
        }
    }

    @GetMapping("/research/{id}")
    public Object getResearch(@PathVariable String id) {
        if (researchStore == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PERSISTENCE_DISABLED");
        ResearchRun run = researchStore.read(id);
        if (run == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "RESEARCH_RUN_NOT_FOUND");
        return run;
    }
}
