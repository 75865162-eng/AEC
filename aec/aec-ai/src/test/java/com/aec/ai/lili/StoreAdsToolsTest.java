package com.aec.ai.lili;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * StoreAdsTools 确定性逻辑测试：不连数据库，验证能力边界与参数校验。
 * 重点是 2 个无能力工具必须明确返回 unsupported，绝不造数据；
 * 两个新工具（竞价建议 / 校验型预览）在无 transport / 无库时必须拒绝或如实标注，不编造数值。
 */
class StoreAdsToolsTest {

    private final StoreAdsTools tools = new StoreAdsTools(null);

    @Test
    void registersAllNineAdsTools() {
        List<RuntimeTools.ExtraSkillTool> list = tools.extraSkillTools();
        assertEquals(9, list.size());
        List<String> names = list.stream().map(x -> x.definition.name).toList();
        assertTrue(names.contains("ads_get_connection_status"));
        assertTrue(names.contains("ads_list_entities"));
        assertTrue(names.contains("ads_get_sync_status"));
        assertTrue(names.contains("ads_get_data_health"));
        assertTrue(names.contains("ads_list_recommendations"));
        assertTrue(names.contains("ads_get_bid_recommendations"));
        assertTrue(names.contains("ads_get_settings"));
        assertTrue(names.contains("ads_prepare_apply"));
        assertTrue(names.contains("ads_prepare_changes"));
        // 全部只读
        list.forEach(x -> assertTrue(x.definition.readOnly()));
    }

    @Test
    void twoCapabilityGapsReturnUnsupportedNotFakeData() throws Exception {
        String[] gaps = {"ads_get_settings", "ads_prepare_apply"};
        for (RuntimeTools.ExtraSkillTool tool : tools.extraSkillTools()) {
            for (String gap : gaps) {
                if (tool.definition.name.equals(gap)) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> r = (Map<String, Object>) tool.dispatch.execute(gap, Map.of("store_scope", "1"));
                    assertEquals(false, r.get("ok"));
                    assertEquals("capability_unsupported", r.get("error"));
                    assertNotNull(r.get("reason"));
                }
            }
        }
    }

    @Test
    void bidRecommendationsWithoutTransportRefusesRatherThanFabricates() throws Exception {
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) tools.getBidRecommendations(
            Map.of("store_scope", "1", "keyword_ids", "12345"));
        // 无 JDBC（归属无法核对）时，不会外呼也不会编造；如实返回空/错误而非 suggested_bid 猜测值。
        assertEquals(false, r.get("ok"));
        assertNotNull(r.get("error"));
    }

    @Test
    void bidRecommendationsRequiresKeywordIds() throws Exception {
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) tools.getBidRecommendations(Map.of("store_scope", "1"));
        assertEquals(false, r.get("ok"));
        assertEquals("keyword_ids_required", r.get("error"));
    }

    @Test
    void prepareChangesRejectsInvalidJsonAndEmpty() throws Exception {
        @SuppressWarnings("unchecked")
        Map<String, Object> bad = (Map<String, Object>) tools.prepareChanges(
            Map.of("store_scope", "1", "changes_json", "not-json"));
        assertEquals(false, bad.get("ok"));
        assertEquals("invalid_changes_json", bad.get("error"));
        @SuppressWarnings("unchecked")
        Map<String, Object> empty = (Map<String, Object>) tools.prepareChanges(
            Map.of("store_scope", "1", "changes_json", "[]"));
        assertEquals(false, empty.get("ok"));
        assertEquals("empty_changes_json", empty.get("error"));
    }

    @Test
    void prepareChangesWithoutDatasourceMarksNoDatasourceNotFake() throws Exception {
        String changes = "[{\"kind\":\"set_bid\",\"keyword_id\":123,\"target_value\":\"0.5\"}]";
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) tools.prepareChanges(
            Map.of("store_scope", "1", "changes_json", changes));
        assertEquals(true, r.get("ok"));
        assertEquals(false, r.get("writable"));
        assertEquals(false, r.get("executed"));
        assertNotNull(r.get("preview_id"));
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> preview = (java.util.List<Map<String, Object>>) r.get("preview");
        assertEquals(1, preview.size());
        assertEquals("no_datasource", preview.get(0).get("status"));
        assertNull(preview.get(0).get("before"));
    }

    @Test
    void invalidStoreScopeRejected() {
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) tools.listEntities(
            Map.of("store_scope", "not-a-number", "entity_type", "sp_campaigns"));
        assertEquals(false, r.get("ok"));
        assertEquals("invalid_store_scope", r.get("error"));
    }

    @Test
    void jsonSafeHandlesJdbcTypes() throws Exception {
        // 反射调用私有 jsonSafe，确认 java.sql.Date/BigDecimal/byte[] 被转成 JSON 安全类型
        var m = StoreAdsTools.class.getDeclaredMethod("jsonSafe", Object.class);
        m.setAccessible(true);
        assertTrue(m.invoke(tools, new java.sql.Date(0)) instanceof String);
        assertEquals(42L, m.invoke(tools, new java.math.BigDecimal("42")));
        assertTrue(m.invoke(tools, new byte[]{1, 2, 3}) instanceof String);
        assertEquals("x", m.invoke(tools, "x"));
    }

    @Test
    void unsupportedEntityTypeRejectedWithWhitelist() {
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) tools.listEntities(
            Map.of("store_scope", "123", "entity_type", "sp_does_not_exist"));
        assertEquals(false, r.get("ok"));
        assertEquals("entity_type_unsupported", r.get("error"));
        assertNotNull(r.get("supported"));
    }
}
