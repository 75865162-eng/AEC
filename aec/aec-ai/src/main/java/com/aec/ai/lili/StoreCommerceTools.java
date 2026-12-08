package com.aec.ai.lili;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.aec.ai.lili.Ports.McpTransport;
import com.aec.ai.lili.RuntimeTools.ExtraSkillTool;

/**
 * P2 商品/订单/财务只读工具：把多宝鱼 commerce_* 语义映射到 AEC【真实转发端点】。
 *
 * <p>连接层复用 {@link ErpReadOnlyTransport}（调度账号登录 + 服务端注入 groupid），
 * 调用 AEC 现成的已落库查询端点（product_list / sales_summary / settlement_profit /
 * fee_summary_by_type），不造数据、不猜字段。</p>
 *
 * <p><b>口径标注（重要）</b>：多宝鱼这 4 个工具的原生语义是「实时 SP-API 直通」，
 * 而 AEC 对应端点是「已落库快照」。本适配器在每个工具的 description 与返回数据中明确标注
 * source=aec-synced-snapshot、非实时直通，遵循用户「别名映射 + 标注口径」的拍板，
 * 避免把快照冒充实时造成语义造假。参数按 AEC 口径适配（不传 groupid，由服务端注入）。</p>
 *
 * <p>以 ExtraSkillTool 注入现有 lili MCP，工具名保持多宝鱼标准名，不改静态 ToolExecution。</p>
 */
public final class StoreCommerceTools {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final int MAX_ROWS = 200;

    private final McpTransport transport;
    private final String groupId;

    public StoreCommerceTools(McpTransport transport, String groupId) {
        this.transport = transport;
        this.groupId = groupId;
    }

    /** 供 LiliMcpController 注入 RuntimeTools.Options.extraSkillTools。 */
    public List<ExtraSkillTool> extraSkillTools() {
        List<ExtraSkillTool> out = new ArrayList<>();

        out.add(tool("listing_get_live",
            "【AEC 已落库商品快照，非 Amazon 实时 Listing】按 sku 在 AEC 商品资料表中检索在售 listing（SKU/ASIN/标题/站点）。数据来自每日同步的 ProductRecord，非实时 SP-API ListingsItems 直通；included_data 参数不支持（快照无 issues/offers 实时字段）。只读。",
            schema(new String[]{"sku"}, new String[]{"marketplace_id"}),
            (n, a) -> listingGetLive(a)));
        out.add(tool("orders_get_recent",
            "【AEC 已落库销售报表，非 Orders API 实时订单】按最近 N 天（hours 换算为天数，1-3）读取 AEC 销售汇总（按日）。数据滞后数小时，且看不到未结算的 Pending 单——与多宝鱼实时 orders_get_recent 语义不同。更久历史或明细请用 data_query。只读。",
            schema(new String[]{}, new String[]{"hours"}),
            (n, a) -> ordersGetRecent(a)));
        out.add(tool("finance_get_balances",
            "【AEC 已落库结算利润，非 Finances API 实时余额】按日期区间读取 AEC 商品利润总览（销售额/退款/FBA费/佣金/广告费/利润）。as_of_date 作为区间截止日；无 AVAILABLE/RESERVED 实时余额字段——与多宝鱼实时 finance_get_balances 语义不同。只读。",
            schema(new String[]{}, new String[]{"as_of_date"}),
            (n, a) -> financeGetBalances(a)));
        out.add(tool("finance_get_fee_estimate",
            "【AEC 已落库费用汇总，非 Product Fees 事前试算】按日期区间读取 AEC 交易费用按类型汇总。asin/sku/price/fulfillment 参数不支持（无实时试算能力）——这是事后实收汇总，非定价前费用估算。只读。",
            schema(new String[]{}, new String[]{"asin", "sku", "price", "fulfillment", "currency", "startDate", "endDate"}),
            (n, a) -> financeGetFeeEstimate(a)));
        return out;
    }

    // ---------------- 工具定义 ----------------

    /** 构造 object schema：required + optional 均为 string。 */
    private static Map<String, Object> schema(String[] required, String[] optional) {
        Map<String, Object> props = new LinkedHashMap<>();
        for (String r : required) props.put(r, Ports.jsonObject("type", "string"));
        for (String o : optional) props.put(o, Ports.jsonObject("type", "string"));
        Map<String, Object> s = Ports.jsonObject("type", "object", "properties", props);
        if (required.length > 0) s.put("required", Arrays.asList(required));
        return s;
    }

    private static ExtraSkillTool tool(String name, String desc, Map<String, Object> schema,
                                       com.aec.ai.lili.Ports.ToolExecutor dispatch) {
        return new ExtraSkillTool(
            new Ports.ToolDefinition(name, desc, schema, Ports.annotations(true)), dispatch);
    }

    // ---------------- 实现（全部转调 AEC 真实端点 + 口径标注）----------------

