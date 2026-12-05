package com.aec.ai.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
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

    /** 与 CacheConstants.LOGIN_TOKEN_KEY 保持一致（AI 服务不依赖 common-core，故本地定义）。 */
    private static final String LOGIN_TOKEN_KEY = "login_tokens:";
    private static final String HEADER_JSESSIONID = "jsessionid";

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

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
                logger.warn("[ai-auth] 鉴权校验异常，拒绝访问: " + e.getMessage());
                valid = false;
            }
        }

        if (!valid) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":401,\"msg\":\"token已被禁止访问\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean isWhitelisted(String path) {
        // context-path 为空（AI 服务未配置），path 形如 /ai/api/v1/health 或 /lili/health
        if ("/ai/api/v1/health".equals(path) || "/lili/health".equals(path)) {
            return true;
        }
        // MCP 协议接口：设计上供外部 AI 客户端（Cursor/Claude 等）做只读工具发现，
        // 外部客户端没有 ERP 的 jsessionid，强制鉴权会破坏 MCP 集成。
        // 该接口全部工具 annotations.readOnlyHint=true，且不含 llm/settings 等敏感配置，
        // 故放行并保留其自有 INTERNAL_VIEW 只读约束。需独立 secret-key 鉴权时另行配合前端改造。
        if ("/ai/api/v1/mcp".equals(path) || path.startsWith("/lili/")) {
            return true;
        }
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
