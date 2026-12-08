package com.aec.ai.lili;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** StoreRestockTools 确定性逻辑测试：不连库，验证能力边界与参数校验。 */
class StoreRestockToolsTest {

    private final StoreRestockTools tools = new StoreRestockTools(null, "102184196314759643");

    @Test
    void registersAll27RestockTools() {
        List<String> names = new ArrayList<>();
        tools.extraSkillTools().forEach(e -> names.add(e.definition.name));
        assertEquals(27, names.size(), "应注册 27 个 restock 只读工具");
        tools.extraSkillTools().forEach(e -> assertTrue(e.definition.readOnly()));
    }

    @Test
    void thirteenToolsBackedByRealTables() {
        // 这 13 个基于真实表落地（非 unsupported）
        List<String> supported = List.of(
            "restock_get_plan", "restock_query_plan", "restock_get_forecast",
            "restock_get_stockout_alerts", "restock_get_clearance", "restock_get_hygiene",
            "restock_get_reference_summary", "restock_list_inbound_plans", "restock_get_inbound_plan",
            "restock_list_shipment_drafts", "restock_get_shipment_draft",
            "restock_get_shipments", "restock_get_inbound_settings");
        for (String name : supported) {
            var e = tools.extraSkillTools().stream().filter(x -> x.definition.name.equals(name)).findFirst().orElseThrow();
            Object r = invokeSafely(name);
            assertFalse(isUnsupported(r), name + " 应基于真实表落地，而非 unsupported");
        }
    }

    @Test
    void fourteenToolsExplicitlyUnsupported() {
        // AEC 无对应能力（AWD/MCF/实时资格/文档/写闸门）必须明确 unsupported，不造数据
        List<String> unsupportedNames = List.of(
            "restock_get_awd_status", "restock_get_mcf_order", "restock_list_mcf_orders",
            "restock_preview_mcf", "restock_check_inbound_eligibility", "restock_get_delivery_challan",
            "restock_get_item_compliance", "restock_get_item_labels", "restock_get_shipment_labels",
            "restock_get_plan_contents", "restock_prepare_cancel_plan", "restock_prepare_placement",
            "restock_prepare_transportation", "restock_preview_shipment");
        for (String name : unsupportedNames) {
            var e = tools.extraSkillTools().stream().filter(x -> x.definition.name.equals(name)).findFirst().orElseThrow();
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) e.dispatch.execute(name, Map.of());
                assertEquals(Boolean.FALSE, m.get("ok"), name);
                assertEquals("capability_unsupported", m.get("error"), name);
                assertNotNull(m.get("reason"), name + " 必须给中文原因");
            } catch (Exception ex) {
                fail(name + " 不应抛异常", ex);
            }
        }
    }

    @Test
    void requiredParamsValidated() {
        @SuppressWarnings("unchecked")
        Map<String, Object> r1 = (Map<String, Object>) tools.getInboundPlan(Map.of());
        assertEquals("inbound_plan_id_required", r1.get("error"));
        @SuppressWarnings("unchecked")
        Map<String, Object> r2 = (Map<String, Object>) tools.getShipmentDraft(Map.of());
        assertEquals("draft_id_required", r2.get("error"));
    }

    /** 落地工具若 jdbc=null 会抛 NPE（真实调用需 jdbc），此处仅用于区分非 unsupported；不校验结果内容。 */
    private Object invokeSafely(String name) {
        try {
            return switch (name) {
                case "restock_get_plan" -> tools.getPlan(Map.of());
                case "restock_query_plan" -> tools.queryPlan(Map.of());
                case "restock_get_forecast" -> tools.getForecast(Map.of());
                case "restock_get_stockout_alerts" -> tools.getStockoutAlerts(Map.of());
                case "restock_get_clearance" -> tools.getClearance(Map.of());
                case "restock_get_hygiene" -> tools.getHygiene();
                case "restock_get_reference_summary" -> tools.getReferenceSummary();
                case "restock_list_inbound_plans" -> tools.listInboundPlans(Map.of());
                case "restock_get_inbound_plan" -> tools.getInboundPlan(Map.of("inbound_plan_id", "1"));
                case "restock_list_shipment_drafts" -> tools.listShipmentDrafts(Map.of());
                case "restock_get_shipment_draft" -> tools.getShipmentDraft(Map.of("draft_id", "X"));
                case "restock_get_shipments" -> tools.getShipments(Map.of("draft_id", "X"));
                case "restock_get_inbound_settings" -> tools.getInboundSettings();
                default -> throw new IllegalArgumentException(name);
            };
        } catch (RuntimeException e) {
            return "NPE_OR_JDBC_NULL"; // jdbc=null 预期，非 unsupported 即可
        }
    }

    private static boolean isUnsupported(Object r) {
        return r instanceof Map && "capability_unsupported".equals(((Map<?, ?>) r).get("error"));
    }
}
