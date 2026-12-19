package com.aec.ai.security;

import com.aec.ai.lili.McpApiKeyAuth;
import com.aec.ai.persistence.McpApiKeyStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * AI 服务鉴权过滤器（2026-12-05 安全整改）。
 *
 * <p>背景：nginx 将 /ai/api 直连 8110、绕过网关，此前 AI 服务无任何鉴权层，
 * 导致 /llm/settings、/mcp、/market-mcp/list 等敏感接口公网未授权可访问（生产实测坐实）。
 *
 * <p>方案：复用网关完全相同的登录态校验链路——请求头 jsessionid → Redis
 * {@code login_tokens:<token>} 存在性 → 值中 session 字段与 token 匹配 → 续期 3 小时。
 * 照搬 admin/gateway 已验证的依赖（spring-boot-starter-data-redis + Nacos aec-common 配置），
 * 不引入新基础设施；前端所有 AI 请求经 request.js 统一携带 jsessionid，调用链保持兼容。
 *
 * <p>白名单：仅 /health（探活）与 OPTIONS（预检）放行；其余全部要求有效登录态。
 */
@Component
public class AiAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AiAuthFilter.class);

    /** 与 CacheConstants.LOGIN_TOKEN_KEY 保持一致（AI 服务不依赖 common-core，故本地定义）。 */
    private static final String LOGIN_TOKEN_KEY = "login_tokens:";
    private static final String HEADER_JSESSIONID = "jsessionid";

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 是否启用 MCP 鉴权（默认启用；仅本机可信开发可显式关闭）。 */
    @Value("${ai.mcp.auth.enabled:true}")
    private boolean mcpAuthEnabled = true;

    /** 页面生成的调用方 Token 存储（db_ai）；memory 模式/未启用持久化时为 null。 */
    @Autowired(required = false)
    private McpApiKeyStore mcpApiKeyStore;

    /** 商用级 MCP API Key 鉴权（与登录态并行）；未配置 key 时 fail-closed。 */
    private volatile McpApiKeyAuth mcpApiKeyAuth;

    private McpApiKeyAuth mcpKeyAuth() {
        McpApiKeyAuth a = mcpApiKeyAuth;
        if (a == null) {
            synchronized (this) {
                a = mcpApiKeyAuth;
                if (a == null) {
                    String raw = System.getenv("AEC_MCP_API_KEYS");
                    if (raw == null) raw = System.getProperty("AEC_MCP_API_KEYS", "");
                    a = new McpApiKeyAuth(raw, (o, u, act, et, ei, meta) ->
                        log.info("[MCP_AUDIT] action={} keyId={} source={} meta={}", act, u, o, meta), mcpApiKeyStore);
                    mcpApiKeyAuth = a;
                    log.info("[ai-auth] MCP API Key auth initialized: configured={} keys={}",
                        a.isConfigured(), a.keyCount());
                }
            }
        }
        return a;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        String method = request.getMethod();

        // 白名单：探活接口 + 预检请求放行
        if (HttpMethod.OPTIONS.matches(method) || isWhitelisted(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean isMcp = isMcpPath(path);
        // 显式关闭鉴权（仅本机可信开发环境）：MCP 完全放行
        if (isMcp && !mcpAuthEnabled) {
            filterChain.doFilter(request, response);
            return;
        }
        String token = request.getHeader(HEADER_JSESSIONID);
        boolean valid = false;
        if (token != null && !token.isEmpty()) {
            try {
                String key = LOGIN_TOKEN_KEY + token;
                String userJson = stringRedisTemplate.opsForValue().get(key);
                if (userJson != null && !userJson.isEmpty()) {
                    JsonNode node = objectMapper.readTree(userJson);
                    JsonNode sessionNode = node.get("session");
                    // 与网关 SecurityGlobalFilter 一致：getSession().equals(token)
                    valid = sessionNode != null && token.equals(sessionNode.asText());
                    if (valid) {
                        // 与网关一致续期 3 小时
                        stringRedisTemplate.expire(key, 3, TimeUnit.HOURS);
                    }
                }
            } catch (Exception e) {
                // Redis 异常或 JSON 解析失败一律视为鉴权失败（fail-closed）
                logger.warn("[ai-auth] 鉴权校验异常: " + e.getMessage());
                valid = false;
            }
        }

        // MCP 端点：登录态无效时，允许 API Key 旁路（供外部 AI 客户端/IDE 使用）
        if (!valid && isMcp) {
            McpApiKeyAuth.Result r = mcpKeyAuth().authenticate(
                request.getHeader("Authorization"), request.getHeader("X-API-Key"), clientIp(request));
            if (r.ok) {
                request.setAttribute("mcp.apiKeyId", r.keyId);
                request.setAttribute("mcp.apiKeyScopes", r.scopes);
                valid = true;
            } else if (r.status == 429) {
                writeAuthError(response, 429, "MCP_AUTH_RATE_LIMITED", "Too many failed attempts.");
                return;
            }
        }

        if (!valid) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write(isMcp
                ? "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32001,\"message\":\"Authentication required.\",\"data\":{\"businessCode\":\"AUTHENTICATION_REQUIRED\"}}}"
                : "{\"code\":401,\"msg\":\"token已被禁止访问\"}");
            if (isMcp) response.setHeader("WWW-Authenticate", McpApiKeyAuth.wwwAuthenticate("invalid_token"));
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static void writeAuthError(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }

    private static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isEmpty()) return xff.split(",")[0].trim();
        String xr = request.getHeader("X-Real-IP");
        return xr != null && !xr.isEmpty() ? xr.trim() : request.getRemoteAddr();
    }

    private static boolean isMcpPath(String path) {
        return "/ai/api/v1/mcp".equals(path) || "/lili/mcp".equals(path);
    }

    private boolean isWhitelisted(String path) {
        // context-path 为空（AI 服务未配置），path 形如 /ai/api/v1/health 或 /lili/health
        if ("/ai/api/v1/health".equals(path) || "/lili/health".equals(path)) {
            return true;
        }
        // 安全整改（2026-12-16）：移除 /ai/api/v1/mcp 与 /lili/* 的放行。
        // 旧注释错误假设 MCP 工具全部 readOnlyHint=true，但 StoreWriteTools 实际注册了
        // readOnlyHint=false 的写工具，且该端点公网暴露、无鉴权（生产探测坐实）。
        // MCP 现在统一要求 jsessionid 登录态或有效 API Key；仅 health 探活保持开放。
        return false;
    }

    @Configuration
    static class Registration {
        @Bean
        public FilterRegistrationBean<AiAuthFilter> aiAuthFilterRegistration(AiAuthFilter filter) {
            FilterRegistrationBean<AiAuthFilter> reg = new FilterRegistrationBean<>(filter);
            reg.addUrlPatterns("/ai/api/v1/*", "/lili/*");
            reg.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return reg;
        }
    }
}
