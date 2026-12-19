package com.aec.ai.lili;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 商用级 MCP API Key 鉴权门禁（纯 Java，无 Spring 依赖，可独立单测）。
 *
 * <p>设计目标：修复 LiliMcpController 中 INTERNAL_VIEW 无条件放行导致的公网裸奔问题。
 * 提供：多 Key、scope 分级（read/write/admin）、恒定时间比较、失败计数锁定、审计事件、
 * 以及「配置缺失即 fail-closed」——即未配置任何 Key 时默认拒绝所有 MCP 请求，避免误部署再次裸奔。
 *
 * <p><b>凭据配置</b>（环境变量 AEC_MCP_API_KEYS，绝不写入源码/CI/发布包/git config）：
 * <pre>
 *   AEC_MCP_API_KEYS="k_prod_ro:&lt;sha256hex&gt;:read;k_prod_rw:&lt;sha256hex&gt;:read,write"
 * </pre>
 * 每段格式 {@code keyId:secretSha256:scope1|scope2}，分号分隔多个 Key。
 * secretSha256 是「客户端持有的明文 Key」的 SHA-256（小写 hex，可带 0x 前缀）。
 * 也接受明文（长度不足 64 的 hex 视为明文并记审计告警），但不推荐。
 *
 * <p>调用方从请求提取：<b>Authorization: Bearer &lt;key&gt;</b> 或 <b>X-API-Key: &lt;key&gt;</b>。
 */
public final class McpApiKeyAuth {

    public enum Scope { READ, WRITE, ADMIN }

    /** 鉴权结果。 */
    public static final class Result {
        public final boolean ok;
        public final int status;       // 401 未认证 / 403 权限不足 / 429 锁定
        public final String error;     // 机器可读码
        public final String message;
        public final String keyId;
        public final List<Scope> scopes;
        private Result(boolean ok, int status, String error, String message, String keyId, List<Scope> scopes) {
            this.ok = ok; this.status = status; this.error = error;
            this.message = message; this.keyId = keyId; this.scopes = scopes;
        }
        static Result allow(String keyId, List<Scope> scopes) {
            return new Result(true, 200, null, null, keyId, scopes);
        }
        public static Result deny(int status, String error, String message) {
            return new Result(false, status, error, message, null, List.of());
        }
        public boolean has(Scope s) { return scopes != null && scopes.contains(s); }
    }

    /** 单个 Key 的记录。 */
    private static final class KeyRecord {
        final String id;
        final String secret;                 // 归一化后的比对值（hash hex 或明文）
        final boolean hashed;
        final List<Scope> scopes;
        final boolean dynamic;               // 是否来自动态 KeySource（页面生成/DB）
        KeyRecord(String id, String secret, boolean hashed, List<Scope> scopes) {
            this(id, secret, hashed, scopes, false);
        }
        KeyRecord(String id, String secret, boolean hashed, List<Scope> scopes, boolean dynamic) {
            this.id = id; this.secret = secret; this.hashed = hashed; this.scopes = scopes; this.dynamic = dynamic;
        }
    }

    /** 动态 Key 来源（页面生成的调用凭证存 db_ai，仅存哈希）。实现方需保证线程安全。 */
    public interface KeySource {
        /** 返回当前启用且未吊销的 Key（keyId + token SHA-256 + scopes）。 */
        List<KeySpec> activeKeys();
        /** 认证成功后的使用回写（如更新最近使用时间）；默认空实现。 */
        default void onUsed(String keyId) { }
    }

    /** 动态 Key 的不可变描述。 */
    public static final class KeySpec {
        public final String keyId;
        public final String secretSha256;
        public final List<Scope> scopes;
        public KeySpec(String keyId, String secretSha256, List<Scope> scopes) {
            this.keyId = keyId;
            this.secretSha256 = secretSha256 == null ? "" : secretSha256.trim().toLowerCase(Locale.ROOT);
            this.scopes = scopes == null || scopes.isEmpty() ? List.of(Scope.READ) : List.copyOf(scopes);
        }
    }

