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
    void sha256IsStable() {
        assertEquals(McpApiKeyAuth.sha256("abc"), McpApiKeyAuth.sha256("abc"));
        assertNotEquals(McpApiKeyAuth.sha256("abc"), McpApiKeyAuth.sha256("abd"));
        assertEquals(64, McpApiKeyAuth.sha256("abc").length());
    }
}
