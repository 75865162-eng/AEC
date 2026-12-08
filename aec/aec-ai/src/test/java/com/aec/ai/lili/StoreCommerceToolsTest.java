package com.aec.ai.lili;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.aec.ai.lili.Ports.McpTransport;

/**
 * StoreCommerceTools 确定性逻辑测试：不连真实服务，用 capture transport 验证
 * 工具注册、参数映射（多宝鱼→AEC 端点）、groupid 注入、口径标注、参数校验。
 */
class StoreCommerceToolsTest {

    /** 记录最近一次 callTool 的端点与参数，返回固定 ok 结果。 */
    static final class Capture implements McpTransport {
        String lastEndpoint;
        Map<String, Object> lastArgs;
        @Override public List<Map<String, Object>> listTools() { return new ArrayList<>(); }
        @Override public Object callTool(String name, Map<String, Object> args, Map<String, Object> schema) {
            lastEndpoint = name;
            lastArgs = new LinkedHashMap<>(args);
            return Ports.jsonObject("ok", true, "data", List.of(Map.of("sku", "X")));
        }
    }

    private final Capture cap = new Capture();
    private final StoreCommerceTools tools = new StoreCommerceTools(cap, "102184196314759643");

    @Test
    void registersFourCommerceTools() {
        List<String> names = new ArrayList<>();
        tools.extraSkillTools().forEach(e -> names.add(e.definition.name));
        assertTrue(names.contains("listing_get_live"));
        assertTrue(names.contains("orders_get_recent"));
        assertTrue(names.contains("finance_get_balances"));
        assertTrue(names.contains("finance_get_fee_estimate"));
        assertEquals(4, names.size());
        tools.extraSkillTools().forEach(e -> assertTrue(e.definition.readOnly()));
    }

    @Test
    void listingGetLiveMapsSkuToSearchAndInjectsGroupId() {
        Object r = tools.listingGetLive(Map.of("sku", "B0ABC", "marketplace_id", "ATVPDKIKX0DER"));
        assertEquals("product_list", cap.lastEndpoint);
        assertEquals("102184196314759643", cap.lastArgs.get("groupid"));
        assertEquals("B0ABC", cap.lastArgs.get("search"));
        assertEquals("ATVPDKIKX0DER", cap.lastArgs.get("marketplaceid"));
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) r;
        assertEquals("aec-synced-snapshot", m.get("source"));
        assertNotNull(m.get("semantics_note"));
    }

    @Test
    void listingGetLiveRequiresSku() {
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) tools.listingGetLive(Map.of());
        assertEquals(Boolean.FALSE, m.get("ok"));
        assertEquals("sku_required", m.get("error"));
    }

    @Test
    void ordersGetRecentConvertsHoursToDateRange() {
        Object r = tools.ordersGetRecent(Map.of("hours", "48"));
        assertEquals("sales_summary", cap.lastEndpoint);
        assertEquals("day", cap.lastArgs.get("summaryType"));
        assertNotNull(cap.lastArgs.get("fromdatestr"));
        assertNotNull(cap.lastArgs.get("enddatestr"));
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) r;
        String note = String.valueOf(m.get("semantics_note"));
        assertTrue(note.contains("48") && note.contains("2 天"), note);
    }

    @Test
    void financeGetBalancesUsesAsOfDate() {
        Object r = tools.financeGetBalances(Map.of("as_of_date", "2026-12-01"));
        assertEquals("settlement_profit", cap.lastEndpoint);
        assertEquals("2026-12-01", cap.lastArgs.get("endDate"));
        assertNotNull(cap.lastArgs.get("fromDate"));
    }

    @Test
    void financeGetBalancesRejectsBadDate() {
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) tools.financeGetBalances(Map.of("as_of_date", "not-a-date"));
        assertEquals(Boolean.FALSE, m.get("ok"));
        assertEquals("invalid_date", m.get("error"));
    }

    @Test
    void feeEstimateMapsToFeeSummaryWithNote() {
        Object r = tools.financeGetFeeEstimate(Map.of("asin", "B0XYZ", "price", "99.9"));
        assertEquals("fee_summary_by_type", cap.lastEndpoint);
        assertEquals("102184196314759643", cap.lastArgs.get("groupid"));
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) r;
        String note = String.valueOf(m.get("semantics_note"));
        assertTrue(note.contains("非 Product Fees 事前试算"), note);
    }
}