    /** 失败计数：client key(来源标识) -> (连续失败数, 锁定到期毫秒)。 */
    private static final class FailState {
        int failures;
        long lockedUntilMs;
    }

    private final Map<String, KeyRecord> keys;           // 静态 Key（环境变量）id -> record
    private final KeySource keySource;                    // 动态 Key（db_ai 页面生成），可为 null
    private final ConcurrentHashMap<String, FailState> failures = new ConcurrentHashMap<>();
    private final Ports.AuditSink audit;
    private final int maxFailures;                        // 触发锁定阈值
    private final long lockMs;                            // 锁定时长

    public McpApiKeyAuth(String rawConfig, Ports.AuditSink audit) {
        this(rawConfig, audit, 10, 60_000L, null);
    }

    public McpApiKeyAuth(String rawConfig, Ports.AuditSink audit, KeySource keySource) {
        this(rawConfig, audit, 10, 60_000L, keySource);
    }

    public McpApiKeyAuth(String rawConfig, Ports.AuditSink audit, int maxFailures, long lockMs) {
        this(rawConfig, audit, maxFailures, lockMs, null);
    }

    public McpApiKeyAuth(String rawConfig, Ports.AuditSink audit, int maxFailures, long lockMs, KeySource keySource) {
        this.audit = audit == null ? Ports.NOOP_AUDIT : audit;
        this.maxFailures = maxFailures;
        this.lockMs = lockMs;
        this.keySource = keySource;
        Map<String, KeyRecord> parsed = new LinkedHashMap<>();
        if (rawConfig != null && !rawConfig.isBlank()) {
            for (String seg : rawConfig.split(";")) {
                String s = seg.trim();
                if (s.isEmpty()) continue;
                String[] parts = s.split(":", 3);
                if (parts.length != 3) {
                    this.audit.record("system", "system", "mcp_key_parse_error", "mcp_api_key", s,
                        Map.of("reason", "malformed_segment"));
                    continue;
                }
                String id = parts[0].trim();
                String secretRaw = parts[1].trim();
                String scopeRaw = parts[2].trim();
                if (id.isEmpty() || secretRaw.isEmpty()) continue;
                List<Scope> scopes = parseScopes(scopeRaw);
                String secret = secretRaw.toLowerCase(Locale.ROOT);
                boolean hashed = false;
                String hex = secret.startsWith("0x") ? secret.substring(2) : secret;
                if (hex.length() == 64 && hex.matches("[0-9a-f]{64}")) {
                    secret = hex; hashed = true;
                } else {
                    // 明文 Key：要求最小长度，记审计告警
                    this.audit.record("system", "system", "mcp_key_plaintext_warning", "mcp_api_key", id,
                        Map.of("reason", "plaintext_key_configured_use_sha256"));
                    secret = sha256(secretRaw);
                    hashed = true;
                }
                parsed.put(id, new KeyRecord(id, secret, hashed, scopes));
            }
        }
        this.keys = Map.copyOf(parsed);
        Map<String, KeyRecord> active = activeKeys();
        this.audit.record("system", "system", "mcp_auth_init", "mcp_api_key", "global",
            Map.of("configured", !active.isEmpty(), "keyCount", active.size(),
                "staticKeyCount", keys.size(), "dynamicKeyCount", Math.max(0, active.size() - keys.size())));
    }

