package com.aec.ai.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import jakarta.annotation.PostConstruct;

import com.aec.ai.lili.Api;
import com.aec.ai.lili.ErpReadOnlyTransport;
import com.aec.ai.lili.McpApiKeyAuth;
import com.aec.ai.lili.McpApiKeyAuth.Result;
import com.aec.ai.lili.McpApiKeyAuth.Scope;
import com.aec.ai.lili.Ports;
import com.aec.ai.lili.Ports.ApiRequest;
import com.aec.ai.lili.Ports.ApiResponse;
import com.aec.ai.lili.Ports.Authorization;
import com.aec.ai.lili.Ports.LiliAuthorize;
import com.aec.ai.lili.RuntimeTools;
import com.aec.ai.lili.RuntimeTools.Options;
import com.aec.ai.lili.RuntimeTools.ProviderId;
import com.aec.ai.lili.RuntimeTools.RuntimeProvider;
import com.aec.ai.lili.StoreCommerceTools;
import com.aec.ai.lili.StoreDataTools;
import com.aec.ai.lili.StoreRestockTools;
import com.aec.ai.lili.StoreAdsTools;
import com.aec.ai.lili.MetaStoreTools;
import com.aec.ai.lili.StoreWriteTools;
import com.aec.ai.persistence.McpApiKeyStore;

/**
 * Lili MCP 的 HTTP 挂载点（AEC 迁移补齐）。
 *
 * <p>迁移过来的 {@link Api} 已实现完整 MCP JSON-RPC 协议（initialize/ping/tools/list/tools/call），
 * 但缺少宿主 HTTP 绑定与真实数据 transport，导致此前 /api/lili/mcp 返回 404。
 * 本 Controller 做两件事：
 * <ol>
 *   <li>把 HTTP 请求转成 {@link ApiRequest} 交给真实路由；</li>
 *   <li>注入 {@link ErpReadOnlyTransport} 作为 ERP provider，使 MCP 能只读读取广告/产品数据。</li>
 * </ol>
 *
 * <p>安全约定：只暴露 mcp/health/tool-config/mappings 等只读端点；ERP 工具全部
 * readOnlyHint=true；不暴露写工具、不回传 session/userinfo 等凭证。ERP 数据访问通过
 * 系统调度账号在服务端完成，调用方无需也无法拿到 ERP 登录态。
 */
@RestController
@RequestMapping(path = {"/ai/api/v1", "/lili"})
public class LiliMcpController {

    private static final Logger log = LoggerFactory.getLogger(LiliMcpController.class);

    /**
     * 商用级 MCP 鉴权：从环境变量读取 Key 配置（绝不写入源码/发布包/git）。
     * 未配置时 fail-closed（McpApiKeyAuth 内部保证），避免公网裸奔。
     * 可通过 ai.mcp.auth.enabled=false 显式关闭（仅用于本机可信开发环境）。
     */
    @Value("${AEC_MCP_API_KEYS:}")
    private String mcpApiKeys;

    @Value("${ai.mcp.auth.enabled:true}")
    private boolean mcpAuthEnabled;

    /** 页面生成的调用方 Token 存储（db_ai）；未启用持久化时为 null。 */
    @Autowired(required = false)
    private McpApiKeyStore mcpApiKeyStore;

    private volatile McpApiKeyAuth mcpAuth;

    /** 审计 sink：写入应用日志（带 AUDIT 标记，便于采集/告警）。 */
    private final Ports.AuditSink auditSink = (orgId, userId, action, entityType, entityId, metadata) ->
        log.info("[MCP_AUDIT] action={} keyId={} source={} entity={} meta={}",
            action, userId, orgId, entityId, metadata);

    @PostConstruct
    public void initMcpAuth() {
        this.mcpAuth = new McpApiKeyAuth(mcpApiKeys, auditSink, mcpApiKeyStore);
        log.info("[MCP_AUTH] init enabled={} configured={} keyCount={} keys={}",
            mcpAuthEnabled, mcpAuth.isConfigured(), mcpAuth.keyCount(), mcpAuth.describe());
        if (mcpAuthEnabled && !mcpAuth.isConfigured())
            log.warn("[MCP_AUTH] 警告：鉴权已启用但无任何 Key 配置（环境变量与页面 Token 均为空），MCP 请求将全部被拒绝（fail-closed）。请在「MCP 服务配置」页面生成调用方 Token。");
    }

    @Value("${ai.erp.gateway:http://127.0.0.1:8080}")
    private String erpGateway;
    @Value("${scheduler.auth.account:1}")
    private String erpAccount;
    @Value("${scheduler.auth.password:1}")
    private String erpPassword;
    @Value("${ai.erp.group-id:102184196314759643}")
    private String erpGroupId;

