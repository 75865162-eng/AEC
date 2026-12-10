package com.aec.ai.lili;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * StoreAdsTools 确定性逻辑测试：不连数据库，验证能力边界与参数校验。
 * 重点是 2 个无能力工具必须明确返回 unsupported，绝不造数据；
 * 竞价建议基于真实报表数据 + 通用规则推导（纯函数，确定性可测），无库时拒绝不造数值；
 * 校验型预览在无库时如实标注，不编造校验结果。
 */
class StoreAdsToolsTest {

    private final StoreAdsTools tools = new StoreAdsTools(null);

    @Test
    void registersAllTwelveAdsTools() {
        List<RuntimeTools.ExtraSkillTool> list = tools.extraSkillTools();
        assertEquals(12, list.size());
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
        // v2.2 新增的 3 个表现数据工具
        assertTrue(names.contains("ads_get_keyword_performance"));
        assertTrue(names.contains("ads_get_campaign_performance"));
        assertTrue(names.contains("ads_get_product_signals"));
        // 全部只读
        list.forEach(x -> assertTrue(x.definition.readOnly()));
    }

    @Test
    void newPerformanceToolsRejectInvalidScopeWithoutDatasource() throws Exception {
        // 无 JDBC 时，3 个新工具先做参数校验：非法 scope 必须拒绝，绝不造数据。
        @SuppressWarnings("unchecked")
        Map<String, Object> kw = (Map<String, Object>) tools.getKeywordPerformance(
            Map.of("store_scope", "not-a-number"));
        assertEquals(false, kw.get("ok"));
        assertEquals("invalid_store_scope", kw.get("error"));
        @SuppressWarnings("unchecked")
        Map<String, Object> camp = (Map<String, Object>) tools.getCampaignPerformance(
            Map.of("store_scope", "not-a-number"));
        assertEquals(false, camp.get("ok"));
        assertEquals("invalid_store_scope", camp.get("error"));
        // product_signals 无 scope 参数，无数据源时如实拒绝而非造数据
        @SuppressWarnings("unchecked")
        Map<String, Object> prod = (Map<String, Object>) tools.getProductSignals(Map.of());
        assertEquals(false, prod.get("ok"));
        assertEquals("datasource_unavailable", prod.get("error"));
    }

    @Test
    void perfLimitAndOffsetHelpersCapCorrectly() throws Exception {
        var clampPerf = StoreAdsTools.class.getDeclaredMethod("clampPerf", Object.class);
        clampPerf.setAccessible(true);
        assertEquals(2000, clampPerf.invoke(tools, new Object[]{null}));
        assertEquals(500, clampPerf.invoke(tools, new Object[]{500}));
        assertEquals(2000, clampPerf.invoke(tools, new Object[]{99999}));
        var offsetOf = StoreAdsTools.class.getDeclaredMethod("offsetOf", Object.class);
        offsetOf.setAccessible(true);
        assertEquals(0L, ((Number) offsetOf.invoke(tools, new Object[]{null})).longValue());
        assertEquals(200L, ((Number) offsetOf.invoke(tools, new Object[]{200})).longValue());
        assertEquals(0L, ((Number) offsetOf.invoke(tools, new Object[]{-5})).longValue());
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
    void bidRecommendationsWithoutDatasourceRefusesRatherThanFabricates() throws Exception {
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) tools.getBidRecommendations(
            Map.of("store_scope", "1", "keyword_ids", "12345"));
        // 无 JDBC（读不到真实报表）时，不会编造建议价；如实返回 datasource_unavailable。
        assertEquals(false, r.get("ok"));
        assertEquals("datasource_unavailable", r.get("error"));
    }

    private static Map<String, Object> term(double bid, String state) {
        Map<String, Object> t = new java.util.LinkedHashMap<>();
        t.put("keywordtext", "test kw"); t.put("matchtype", "EXACT");
        t.put("bid", bid); t.put("state", state);
        return t;
    }

    @Test
    void deriveBidAdviceRulesAreDeterministicAndNeverFabricate() {
        // perf = [impressions, clicks, cost, conversions, sales, reportDays]
        Map<String, Object> noImp = StoreAdsTools.deriveBidAdvice(1L, term(1.0, "enabled"),
            new double[]{0, 0, 0, 0, 0, 7});
        assertEquals("raise", noImp.get("action"));
        assertEquals("1.1", noImp.get("suggested_bid"));

        Map<String, Object> highAcos = StoreAdsTools.deriveBidAdvice(2L, term(1.0, "enabled"),
            new double[]{1000, 100, 50, 5, 50, 7}); // acos=50/50=1.0 -> 但 conv>0 先命中 acos>0.5
        assertEquals("lower", highAcos.get("action"));
        assertEquals("0.85", highAcos.get("suggested_bid"));

        Map<String, Object> noConv = StoreAdsTools.deriveBidAdvice(3L, term(1.0, "enabled"),
            new double[]{1000, 5, 20, 0, 0, 7}); // cost>0 且 conv=0 -> 降价20%
        assertEquals("lower", noConv.get("action"));
        assertEquals("0.8", noConv.get("suggested_bid"));

        Map<String, Object> poorCvr = StoreAdsTools.deriveBidAdvice(4L, term(1.0, "enabled"),
            new double[]{5000, 100, 10, 1, 40, 7}); // acos=0.25 健康但 cvr=1%<2% 且 clicks>=20 -> 降价15%
        assertEquals("lower", poorCvr.get("action"));
        assertEquals("0.85", poorCvr.get("suggested_bid"));

        Map<String, Object> healthy = StoreAdsTools.deriveBidAdvice(5L, term(1.0, "enabled"),
            new double[]{5000, 100, 10, 10, 40, 7}); // acos=0.25, cvr=10% -> hold
        assertEquals("hold", healthy.get("action"));
        assertEquals("1", healthy.get("suggested_bid"));

        Map<String, Object> insufficient = StoreAdsTools.deriveBidAdvice(6L, term(1.0, "enabled"),
            new double[]{0, 0, 0, 0, 0, 0}); // 无报表数据 -> insufficient_data
        assertEquals("insufficient_data", insufficient.get("status"));
        assertEquals(null, insufficient.get("suggested_bid"));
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