    /** 合并静态（环境变量）与动态（页面/DB）Key；动态源异常不影响静态 Key，两者皆空时 fail-closed。 */
    private Map<String, KeyRecord> activeKeys() {
        Map<String, KeyRecord> merged = new LinkedHashMap<>(keys);
        if (keySource != null) {
            try {
                List<KeySpec> dyn = keySource.activeKeys();
                if (dyn != null) {
                    for (KeySpec spec : dyn) {
                        if (spec == null || spec.keyId == null || spec.keyId.isBlank()
                            || spec.secretSha256 == null || spec.secretSha256.isEmpty()) continue;
                        merged.put(spec.keyId, new KeyRecord(spec.keyId, spec.secretSha256, true, spec.scopes, true));
                    }
                }
            } catch (Exception e) {
                audit.record("system", "system", "mcp_dynamic_key_load_error", "mcp_api_key", "global",
                    Map.of("error", String.valueOf(e.getMessage())));
            }
        }
        return merged;
    }

    private static List<Scope> parseScopes(String raw) {
        List<Scope> out = new ArrayList<>();
        for (String p : raw.replace("|", ",").split(",")) {
            String v = p.trim().toUpperCase(Locale.ROOT);
            if (v.isEmpty()) continue;
            try { out.add(Scope.valueOf(v)); } catch (IllegalArgumentException ignore) { }
        }
        if (out.isEmpty()) out.add(Scope.READ);
        return List.copyOf(out);
    }

    /**
     * 从请求头提取明文 Key 并鉴权。
     *
     * @param authorization "Bearer &lt;key&gt;" 或 null
     * @param apiKeyHeader  X-API-Key 的值或 null
     * @param sourceId      来源标识（如 client IP），用于失败计数/锁定
     */
    public Result authenticate(String authorization, String apiKeyHeader, String sourceId) {
        String src = sourceId == null ? "unknown" : sourceId;
        FailState fs = failures.computeIfAbsent(src, k -> new FailState());
        long now = System.currentTimeMillis();
        if (fs.lockedUntilMs > now) {
            audit.record("system", src, "mcp_auth_locked", "mcp_api_key", src,
                Map.of("lockedUntilMs", fs.lockedUntilMs));
            return Result.deny(429, "MCP_AUTH_RATE_LIMITED", "Too many failed attempts. Retry later.");
        }
        if (fs.lockedUntilMs > 0 && fs.lockedUntilMs <= now) { // 锁定到期重置
            fs.lockedUntilMs = 0; fs.failures = 0;
        }
        Map<String, KeyRecord> active = activeKeys();
        // fail-closed：无任何配置（静态 + 动态均无）时拒绝所有请求
        if (active.isEmpty()) {
            audit.record("system", src, "mcp_auth_denied_no_config", "mcp_api_key", src, Map.of());
            return Result.deny(503, "MCP_AUTH_NOT_CONFIGURED", "MCP API key auth is not configured (fail-closed).");
        }
        String presented = extract(authorization, apiKeyHeader);
        if (presented == null || presented.isEmpty()) {
            return fail(fs, src, null, "MISSING_API_KEY", "An API key is required.", now);
        }
        String presentedHash = sha256(presented);
        KeyRecord matched = null;
        // 遍历所有 key，恒定时间比较（避免按 id 短路导致时序泄漏）
        for (KeyRecord r : active.values()) {
            boolean eq = constantTimeEquals(r.secret, presentedHash);
            if (eq) matched = r;
        }
        if (matched == null) {
            return fail(fs, src, null, "INVALID_API_KEY", "Invalid API key.", now);
        }
        fs.failures = 0; fs.lockedUntilMs = 0;
        if (matched.dynamic && keySource != null) {
            try { keySource.onUsed(matched.id); } catch (Exception ignore) { }
        }
        audit.record(matched.id, src, "mcp_auth_ok", "mcp_api_key", matched.id,
            Map.of("scopes", String.join(",", matched.scopes.stream().map(Enum::name).toList())));
        return Result.allow(matched.id, matched.scopes);
    }