    /** listing_get_live → product_list（groupid + search=sku）。 */
    public Object listingGetLive(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : new LinkedHashMap<>(args);
        String sku = str(a.get("sku"));
        if (sku == null || sku.isEmpty()) return Ports.jsonObject("ok", false, "error", "sku_required");
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("groupid", groupId);
        req.put("search", sku);
        String marketplace = str(a.get("marketplace_id"));
        if (marketplace != null && !marketplace.isEmpty()) req.put("marketplaceid", marketplace);
        req.put("size", MAX_ROWS);
        return withSnapshotNote(call("product_list", req), "product_list",
            "AEC 已落库商品快照（ProductRecord），非实时 ListingsItems 直通；无 issues/offers 实时字段。");
    }

    /** orders_get_recent → sales_summary（groupid + 最近日期区间，按日）。 */
    public Object ordersGetRecent(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : new LinkedHashMap<>(args);
        int hours = intVal(a.get("hours"), 24);
        int days = Math.max(1, Math.min(3, (hours + 23) / 24)); // hours→天，上限 3 天
        LocalDate end = LocalDate.now();
        LocalDate start = end.minusDays(days - 1L);
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("groupid", groupId);
        req.put("fromdatestr", start.format(DATE));
        req.put("enddatestr", end.format(DATE));
        req.put("summaryType", "day");
        req.put("size", MAX_ROWS);
        return withSnapshotNote(call("sales_summary", req), "sales_summary",
            "AEC 已落库销售报表（滞后数小时，无 Pending 未结算单），非实时 Orders API；hours=" + hours + " 换算为最近 " + days + " 天。");
    }

    /** finance_get_balances → settlement_profit（as_of_date 作为区间截止日）。 */
    public Object financeGetBalances(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : new LinkedHashMap<>(args);
        String asOf = str(a.get("as_of_date"));
        LocalDate end;
        try {
            end = asOf == null ? LocalDate.now() : LocalDate.parse(asOf);
        } catch (DateTimeParseException e) {
            return Ports.jsonObject("ok", false, "error", "invalid_date",
                "message", "as_of_date 须为 yyyy-MM-dd");
        }
        LocalDate start = end.minusDays(29L); // 近 30 天利润区间
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("groupid", groupId);
        req.put("fromDate", start.format(DATE));
        req.put("endDate", end.format(DATE));
        return withSnapshotNote(call("settlement_profit", req), "settlement_profit",
            "AEC 已落库结算利润总览，非实时 Finances 余额；无 AVAILABLE/RESERVED 字段。区间=" + start + "~" + end + "。");
    }

    /** finance_get_fee_estimate → fee_summary_by_type（已落库费用汇总）。 */
    public Object financeGetFeeEstimate(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : new LinkedHashMap<>(args);
        String startRaw = str(a.get("startDate"));
        String endRaw = str(a.get("endDate"));
        LocalDate end;
        LocalDate start;
        try {
            end = endRaw == null ? LocalDate.now() : LocalDate.parse(endRaw);
            start = startRaw == null ? end.minusDays(29L) : LocalDate.parse(startRaw);
        } catch (DateTimeParseException e) {
            return Ports.jsonObject("ok", false, "error", "invalid_date",
                "message", "startDate/endDate 须为 yyyy-MM-dd");
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("groupid", groupId);
        req.put("startDate", start.format(DATE));
        req.put("endDate", end.format(DATE));
        String marketplace = str(a.get("marketplace_id"));
        if (marketplace != null) req.put("marketplaceid", marketplace);
        return withSnapshotNote(call("fee_summary_by_type", req), "fee_summary_by_type",
            "AEC 已落库交易费用按类型汇总（事后实收），非 Product Fees 事前试算；asin/sku/price/fulfillment 不支持。");
    }

    // ---------------- 通用辅助 ----------------

    /** 转调真实端点，并把结果包装成带口径标注的结构。 */
    private Object call(String endpoint, Map<String, Object> req) {
        try {
            return transport.callTool(endpoint, req, null);
        } catch (Exception e) {
            return Ports.jsonObject("ok", false, "error", "TRANSPORT_FAILED",
                "endpoint", endpoint, "message", String.valueOf(e.getMessage()));
        }
    }

    /** 在 transport 结果上附加 source 口径标注（不改原始 data）。 */
    @SuppressWarnings("unchecked")
    private Object withSnapshotNote(Object raw, String endpoint, String note) {
        Map<String, Object> out = raw instanceof Map ? new LinkedHashMap<>((Map<String, Object>) raw)
                                                    : new LinkedHashMap<>();
        out.put("source", "aec-synced-snapshot");
        out.put("endpoint", endpoint);
        out.put("semantics_note", note);
        out.put("groupid", groupId);
        return out;
    }

    private static String str(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }

    private static int intVal(Object v, int def) {
        if (v == null) return def;
        try { return Integer.parseInt(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { return def; }
    }
}
