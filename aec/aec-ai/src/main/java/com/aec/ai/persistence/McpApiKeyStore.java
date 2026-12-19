package com.aec.ai.persistence;

import com.aec.ai.lili.McpApiKeyAuth;
import com.aec.ai.lili.McpApiKeyAuth.KeySource;
import com.aec.ai.lili.McpApiKeyAuth.KeySpec;
import com.aec.ai.lili.McpApiKeyAuth.Scope;
import org.springframework.jdbc.core.JdbcTemplate;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MCP 调用方 API Key 存储（页面「MCP 服务配置 → 调用方 Token」生成/吊销）。
 *
 * <p>安全约束：明文 token 仅在创建响应中返回一次，数据库只保存其 SHA-256（token_hash）与
 * 展示用前缀（token_prefix）；列表接口永不回传明文或哈希。鉴权时由 {@link McpApiKeyAuth}
 * 通过 {@link KeySource} 动态读取启用且未吊销的记录，与环境变量 AEC_MCP_API_KEYS 静态 Key 合并生效。
 *
 * <p>表 db_ai.ai_mcp_api_keys 由 mysql-init/69-mcp-api-keys.sql 幂等迁移创建。
 */
public final class McpApiKeyStore implements KeySource {

    private static final String TABLE = "ai_mcp_api_keys";
    private static final long TOUCH_INTERVAL_MS = 60_000L;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;

    public McpApiKeyStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** 列表视图（不含明文与哈希）：供管理页展示。 */
    public List<Map<String, Object>> list() {
        try {
            return jdbc.query("SELECT key_id,name,token_prefix,scopes,enabled,created_at,last_used_at,revoked_at "
                + "FROM " + TABLE + " ORDER BY created_at DESC", (rs, rowNum) -> {
                Map<String, Object> m = new LinkedHashMap<>();
                long revokedAt = rs.getLong("revoked_at");
                boolean enabled = rs.getBoolean("enabled");
                m.put("keyId", rs.getString("key_id"));
                m.put("name", rs.getString("name"));
                m.put("tokenPrefix", rs.getString("token_prefix"));
                m.put("scopes", rs.getString("scopes"));
                m.put("enabled", enabled);
                m.put("active", enabled && revokedAt == 0);
                m.put("createdAt", rs.getLong("created_at"));
                m.put("lastUsedAt", rs.getLong("last_used_at"));
                m.put("revokedAt", revokedAt);
                return m;
            });
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /**
     * 生成一个新 token（明文仅在此返回一次）。scope 支持 {@code read} 或 {@code read,write}；
     * 页面不发放 admin。非法 scope 抛 {@link IllegalArgumentException}。
     */
    public Map<String, Object> create(String name, String scopeSpec) {
        List<Scope> scopes = parseRequestedScopes(scopeSpec);
        boolean write = scopes.contains(Scope.WRITE);
        String plain = (write ? "aec_rw_" : "aec_ro_") + randomToken(32);
        String keyId = "mk_" + randomToken(9);
        String hash = McpApiKeyAuth.sha256(plain);
        String prefix = plain.substring(0, Math.min(12, plain.length()));
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty()) cleanName = "Agent Token";
        if (cleanName.length() > 100) cleanName = cleanName.substring(0, 100);
        String scopeText = write ? "read,write" : "read";
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO " + TABLE
                + "(key_id,name,token_hash,token_prefix,scopes,enabled,created_at,last_used_at,revoked_at) "
                + "VALUES(?,?,?,?,?,1,?,0,0)",
            keyId, cleanName, hash, prefix, scopeText, now);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keyId", keyId);
        out.put("name", cleanName);
        out.put("scopes", scopeText);
        out.put("token", plain);
        out.put("tokenPrefix", prefix);
        out.put("createdAt", now);
        out.put("notice", "token 仅本次显示，请立即复制保存；服务端只保存 SHA-256 哈希，无法再次查看明文。");
        return out;
    }

    /** 吊销（软删除）：立即失效但保留记录用于审计。 */
    public boolean revoke(String keyId) {
        long now = System.currentTimeMillis();
        return jdbc.update("UPDATE " + TABLE + " SET enabled=0, revoked_at=? WHERE key_id=? AND revoked_at=0",
            now, keyId) > 0;
    }

    /** 物理删除一条记录（管理页清理已吊销记录）。 */
    public boolean delete(String keyId) {
        return jdbc.update("DELETE FROM " + TABLE + " WHERE key_id=?", keyId) > 0;
    }

    /** 动态 Key 来源：每次鉴权实时读取启用且未吊销的 Key（吊销立即生效）。 */
    @Override
    public List<KeySpec> activeKeys() {
        List<KeySpec> out = new ArrayList<>();
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT key_id,token_hash,scopes FROM " + TABLE + " WHERE enabled=1 AND revoked_at=0");
        for (Map<String, Object> row : rows) {
            Object id = row.get("key_id");
            Object hash = row.get("token_hash");
            if (id == null || hash == null) continue;
            out.add(new KeySpec(String.valueOf(id), String.valueOf(hash), parseScopes(String.valueOf(row.get("scopes")))));
        }
        return out;
    }

    /** 认证成功回写最近使用时间（60 秒节流，避免每次 MCP 请求都写库）。 */
    @Override
    public void onUsed(String keyId) {
        long now = System.currentTimeMillis();
        try {
            jdbc.update("UPDATE " + TABLE + " SET last_used_at=? WHERE key_id=? AND last_used_at<?",
                now, keyId, now - TOUCH_INTERVAL_MS);
        } catch (Exception ignore) { }
    }

    /** 页面只允许 read 或 read,write（自动包含 read）；不发放 admin。 */
    public static List<Scope> parseRequestedScopes(String scopeSpec) {
        String raw = scopeSpec == null ? "" : scopeSpec.trim().toLowerCase(Locale.ROOT);
        if (raw.isEmpty()) return List.of(Scope.READ);
        boolean read = false, write = false;
        for (String part : raw.replace("|", ",").split(",")) {
            String v = part.trim();
            if (v.isEmpty()) continue;
            if ("read".equals(v)) read = true;
            else if ("write".equals(v)) write = true;
            else throw new IllegalArgumentException("INVALID_SCOPE: 仅支持 read 或 read,write");
        }
        if (write) return List.of(Scope.READ, Scope.WRITE);
        return read ? List.of(Scope.READ) : List.of(Scope.READ);
    }

    private static List<Scope> parseScopes(String raw) {
        try { return parseRequestedScopes(raw); }
        catch (IllegalArgumentException e) { return List.of(Scope.READ); }
    }

    private static String randomToken(int numBytes) {
        byte[] buf = new byte[numBytes];
        RANDOM.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }
}
