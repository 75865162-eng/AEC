package com.aec.ai.lili;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aec.ai.lili.RuntimeTools.ExtraSkillTool;

/**
 * StoreWriteTools 闸门逻辑确定性测试：不连数据库、不连 ERP，验证
 * ① 7 个写工具注册且 writeGated=true；② 缺 biz 连接时 prepare fail-closed；
 * ③ confirm 阶段 plan/确认短语校验；④ 业务参数构建正确（含 JSON 解析）。
 */
class StoreWriteToolsTest {

    private final StoreWriteTools tools = new StoreWriteTools(null, null, "102184196314759643");

    private static final String[] EXPECTED = {
        "ads_create_campaign", "ads_update_campaign", "ads_delete_campaigns",
        "ads_create_budget_rule", "ads_update_budget_rule",
        "ads_create_bidding_rule", "ads_update_bidding_rule", "ads_update_keywords"
    };

    @Test
    void registersExactlyEightWriteToolsAllWriteGated() {
        List<ExtraSkillTool> list = tools.extraSkillTools();
        assertEquals(8, list.size());
        for (String name : EXPECTED) {
            ExtraSkillTool t = list.stream().filter(x -> x.definition.name.equals(name)).findFirst().orElse(null);
            assertNotNull(t, "missing " + name);
            assertTrue(t.writeGated, name + " must be writeGated");
            assertFalse(t.definition.readOnly(), name + " must be non-readOnly");
            assertEquals(Boolean.TRUE, t.definition.annotations.get("destructiveHint"));
        }
    }

    @Test
    void runtimeRegistryIncludesWriteToolsAsApprovalRequired() {
        // 通过 Options 注入后，discover 应放行 writeGated 工具并标 APPROVAL_REQUIRED。
        RuntimeTools.Options opts = new RuntimeTools.Options();
        opts.extraSkillTools.addAll(tools.extraSkillTools());
        RuntimeTools rt = RuntimeTools.createRuntimeTools(List.of(), opts);
        RuntimeTools.DiscoveryResult discovery = rt.discover();
        Map<String, RuntimeTools.RuntimeTool> byName = new java.util.LinkedHashMap<>();
        for (RuntimeTools.RuntimeTool t : discovery.tools) byName.put(t.name, t);
        for (String name : EXPECTED) {
            RuntimeTools.RuntimeTool t = byName.get(name);
            assertNotNull(t, "not in registry: " + name);
            assertEquals(RuntimeTools.Permission.APPROVAL_REQUIRED, t.permission);
            assertEquals(RuntimeTools.Availability.AVAILABLE, t.availability);
        }
    }

    @Test
    void prepareFailsClosedWithoutBizConnection() throws Exception {
        // jdbc=null：跨租户校验无法进行，prepare 必须拒绝（不生成 plan、不写）。
        for (String name : EXPECTED) {
            ExtraSkillTool t = tools.extraSkillTools().stream()
                .filter(x -> x.definition.name.equals(name)).findFirst().orElseThrow();
            Map<String, Object> args = Map.of("phase", "prepare", "store_scope", "123456",
                "campaign_type", "SP", "changes_json", "{}", "campaign_ids", "1,2", "rule_json", "{}");
            @SuppressWarnings("unchecked")
            Map<String, Object> r = (Map<String, Object>) t.dispatch.execute(name, args);
            assertEquals(false, r.get("ok"), name + " must fail-closed");
            assertEquals("profile_not_found", r.get("error"));
            assertNull(r.get("confirm_phrase"), "no plan without cross-tenant check");
        }
    }

    @Test
    void confirmWithoutPlanOrPhraseRejected() throws Exception {
        ExtraSkillTool t = tools.extraSkillTools().stream()
            .filter(x -> x.definition.name.equals("ads_update_budget_rule")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) t.dispatch.execute("ads_update_budget_rule",
            Map.of("phase", "confirm"));
        assertEquals(false, r.get("ok"));
        assertEquals("confirm_requires_plan_and_phrase", r.get("error"));
    }

    @Test
    void confirmWithUnknownPlanRejected() throws Exception {
        ExtraSkillTool t = tools.extraSkillTools().stream()
            .filter(x -> x.definition.name.equals("ads_update_budget_rule")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) t.dispatch.execute("ads_update_budget_rule",
            Map.of("phase", "confirm", "plan_id", "does-not-exist", "confirm_phrase", "CONFIRM-x"));
        assertEquals(false, r.get("ok"));
        assertEquals("plan_not_found_or_consumed", r.get("error"));
    }

    @Test
    void invalidPhaseRejected() throws Exception {
        ExtraSkillTool t = tools.extraSkillTools().get(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) t.dispatch.execute(t.definition.name,
            Map.of("phase", "execute-now"));
        assertEquals(false, r.get("ok"));
        assertEquals("invalid_phase", r.get("error"));
    }

    @Test
    void buildBodyIsDeterministicForAllToolFamilies() throws Exception {
        // 通过反射校验 prepare 冻结的 body 构造逻辑（不连库也能测 buildBody）。
        java.lang.reflect.Method m = StoreWriteTools.class.getDeclaredMethod("buildBody", String.class, Map.class);
        m.setAccessible(true);

        Object campaign = m.invoke(tools, "ads_create_campaign",
            Map.of("changes_json", "{\"campaignArray\":[]}"));
        assertNotNull(campaign);
        assertEquals("{\"campaignArray\":[]}", ((Map<?, ?>) campaign).get("jsonstr"));

        Object del = m.invoke(tools, "ads_delete_campaigns", Map.of("campaign_ids", "11,22, 33"));
        assertNotNull(del);
        assertEquals(List.of("11", "22", "33"), del);

        Object rule = m.invoke(tools, "ads_update_budget_rule",
            Map.of("rule_json", "{\"budget\":100}"));
        assertNotNull(rule);
        assertEquals(100.0, ((Number) ((Map<?, ?>) rule).get("budget")).doubleValue(), 0.0001);

        // 缺业务参数 → null（prepare 会据此拒绝生成 plan）
        assertNull(m.invoke(tools, "ads_create_campaign", Map.of()));
        assertNull(m.invoke(tools, "ads_update_budget_rule", Map.of("rule_json", "not-json")));
    }
}
