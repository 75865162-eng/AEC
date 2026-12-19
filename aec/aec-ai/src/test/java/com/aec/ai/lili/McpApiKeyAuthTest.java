package com.aec.ai.lili;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aec.ai.lili.McpApiKeyAuth.Result;
import com.aec.ai.lili.McpApiKeyAuth.Scope;
import com.aec.ai.lili.Ports.AuditSink;

/** 商用级 MCP API Key 鉴权门禁的确定性安全测试。 */
class McpApiKeyAuthTest {

    private static final String PLAIN_RO = "a-very-long-read-only-secret-value-2026";
    private static final String PLAIN_RW = "a-very-long-read-write-secret-value-2026";
    private static final AuditSink NOOP = (o, u, a, et, ei, m) -> { };

    private static String config() {
        return "k_ro:" + McpApiKeyAuth.sha256(PLAIN_RO) + ":read;"
             + "k_rw:" + McpApiKeyAuth.sha256(PLAIN_RW) + ":read,write";
    }

    @Test
    void failClosedWhenNoKeysConfigured() {
        McpApiKeyAuth auth = new McpApiKeyAuth("", NOOP);
        assertFalse(auth.isConfigured());
        Result r = auth.authenticate("Bearer " + PLAIN_RO, null, "1.2.3.4");
        assertFalse(r.ok);
        assertEquals(503, r.status);
        assertEquals("MCP_AUTH_NOT_CONFIGURED", r.error);
    }

    @Test
    void bearerAndApiKeyBothAccepted() {
        McpApiKeyAuth auth = new McpApiKeyAuth(config(), NOOP);
        Result byBearer = auth.authenticate("Bearer " + PLAIN_RW, null, "ip-a");
        assertTrue(byBearer.ok);
        assertEquals("k_rw", byBearer.keyId);
        assertTrue(byBearer.has(Scope.WRITE));

        Result byHeader = auth.authenticate(null, PLAIN_RO, "ip-b");
        assertTrue(byHeader.ok);
        assertEquals("k_ro", byHeader.keyId);
        assertTrue(byHeader.has(Scope.READ));
        assertFalse(byHeader.has(Scope.WRITE));
    }

    @Test
    void caseInsensitiveBearerScheme() {
        McpApiKeyAuth auth = new McpApiKeyAuth(config(), NOOP);
        assertTrue(auth.authenticate("bearer " + PLAIN_RO, null, "ip").ok);
    }

    @Test
    void missingAndInvalidKeysRejected() {
        McpApiKeyAuth auth = new McpApiKeyAuth(config(), NOOP);
        Result missing = auth.authenticate(null, null, "ip");
        assertFalse(missing.ok);
        assertEquals("MISSING_API_KEY", missing.error);
        assertEquals(401, missing.status);

        Result invalid = auth.authenticate("Bearer wrong-key-value-1234567890", null, "ip");
        assertFalse(invalid.ok);
        assertEquals("INVALID_API_KEY", invalid.error);
    }

    @Test
    void failureCountingLocksSource() {
        McpApiKeyAuth auth = new McpApiKeyAuth(config(), NOOP, 3, 60_000L);
        for (int i = 0; i < 3; i++) {
            Result r = auth.authenticate("Bearer bad-key-" + i, null, "attacker-ip");
            assertFalse(r.ok);
            assertEquals(401, r.status);
        }
        // 第 4 次应触发锁定，即使这次带的是正确 Key
        Result locked = auth.authenticate("Bearer " + PLAIN_RW, null, "attacker-ip");
        assertFalse(locked.ok);
        assertEquals(429, locked.status);
        assertEquals("MCP_AUTH_RATE_LIMITED", locked.error);
        // 正常来源不受影响
        assertTrue(auth.authenticate("Bearer " + PLAIN_RO, null, "good-ip").ok);
    }

    @Test
    void auditEventsRecorded() {
        List<String> events = new ArrayList<>();
        AuditSink sink = (o, u, a, et, ei, m) -> events.add(a);
        McpApiKeyAuth auth = new McpApiKeyAuth(config(), sink);
        auth.authenticate("Bearer " + PLAIN_RW, null, "ip");
        auth.authenticate("Bearer bad", null, "ip");
        assertTrue(events.contains("mcp_auth_ok"));
        assertTrue(events.contains("mcp_auth_fail"));
        assertTrue(events.contains("mcp_auth_init"));
    }

