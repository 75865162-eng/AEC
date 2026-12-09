package com.aec.ai.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.aec.ai.lili.Api;
import com.aec.ai.lili.ErpReadOnlyTransport;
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
            StoreAdsTools ads = new StoreAdsTools(bizJdbcTemplate, transport);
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
        String url = origin + path;
        ApiRequest req = new ApiRequest(method, url, h, body);
        ApiResponse response = Api.handleLiliRequest(req, parts, INTERNAL_VIEW, dependencies());
        return ResponseEntity.status(response.status).headers(httpHeaders -> {
            response.headers.forEach((k, v) -> {
                if (!"Transfer-Encoding".equalsIgnoreCase(k) && !"Content-Length".equalsIgnoreCase(k)) httpHeaders.set(k, v);
            });
        }).body(response.body == null ? Collections.emptyMap() : response.body);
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