    /** P0 业务库只读连接（可选）；未配置 ai.datasource.biz.enabled=true 时为 null，data_* 三件套不注册。 */
    @Autowired(required = false)
    @Qualifier("bizJdbcTemplate")
    private JdbcTemplate bizJdbcTemplate;

    @Value("${ai.datasource.biz.blockedPrefixes:}")
    private String bizBlockedPrefixes;

    /** 内部网关调用：授予 VIEW 权限用于发现与只读调用；写操作端点本 Controller 不暴露。 */
    private static final LiliAuthorize INTERNAL_VIEW = (module, action, headers, body) ->
        Authorization.allow("mcp-system", "system");

    private RuntimeTools runtimeTools() {
        ErpReadOnlyTransport transport = new ErpReadOnlyTransport(erpGateway, erpAccount, erpPassword);
        RuntimeProvider erp = new RuntimeProvider(ProviderId.ERP, transport, null,
            tool -> Boolean.TRUE.equals(com.aec.ai.lili.JsonSupport.obj(tool.get("annotations")).get("readOnlyHint")));
        List<RuntimeProvider> providers = new ArrayList<>();
        providers.add(erp);

        Options options = new Options();
        if (bizJdbcTemplate != null) {
            StoreDataTools store = new StoreDataTools(bizJdbcTemplate, bizBlockedPrefixes);
            options.extraSkillTools.addAll(store.extraSkillTools());
            StoreAdsTools ads = new StoreAdsTools(bizJdbcTemplate);
            options.extraSkillTools.addAll(ads.extraSkillTools());
            StoreRestockTools restock = new StoreRestockTools(bizJdbcTemplate, erpGroupId);
            options.extraSkillTools.addAll(restock.extraSkillTools());
            // meta_list_stores：列出已连接店铺与 store_scope，查 biz 授权表（与远端 transport 端点口径不重叠）。
            MetaStoreTools metaStores = new MetaStoreTools(bizJdbcTemplate);
            options.extraSkillTools.addAll(metaStores.extraSkillTools());
        }
        // P2 商品/订单/财务：复用 ERP transport（服务端注入 groupid），不依赖 biz 连接。
        StoreCommerceTools commerce = new StoreCommerceTools(transport, erpGroupId);
        options.extraSkillTools.addAll(commerce.extraSkillTools());
        // P4 写工具：7 个 AEC 真实写端点，全经 prepare→confirm 闸门 + 跨租户校验。
        // 依赖 biz 只读连接做归属校验；未配置 biz 连接时不注册写工具（fail-closed）。
        if (bizJdbcTemplate != null) {
            StoreWriteTools write = new StoreWriteTools(bizJdbcTemplate, transport, erpGroupId);
            options.extraSkillTools.addAll(write.extraSkillTools());
        }
        return RuntimeTools.createRuntimeTools(providers, options);
    }

    private Api.Dependencies dependencies() {
        return new Api.Dependencies(null, runtimeTools(), null, null);
    }