    @Test
    void writeScopeDetectionBasedOnReadOnlyHint() {
        Map<String, Object> readOnlyAnn = Ports.jsonObject("readOnlyHint", true);
        Map<String, Object> readTool = Ports.jsonObject("annotations", readOnlyAnn);
        assertFalse(McpApiKeyAuth.requiresWriteScope(readTool));

        Map<String, Object> writeAnn = Ports.jsonObject("readOnlyHint", false);
        Map<String, Object> writeTool = Ports.jsonObject("annotations", writeAnn);
        assertTrue(McpApiKeyAuth.requiresWriteScope(writeTool));

        assertTrue(McpApiKeyAuth.requiresWriteScope(new LinkedHashMap<>())); // 无注解保守按写
        assertTrue(McpApiKeyAuth.requiresWriteScope(null));
    }

    @Test
    void plaintextKeyConfiguredIsHashedAndAccepted() {
        // 非 64-hex 视为明文，内部转 sha256 后仍可用，但记告警
        McpApiKeyAuth auth = new McpApiKeyAuth("k_plain:" + PLAIN_RO + ":read", NOOP);
        assertTrue(auth.isConfigured());
        assertTrue(auth.authenticate("Bearer " + PLAIN_RO, null, "ip").ok);
    }

    @Test
    void dynamicKeySourceWorksAndRevocationTakesEffect() {
        List<McpApiKeyAuth.KeySpec> dyn = new ArrayList<>();
        List<String> used = new ArrayList<>();
        McpApiKeyAuth.KeySource source = new McpApiKeyAuth.KeySource() {
            @Override public List<McpApiKeyAuth.KeySpec> activeKeys() { return new ArrayList<>(dyn); }
            @Override public void onUsed(String keyId) { used.add(keyId); }
        };
        McpApiKeyAuth auth = new McpApiKeyAuth("", NOOP, 10, 60_000L, source);
        assertFalse(auth.isConfigured());
        assertEquals(503, auth.authenticate("Bearer anything", null, "ip").status);

        String token = "dyn_read_token_1234567890";
        dyn.add(new McpApiKeyAuth.KeySpec("mk_1", McpApiKeyAuth.sha256(token), List.of(Scope.READ)));
        assertTrue(auth.isConfigured());
        assertEquals(1, auth.keyCount());
        Result ok = auth.authenticate("Bearer " + token, null, "ip");
        assertTrue(ok.ok);
        assertEquals("mk_1", ok.keyId);
        assertTrue(ok.has(Scope.READ));
        assertFalse(ok.has(Scope.WRITE));
        assertEquals(List.of("mk_1"), used);
        assertEquals(List.of(Scope.READ), auth.resolveScopes(null, token));

        // 吊销/删除后立即失效（DB 不再返回该 Key）
        dyn.clear();
        assertFalse(auth.isConfigured());
        assertFalse(auth.authenticate("Bearer " + token, null, "ip").ok);
        assertTrue(auth.resolveScopes("Bearer " + token, null).isEmpty());
    }

    @Test
    void dynamicSourceFailureDoesNotBreakStaticKeys() {
        McpApiKeyAuth.KeySource broken = () -> { throw new IllegalStateException("db down"); };
        McpApiKeyAuth auth = new McpApiKeyAuth(config(), NOOP, 10, 60_000L, broken);
        assertTrue(auth.isConfigured());
        assertTrue(auth.authenticate("Bearer " + PLAIN_RO, null, "ip").ok);
    }

    @Test
    void pageScopeParsingOnlyAllowsReadOrReadWrite() {
        assertEquals(List.of(Scope.READ), com.aec.ai.persistence.McpApiKeyStore.parseRequestedScopes("read"));
        assertEquals(List.of(Scope.READ, Scope.WRITE), com.aec.ai.persistence.McpApiKeyStore.parseRequestedScopes("read,write"));
        assertEquals(List.of(Scope.READ), com.aec.ai.persistence.McpApiKeyStore.parseRequestedScopes(""));
        assertThrows(IllegalArgumentException.class,
            () -> com.aec.ai.persistence.McpApiKeyStore.parseRequestedScopes("admin"));
    }

    @Test
    void sha256IsStable() {
        assertEquals(McpApiKeyAuth.sha256("abc"), McpApiKeyAuth.sha256("abc"));
        assertNotEquals(McpApiKeyAuth.sha256("abc"), McpApiKeyAuth.sha256("abd"));
        assertEquals(64, McpApiKeyAuth.sha256("abc").length());
    }
}