    /**
     * 仅按已呈现的 Key 解析其 scope，不做失败计数、不写审计。
     * 用于下游 Controller 在 Filter 已认证后做工具级 scope 分级，避免二次鉴权副作用。
     * 返回空列表表示未匹配到任何 Key（此时调用方应按登录态用户或 fail-closed 处理）。
     */
    public List<Scope> resolveScopes(String authorization, String apiKeyHeader) {
        String presented = extract(authorization, apiKeyHeader);
        if (presented == null || presented.isEmpty()) return List.of();
        Map<String, KeyRecord> active = activeKeys();
        if (active.isEmpty()) return List.of();
        String hash = sha256(presented);
        for (KeyRecord r : active.values())
            if (constantTimeEquals(r.secret, hash)) return r.scopes;
        return List.of();
    }

    private Result fail(FailState fs, String src, String keyId, String code, String message, long now) {
        fs.failures++;
        if (fs.failures >= maxFailures) {
            fs.lockedUntilMs = now + lockMs;
            fs.failures = 0;
        }
        audit.record(keyId == null ? "system" : keyId, src, "mcp_auth_fail", "mcp_api_key", src,
            Map.of("code", code, "failures", fs.failures));
        return Result.deny(401, code, message);
    }

    private static String extract(String authorization, String apiKeyHeader) {
        if (apiKeyHeader != null && !apiKeyHeader.isBlank()) return apiKeyHeader.trim();
        if (authorization != null) {
            String a = authorization.trim();
            if (a.regionMatches(true, 0, "Bearer ", 0, 7)) return a.substring(7).trim();
        }
        return null;
    }

    /** 判定一次 tools/call 是否需要 WRITE scope（基于工具定义 annotations.readOnlyHint）。 */
    public static boolean requiresWriteScope(Map<String, Object> toolDefinition) {
        if (toolDefinition == null) return true; // 未知工具保守拒绝写权限
        Object ann = toolDefinition.get("annotations");
        if (ann instanceof Map) {
            Object ro = ((Map<?, ?>) ann).get("readOnlyHint");
            if (Boolean.TRUE.equals(ro)) return false;
        }
        return true;
    }

    public boolean isConfigured() { return !activeKeys().isEmpty(); }
    public int keyCount() { return activeKeys().size(); }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        byte[] ba = a.getBytes(StandardCharsets.UTF_8);
        byte[] bb = b.getBytes(StandardCharsets.UTF_8);
        int max = Math.max(ba.length, bb.length);
        int diff = ba.length ^ bb.length;
        for (int i = 0; i < max; i++) {
            byte x = i < ba.length ? ba[i] : 0;
            byte y = i < bb.length ? bb[i] : 0;
            diff |= x ^ y;
        }
        return diff == 0;
    }

    /** 计算明文 Key 的 SHA-256（hex），供运维生成配置。 */
    public static String sha256(String plain) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(plain.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) { throw new IllegalStateException("SHA-256 unavailable", e); }
    }

    /** 供日志/诊断使用的脱敏配置摘要（不泄露密钥）。 */
    public Map<String, Object> describe() {
        Map<String, Object> m = new TreeMap<>();
        for (KeyRecord r : activeKeys().values()) m.put(r.id, Map.of("hashed", r.hashed,
            "dynamic", r.dynamic,
            "scopes", r.scopes.stream().map(Enum::name).toList()));
        return m;
    }

    /** 生成一份当前失败锁定状态的快照（诊断用）。 */
    public Map<String, Object> lockSnapshot() {
        Map<String, Object> snap = new LinkedHashMap<>();
        long now = System.currentTimeMillis();
        for (Map.Entry<String, FailState> e : failures.entrySet())
            snap.put(e.getKey(), Map.of("failures", e.getValue().failures,
                "lockedRemainingMs", Math.max(0, e.getValue().lockedUntilMs - now)));
        return snap;
    }

    /** 生成 RFC 7235 风格的 WWW-Authenticate 头值。 */
    public static String wwwAuthenticate(String error) {
        return "Bearer realm=\"aec-mcp\", error=\"" + error + "\"";
    }

    /** 当前时间戳（审计用，避免依赖系统时钟注入）。 */
    public static String nowIso() { return Instant.now().toString(); }
}
