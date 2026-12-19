package com.aec.ai.lili;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** ERP 只读 transport 的确定性测试：工具注册的只读契约，不触发真实网络。 */
class ErpReadOnlyTransportTest {

    @Test
    void allToolsAreDeclaredReadOnlyWithTypedSchemas() {
        ErpReadOnlyTransport t = new ErpReadOnlyTransport("http://127.0.0.1:8080", "1", "1");
        List<Map<String, Object>> tools = t.listTools();
        assertFalse(tools.isEmpty());
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Map<String, Object> tool : tools) {
            String name = (String) tool.get("name");
            assertNotNull(name);
            assertTrue(names.add(name), "工具名唯一: " + name);
            Map<String, Object> ann = JsonSupport.obj(tool.get("annotations"));
            assertEquals(Boolean.TRUE, ann.get("readOnlyHint"), name + " 必须只读");
            assertEquals(Boolean.FALSE, ann.get("destructiveHint"), name + " 不得破坏性");
            Map<String, Object> schema = JsonSupport.obj(tool.get("inputSchema"));
            assertEquals("object", schema.get("type"));
        }
        assertTrue(names.contains("ads_campaign_summary"));
        assertTrue(names.contains("ads_campaign_list"));
        assertTrue(names.contains("product_list"));
        assertTrue(names.contains("product_pageviews"));
        assertTrue(names.contains("product_inventory"));
        assertTrue(names.contains("product_price_history"));
        // 本地产品主档只读工具（淡旺季生成的数据源）
        assertTrue(names.contains("product_local_list"));
        assertTrue(names.contains("product_local_detail"));
        assertTrue(names.contains("inventory_warehouse"));
        assertTrue(names.contains("sales_summary"));
        assertTrue(names.contains("settlement_profit"));
        // P1 经营标签/淡旺季只读工具
        assertTrue(names.contains("strategy_tags"));
        assertTrue(names.contains("strategy_weights"));
        assertTrue(names.contains("strategy_weight"));
        assertTrue(names.contains("strategy_forecasts"));
        assertTrue(names.contains("strategy_health"));
        assertTrue(names.contains("profit_fact_list"));
    }

    @Test
    void adsQueryUsesErpPaginationFieldNames() {
        ErpReadOnlyTransport t = new ErpReadOnlyTransport("http://127.0.0.1:8080", "1", "1");
        Map<String, Object> args = new java.util.LinkedHashMap<>();
        args.put("groupid", "102184196314759643");
        args.put("profileid", "3185923362548154");
        args.put("fromDate", "2026-11-19");
        args.put("endDate", "2026-12-18");
        args.put("campaignType", "sp");
        args.put("current", "2");
        args.put("size", "500");
        com.fasterxml.jackson.databind.node.ObjectNode body = t.adsQuery(args);
        // ERP BasePageQuery 只认 currentpage/pagesize；size 上限 200
        assertEquals(2, body.path("currentpage").asInt());
        assertEquals(200, body.path("pagesize").asInt());
        assertFalse(body.has("current"));
        assertFalse(body.has("size"));
        assertEquals("SP", body.path("campaignType").asText());
    }

    @Test
    void campaignTypeNormalizationMatchesErpCaseConvention() {
        // ERP: SP/SD/SB 大写有数据、小写返回空；all 小写有数据、大写返回空
        assertEquals("SP", ErpReadOnlyTransport.normalizeCampaignType("sp"));
        assertEquals("SP", ErpReadOnlyTransport.normalizeCampaignType("SP"));
        assertEquals("SD", ErpReadOnlyTransport.normalizeCampaignType("sd"));
        assertEquals("SB", ErpReadOnlyTransport.normalizeCampaignType("sb"));
        assertEquals("all", ErpReadOnlyTransport.normalizeCampaignType("ALL"));
        assertEquals("all", ErpReadOnlyTransport.normalizeCampaignType("all"));
        assertEquals("SP", ErpReadOnlyTransport.normalizeCampaignType(null));
    }

    @Test
    void runtimeToolsDiscoverExposesErpToolsAsAvailableReadOnly() {
        ErpReadOnlyTransport t = new ErpReadOnlyTransport("http://127.0.0.1:8080", "1", "1");
        RuntimeTools.RuntimeProvider erp = new RuntimeTools.RuntimeProvider(
            RuntimeTools.ProviderId.ERP, t, null,
            tool -> Boolean.TRUE.equals(JsonSupport.obj(tool.get("annotations")).get("readOnlyHint")));
        RuntimeTools tools = RuntimeTools.createRuntimeTools(java.util.List.of(erp));
        RuntimeTools.DiscoveryResult result = tools.discover("erp");
        assertFalse(result.tools.isEmpty());
        int erpCount = 0;
        for (RuntimeTools.RuntimeTool rt : result.tools) {
            if (!rt.name.startsWith("erp__")) continue; // skills 工具始终在列，不受 selected 过滤
            erpCount++;
            assertEquals(RuntimeTools.Permission.READ, rt.permission);
            assertEquals(RuntimeTools.Availability.AVAILABLE, rt.availability);
        }
        assertTrue(erpCount >= 5, "应至少发现 5 个 ERP 只读工具，实际=" + erpCount);
    }
}
