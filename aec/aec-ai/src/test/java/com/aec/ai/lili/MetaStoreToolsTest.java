package com.aec.ai.lili;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** MetaStoreTools 确定性测试：只补 meta_list_stores 一个工具，不连库验证契约。 */
class MetaStoreToolsTest {

    private final MetaStoreTools tools = new MetaStoreTools(null);

    @Test
    void registersExactlyOneTool() {
        List<RuntimeTools.ExtraSkillTool> list = tools.extraSkillTools();
        assertEquals(1, list.size());
        assertEquals("meta_list_stores", list.get(0).definition.name);
        assertTrue(list.get(0).definition.readOnly());
    }

    @Test
    void schemaIsEmptyObjectMatchingToolsJson() {
        Map<String, Object> schema = tools.extraSkillTools().get(0).definition.inputSchema;
        assertEquals("object", schema.get("type"));
        assertNotNull(schema.get("properties"));
        assertTrue(((Map<?, ?>) schema.get("properties")).isEmpty());
        assertNull(schema.get("required"));
    }

    @Test
    void descriptionMarksSnapshotNotLive() {
        String desc = tools.extraSkillTools().get(0).definition.description;
        assertTrue(desc.contains("已落库"));
        assertTrue(desc.contains("非实时"));
        assertTrue(desc.contains("store_scope"));
    }

    @Test
    void jsonSafeHandlesJdbcTypes() throws Exception {
        var m = MetaStoreTools.class.getDeclaredMethod("jsonSafe", Object.class);
        m.setAccessible(true);
        assertTrue(m.invoke(tools, new java.sql.Date(0)) instanceof String);
        assertEquals(42L, m.invoke(tools, new java.math.BigDecimal("42")));
        assertTrue(m.invoke(tools, new byte[]{1, 2, 3}) instanceof String);
        assertEquals("x", m.invoke(tools, "x"));
        // BIGINT UNSIGNED 大 ID 必须以字符串返回，转 double 会把 102184196314759643 舍入成 102184196314759648
        assertEquals("102184196314759643", m.invoke(tools, new java.math.BigInteger("102184196314759643")));
        assertEquals(42L, m.invoke(tools, new java.math.BigInteger("42")));
    }
}