    @GetMapping(path = "/mcp", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> mcpGet(@RequestHeader Map<String, String> headers) {
        return dispatch("GET", "/api/lili/mcp", List.of("mcp"), headers, null);
    }

    @PostMapping(path = "/mcp", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> mcpPost(@RequestHeader Map<String, String> headers,
                                          @RequestBody(required = false) Map<String, Object> body) {
        return dispatch("POST", "/api/lili/mcp", List.of("mcp"), headers, body);
    }

    @GetMapping(path = "/health", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> health(@RequestHeader Map<String, String> headers) {
        return dispatch("GET", "/api/lili/health", List.of("health"), headers, null);
    }

    @GetMapping(path = "/tool-config/mappings", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> mappings(@RequestHeader Map<String, String> headers) {
        return dispatch("GET", "/api/lili/tool-config/mappings", List.of("tool-config", "mappings"), headers, null);
    }

    private ResponseEntity<Object> dispatch(String method, String path, List<String> parts, Map<String, String> headers, Map<String, Object> body) {
        String origin = originOf(headers);
        Map<String, String> h = headers == null ? new LinkedHashMap<>() : new LinkedHashMap<>(headers);
        boolean isMcp = parts.contains("mcp");

        // ---- 工具级 scope 分级（身份认证已由 AiAuthFilter 完成，能到这里即已通过）----
        // 仅对「携带 API Key」的 MCP 客户端做读写分级；浏览器 jsessionid 登录用户视为完全授权。
        if (isMcp && mcpAuthEnabled && mcpAuth != null) {
            String authorization = h.get("authorization");
            if (authorization == null) authorization = h.get("Authorization");
            String apiKey = h.get("x-api-key");
            if (apiKey == null) apiKey = h.get("X-API-Key");
            boolean hasApiKey = (authorization != null && authorization.toLowerCase().startsWith("bearer "))
                || (apiKey != null && !apiKey.isBlank());
            if (hasApiKey) {
                List<Scope> scopes = mcpAuth.resolveScopes(authorization, apiKey);
                if (scopes.isEmpty()) {
                    // Filter 已认证通过，理论上不会走到这里；保守 fail-closed
                    Result denied = Result.deny(401, "MCP_KEY_UNRESOLVED", "API key could not be resolved.");
                    return authFailure(denied);
                }
                Scope needed = requiredScope(method, body);
                if (needed == Scope.WRITE && !scopes.contains(Scope.WRITE) && !scopes.contains(Scope.ADMIN)) {
                    auditSink.record("system", "apikey-client", "mcp_scope_denied", "mcp_tool", clientIdOf(h),
                        Map.of("needed", "WRITE"));
                    return authFailure(Result.deny(403, "MCP_SCOPE_INSUFFICIENT",
                        "This tool requires write scope; presented key is read-only."));
                }
            }
            // 移除敏感头，避免 Api.java 将 authorization 误判为 research-bearer（bearer=null 会 503）
            h.remove("authorization"); h.remove("Authorization");
            h.remove("x-api-key"); h.remove("X-API-Key");
        }

        String url = origin + path;
        ApiRequest req = new ApiRequest(method, url, h, body);
        ApiResponse response = Api.handleLiliRequest(req, parts, INTERNAL_VIEW, dependencies());
        return ResponseEntity.status(response.status).headers(httpHeaders -> {
            response.headers.forEach((k, v) -> {
                if (!"Transfer-Encoding".equalsIgnoreCase(k) && !"Content-Length".equalsIgnoreCase(k)) httpHeaders.set(k, v);
            });
        }).body(response.body == null ? Collections.emptyMap() : response.body);
    }

    /** 判定本次 MCP 请求所需的最小 scope。 */
    private Scope requiredScope(String method, Map<String, Object> body) {
        if (!"POST".equals(method) || body == null) return Scope.READ; // GET 列目录只需 READ
        Object m = body.get("method");
        if (!"tools/call".equals(m)) return Scope.READ;                // initialize/ping/list 只需 READ
        Object paramsObj = body.get("params");
        Map<String, Object> params = paramsObj instanceof Map ? (Map<String, Object>) paramsObj : null;
        String toolName = params == null ? null : String.valueOf(params.get("name"));
        if (toolName == null || toolName.isEmpty()) return Scope.WRITE; // 未知调用保守按写处理
        RuntimeTools rt = null;
        try { rt = runtimeTools(); } catch (Exception ignore) { }
        if (rt != null) {
            for (RuntimeTools.RuntimeTool t : rt.discover().tools)
                if (toolName.equals(t.name))
                    return McpApiKeyAuth.requiresWriteScope(t.toMap()) ? Scope.WRITE : Scope.READ;
        }
        return Scope.WRITE; // 找不到定义时保守按写处理
    }

    /** 构造鉴权失败的 JSON-RPC 错误响应（与 Api.java 的 401 口径一致）。 */
    private static ResponseEntity<Object> authFailure(Result r) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", r.status == 429 ? -32029 : r.status == 403 ? -32003 : r.status == 503 ? -32001 : -32001);
        error.put("message", r.message);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("businessCode", r.error);
        data.put("authenticationRequired", r.status == 401 || r.status == 503);
        error.put("data", data);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", null);
        body.put("error", error);
        return ResponseEntity.status(r.status)
            .header("WWW-Authenticate", McpApiKeyAuth.wwwAuthenticate(r.error))
            .body(body);
    }

    /** 提取来源标识（优先真实 IP 头，取不到用 host）。 */
    private static String clientIdOf(Map<String, String> headers) {
        if (headers == null) return "unknown";
        String xff = headers.get("x-forwarded-for");
        if (xff == null) xff = headers.get("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        String ip = headers.get("x-real-ip");
        if (ip == null) ip = headers.get("X-Real-IP");
        if (ip != null && !ip.isBlank()) return ip.trim();
        String host = headers.get("host");
        if (host == null) host = headers.get("Host");
        return host == null ? "unknown" : host;
    }

    private static String originOf(Map<String, String> headers) {
        if (headers == null) return "http://localhost";
        String host = headers.get("host");
        if (host == null) host = headers.get("Host");
        if (host == null || host.isEmpty()) return "http://localhost";
        String proto = headers.get("x-forwarded-proto");
        if (proto == null) proto = headers.get("X-Forwarded-Proto");
        return (proto == null || proto.isEmpty() ? "http" : proto) + "://" + host;
    }
}
