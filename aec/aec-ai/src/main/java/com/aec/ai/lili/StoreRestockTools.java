package com.aec.ai.lili;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

import com.aec.ai.lili.RuntimeTools.ExtraSkillTool;

/**
 * P3 补货只读工具：把多宝鱼 restock_* 语义映射到 AEC【真实落库的补货/货件表】。
 *
 * <p>连接层复用 P0 的独立业务库只读连接（bizJdbcTemplate，指向 db_amazon，补货表均在此库），
 * 全程只读、参数化查询、500 行上限（覆盖单站点全量 SKU，t_replenish_result 为 4 站点×360=1440 行），
 * 支持 pool 按站点过滤（国家码如 US/CA/MX/BR/UK/DE/EU 或直接 marketplaceid），不造数据、不猜字段。
 * 表结构来自生产库真实审计。</p>
 *
 * <p><b>口径标注</b>：多宝鱼 restock 工具原生语义是 turbot 补货引擎 + Amazon SP-API Inbound/MCF/AWD
 * 实时直通；AEC 是自有补货引擎（t_replenish_result）+ ShipInbound 落库表，算法与字段口径不同。
 * 本适配器对每个落地的工具标注 source=aec-replenish-snapshot 与具体口径差异，遵循用户
 * 「逐条映射 + 标注口径」拍板，绝不把 AEC 口径冒充多宝鱼口径。</p>
 *
 * <p>能力边界：
 * <ul>
 *   <li>基于 t_replenish_result（真实 1436 行）落地：get_plan / query_plan / get_forecast /
 *       get_stockout_alerts / get_clearance / get_hygiene / get_reference_summary；</li>
 *   <li>基于 ShipInbound/地址落库表落地（当前为空表，返回空数组=真实）：get_shipments /
 *       list_inbound_plans / get_inbound_plan / list_shipment_drafts / get_shipment_draft /
 *       get_inbound_settings；</li>
 *   <li>14 个 AEC 无对应能力（AWD/MCF/实时资格/实时文档/写闸门）明确返回 capability_unsupported。</li>
 * </ul>
 */
public final class StoreRestockTools {

    private static final int MAX_ROWS = 500;
    private static final String REPLENISH_TABLE = "db_amazon.t_replenish_result";

    /** pool（国家码/站点组）→ marketplaceid 白名单；直接传 marketplaceid 时按原值过滤。 */
    private static final Map<String, List<String>> POOL_MARKETPLACE_IDS = new LinkedHashMap<>();
    static {
        POOL_MARKETPLACE_IDS.put("US", List.of("ATVPDKIKX0DER"));
        POOL_MARKETPLACE_IDS.put("CA", List.of("A2EUQ1WTGCTBG2"));
        POOL_MARKETPLACE_IDS.put("MX", List.of("A1AM78C64UM0Y8"));
        POOL_MARKETPLACE_IDS.put("BR", List.of("A2Q3Y263D00KWC"));
        POOL_MARKETPLACE_IDS.put("UK", List.of("A1F83G8C2ARO7P"));
        POOL_MARKETPLACE_IDS.put("GB", List.of("A1F83G8C2ARO7P"));
        POOL_MARKETPLACE_IDS.put("DE", List.of("A1PA6795UKMFR9"));
        POOL_MARKETPLACE_IDS.put("FR", List.of("A13V1IB3VIYZZH"));
        POOL_MARKETPLACE_IDS.put("ES", List.of("A1RKKUPIHCS9HS"));
        POOL_MARKETPLACE_IDS.put("IT", List.of("APJ6JRA9NG5V4"));
        POOL_MARKETPLACE_IDS.put("JP", List.of("A1VC38T7YXB528"));
        POOL_MARKETPLACE_IDS.put("AU", List.of("A39IBJ37TRP1C6"));
        POOL_MARKETPLACE_IDS.put("NL", List.of("A1805IZSGTT6HS"));
        POOL_MARKETPLACE_IDS.put("IN", List.of("A21TJRUUN4KGV"));
        POOL_MARKETPLACE_IDS.put("SE", List.of("A2NODRKZP88ZB9"));
        POOL_MARKETPLACE_IDS.put("PL", List.of("A1C3SOZRARQ6R3"));
        POOL_MARKETPLACE_IDS.put("AE", List.of("A2VIGQ35RCS4UG"));
        POOL_MARKETPLACE_IDS.put("SA", List.of("A17E79C6D8DWNP"));
        POOL_MARKETPLACE_IDS.put("TR", List.of("A33AVAJ2PDY3EV"));
        POOL_MARKETPLACE_IDS.put("EG", List.of("ARBP9OOSHTCHU"));
        POOL_MARKETPLACE_IDS.put("EU", List.of("A1F83G8C2ARO7P", "A1PA6795UKMFR9", "A13V1IB3VIYZZH",
            "A1RKKUPIHCS9HS", "APJ6JRA9NG5V4", "A1805IZSGTT6HS", "A2NODRKZP88ZB9", "A1C3SOZRARQ6R3"));
    }

    private final JdbcTemplate jdbc;
    private final String groupId;

    public StoreRestockTools(JdbcTemplate jdbc, String groupId) {
        this.jdbc = jdbc;
        this.groupId = groupId;
    }

    /** 供 LiliMcpController 注入 RuntimeTools.Options.extraSkillTools。 */
    public List<ExtraSkillTool> extraSkillTools() {
        List<ExtraSkillTool> out = new ArrayList<>();

        // ---- 基于 t_replenish_result 真实表落地 ----
        out.add(tool("restock_get_plan",
            "【AEC 补货引擎输出，非多宝鱼 turbot 口径】每 SKU 的建议补货量与 KPI（velocity/cover_days/lead_days/suggest_qty/priority/reason），来自 t_replenish_result。字段口径为 AEC 自有引擎；pool 可选(US/CA/MX/BR/UK/DE/EU 或 marketplaceid，不传则跨全部站点)，top 可选(默认500，上限500)。有建议量的行优先。只读。",
            schema(new String[]{}, new String[]{"pool", "top"}), (n, a) -> getPlan(a)));
        out.add(tool("restock_query_plan",
            "【AEC 补货引擎明细，非多宝鱼口径】按文本过滤 + 分页查询补货计划明细行（msku/sku/asin/销量窗口/在途/建议量/原因）。query=文本过滤，only_restock=true 仅返回 suggest_qty>0 的行，pool 可选(US/CA/MX/BR/UK/DE/EU 或 marketplaceid)，page_size 上限 500。只读。",
            schema(new String[]{}, new String[]{"query", "page_size", "only_restock", "pool", "cursor", "include_explain"}), (n, a) -> queryPlan(a)));
        out.add(tool("restock_get_forecast",
            "【AEC 补货引擎，非 12 个月季节化预测】给出各 SKU 的销量窗口（sales_today/seven/fifteen/month）与 cover_days 作为需求信号；AEC 无独立 12 月季节化预测表。pool 可选(US/CA/MX/BR/UK/DE/EU 或 marketplaceid)。只读。",
            schema(new String[]{}, new String[]{"pool"}), (n, a) -> getForecast(a)));
        out.add(tool("restock_get_stockout_alerts",
            "【AEC 补货引擎缺货预警，非多宝鱼口径】按 stockout_status / cover_days 筛出有缺货风险的 SKU（真实字段：stockout_date/cover_days/stockout_status）。pool 可选(US/CA/MX/BR/UK/DE/EU 或 marketplaceid)，top 可选。只读。",
            schema(new String[]{}, new String[]{"pool", "top"}), (n, a) -> getStockoutAlerts(a)));
        out.add(tool("restock_get_clearance",
            "【AEC 库存健康衍生，非多宝鱼清仓引擎】按库存年龄（inv_age_*/weeks_of_cover）筛出滞销/过剩候选。AEC 无独立清仓建议表，基于库存数据派生。pool 可选(US/CA/MX/BR/UK/DE/EU 或 marketplaceid)，top 可选。只读。",
            schema(new String[]{}, new String[]{"pool", "top"}), (n, a) -> getClearance(a)));
        out.add(tool("restock_get_hygiene",
            "【AEC 补货数据健康】从 t_replenish_result 派生：data_enough=false 的 SKU（数据不足）与关键字段缺失（cover_days/suggest_qty 为空）计数。pool 可选(US/CA/MX/BR/UK/DE/EU 或 marketplaceid)。只读。",
            schema(new String[]{}, new String[]{"pool"}), (n, a) -> getHygiene(a)));
        out.add(tool("restock_get_reference_summary",
            "【AEC 真实表行数概览】补货相关落库表的行数（t_replenish_result / t_replenish_plan / t_replenish_rule）。非多宝鱼 SKU 映射/季节指数参考表。只读。",
            schema(new String[]{}, new String[]{}), (n, a) -> getReferenceSummary()));

        // ---- 基于 ShipInbound / 地址落库表落地（当前为空表，返回空=真实）----
        out.add(tool("restock_list_inbound_plans",
            "【AEC 已落库 FBA 入库计划，非 Amazon Inbound Plans 实时】列出 t_erp_ship_inboundplan 的计划（name/number/auditstatus）。当前该表为空则返回空数组（真实）。limit 有效；status 过滤不支持（AEC auditstatus 为数字码，与多宝鱼 ACTIVE/VOIDED 不同），请在结果中自筛。只读。",
            schema(new String[]{}, new String[]{"status", "limit"}), (n, a) -> listInboundPlans(a)));
        out.add(tool("restock_get_inbound_plan",
            "【AEC 已落库 FBA 入库计划详情，非实时】按 inbound_plan_id 查 t_erp_ship_inboundplan 单条。只读。",
            schema(new String[]{"inbound_plan_id"}, new String[]{}), (n, a) -> getInboundPlan(a)));
        out.add(tool("restock_list_shipment_drafts",
            "【AEC 已落库入库货件，非 Amazon draft 实时】列出 t_erp_ship_inboundshipment 的货件（ShipmentId/status/目的地）。当前为空表返回空数组（真实）。只读。",
            schema(new String[]{}, new String[]{"limit"}), (n, a) -> listShipmentDrafts(a)));
        out.add(tool("restock_get_shipment_draft",
            "【AEC 已落库入库货件详情，非实时】按 draft_id 查 t_erp_ship_inboundshipment 单条。只读。",
            schema(new String[]{"draft_id"}, new String[]{}), (n, a) -> getShipmentDraft(a)));
        out.add(tool("restock_get_shipments",
            "【AEC 已落库入库货件，非 Amazon getShipment 实时】按 draft_id 查货件的目的地/FNSKU 状态等（真实字段）。只读。",
            schema(new String[]{"draft_id"}, new String[]{"shipment_id"}), (n, a) -> getShipments(a)));
        out.add(tool("restock_get_inbound_settings",
            "【AEC 已落库发货地址/联系人】读取 t_erp_ship_address 的发货地址与联系人（入库前置条件之一）。当前为空表返回空数组（真实）。无 packing 规格/SKU 映射字段。只读。",
            schema(new String[]{}, new String[]{}), (n, a) -> getInboundSettings()));

        // ---- 14 个 AEC 无对应能力，明确 unsupported，不造数据 ----
        String awdReason = "AEC 未接入 Amazon AWD（低成本大宗仓）系列接口，无真实数据源，拒绝返回猜测值。";
        out.add(unsupported("restock_get_awd_status", awdReason));
        String mcfReason = "AEC 未接入 Amazon MCF（多渠道履约）接口，无真实数据源，拒绝返回猜测值。";
        out.add(unsupported("restock_get_mcf_order", mcfReason));
        out.add(unsupported("restock_list_mcf_orders", mcfReason));
        out.add(unsupported("restock_preview_mcf", mcfReason));
        out.add(unsupported("restock_check_inbound_eligibility",
            "AEC 未接入 Amazon Inbound Eligibility 实时资格接口，无真实数据源，拒绝返回猜测值。"));
        out.add(unsupported("restock_get_delivery_challan",
            "AEC 无 India Delivery Challan 文档生成/下载能力，拒绝返回猜测值。"));
        out.add(unsupported("restock_get_item_compliance",
            "AEC 未接入 Amazon listItemComplianceDetails 实时合规接口，无真实数据源，拒绝返回猜测值。"));
        out.add(unsupported("restock_get_item_labels",
            "AEC 未接入 Amazon createMarketplaceItemLabels 实时标签接口，拒绝返回猜测值。"));
        out.add(unsupported("restock_get_shipment_labels",
            "AEC 无 Amazon 箱唛标签下载链路，拒绝返回猜测值。"));
        out.add(unsupported("restock_get_plan_contents",
            "AEC 无 Amazon listInboundPlanBoxes/listShipmentBoxes 等箱单实时接口，拒绝返回猜测值。"));
        String gateReason = "写操作 prepare 阶段，AEC 无 prepare→confirm 写闸门协议，且本执行器只读，拒绝生成写计划。";
        out.add(unsupported("restock_prepare_cancel_plan", gateReason));
        out.add(unsupported("restock_prepare_placement", gateReason));
        out.add(unsupported("restock_prepare_transportation", gateReason));
        out.add(unsupported("restock_preview_shipment",
            "AEC 无 Amazon 建货件 dry-run 校验接口（MSKU/箱规实时校验），拒绝返回猜测值。"));

        return out;
    }

    // ---------------- 工具定义 ----------------

    private static Map<String, Object> schema(String[] required, String[] optional) {
        Map<String, Object> props = new LinkedHashMap<>();
        for (String r : required) props.put(r, Ports.jsonObject("type", "string"));
        for (String o : optional) props.put(o, Ports.jsonObject("type", "string"));
        Map<String, Object> s = Ports.jsonObject("type", "object", "properties", props);
        if (required.length > 0) s.put("required", java.util.Arrays.asList(required));
        return s;
    }

    private static ExtraSkillTool tool(String name, String desc, Map<String, Object> schema,
                                       com.aec.ai.lili.Ports.ToolExecutor dispatch) {
        return new ExtraSkillTool(
            new Ports.ToolDefinition(name, desc, schema, Ports.annotations(true)), dispatch);
    }

    private static ExtraSkillTool unsupported(String name, String reason) {
        return tool(name,
            "NOT available in AEC (no real data source / no prepare→confirm write gate). Returns capability_unsupported. " + reason,
            schema(new String[]{}, new String[]{}),
            (n, a) -> Ports.jsonObject("ok", false, "error", "capability_unsupported",
                "tool", name, "reason", reason));
    }

    // ---------------- 实现（全部基于真实表、参数化、只读）----------------

    /** 补货计划主输出：cover/suggest/priority 等 KPI。 */
    public Object getPlan(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        int limit = clamp(a.get("top"));
        List<String> markets = poolMarketIds(a.get("pool"));
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT msku, sku, asin, marketplaceid, pname, sales_today, "
            + "sales_seven, sales_fifteen, sales_month, avg_sales, cover_days, lead_days, suggest_qty, final_qty, "
            + "stockout_status, priority, reason, calc_time FROM " + REPLENISH_TABLE + " WHERE groupid = ?");
        params.add(groupId);
        appendPool(sql, params, markets);
        // 有建议量的行优先，其余按 msku 稳定排序（避免 LIMIT 截断掉可执行建议）
        sql.append(" ORDER BY (suggest_qty IS NULL OR suggest_qty <= 0), suggest_qty DESC, msku ASC LIMIT ").append(limit);
        return snapshot("restock_get_plan", "AEC 补货引擎(t_replenish_result)输出，非多宝鱼 turbot 口径",
            jdbc.queryForList(sql.toString(), params.toArray()), markets);
    }

    /** 明细查询：文本过滤 + 分页。 */
    public Object queryPlan(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        String q = str(a.get("query"));
        int limit = clamp(a.get("page_size"));
        List<String> markets = poolMarketIds(a.get("pool"));
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT msku, sku, asin, pname, sales_today, sales_seven, "
            + "sales_fifteen, sales_month, fba_available, fba_inbound_working, cover_days, suggest_qty, "
            + "stockout_status, priority, reason FROM " + REPLENISH_TABLE + " WHERE groupid = ?");
        params.add(groupId);
        appendPool(sql, params, markets);
        if (q != null && !q.isEmpty()) {
            sql.append(" AND (msku LIKE ? OR sku LIKE ? OR asin LIKE ? OR pname LIKE ?)");
            String like = "%" + q + "%";
            params.add(like); params.add(like); params.add(like); params.add(like);
        }
        if (truthy(a.get("only_restock"))) sql.append(" AND suggest_qty > 0");
        sql.append(" ORDER BY msku ASC LIMIT ").append(limit);
        return snapshot("restock_query_plan", "AEC 补货引擎明细，非多宝鱼口径",
            jdbc.queryForList(sql.toString(), params.toArray()), markets);
    }

    /** 需求信号：销量窗口 + cover_days（AEC 无独立 12 月季节化预测）。 */
    public Object getForecast(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        int limit = clamp(a.get("top"));
        List<String> markets = poolMarketIds(a.get("pool"));
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT msku, sku, asin, marketplaceid, sales_today, sales_seven, "
            + "sales_fifteen, sales_month, shipped_t7, shipped_t30, cover_days, data_cutoff FROM "
            + REPLENISH_TABLE + " WHERE groupid = ?");
        params.add(groupId);
        appendPool(sql, params, markets);
        sql.append(" ORDER BY sales_month DESC LIMIT ").append(limit);
        return snapshot("restock_get_forecast", "AEC 销量窗口+cover_days，非 12 月季节化预测",
            jdbc.queryForList(sql.toString(), params.toArray()), markets);
    }

    /** 缺货预警：按 stockout_status / cover_days。 */
    public Object getStockoutAlerts(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        int limit = clamp(a.get("top"));
        List<String> markets = poolMarketIds(a.get("pool"));
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT msku, sku, asin, marketplaceid, cover_days, stockout_date, "
            + "arrive_date, stockout_status, suggest_qty, priority, reason FROM " + REPLENISH_TABLE
            + " WHERE groupid = ?");
        params.add(groupId);
        appendPool(sql, params, markets);
        sql.append(" AND (stockout_status IS NOT NULL AND stockout_status <> '' OR cover_days IS NOT NULL)")
            .append(" ORDER BY cover_days ASC LIMIT ").append(limit);
        return snapshot("restock_get_stockout_alerts", "AEC 补货引擎缺货预警，非多宝鱼口径",
            jdbc.queryForList(sql.toString(), params.toArray()), markets);
    }

    /** 滞销/过剩候选：基于库存年龄字段派生。 */
    public Object getClearance(Map<String, Object> args) {
        // t_replenish_result 无库存年龄字段，库存年龄在 t_amz_inventory_health（当前空表）。
        // 用 cover_days 高 + sales 低作为过剩代理信号，明确标注口径。
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        int limit = clamp(a.get("top"));
        List<String> markets = poolMarketIds(a.get("pool"));
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT msku, sku, asin, marketplaceid, cover_days, sales_month, "
            + "shipped_t30, fba_available, inventory_position, reason FROM " + REPLENISH_TABLE
            + " WHERE groupid = ?");
        params.add(groupId);
        appendPool(sql, params, markets);
        sql.append(" AND (cover_days IS NOT NULL OR sales_month = 0) ORDER BY cover_days DESC LIMIT ").append(limit);
        return snapshot("restock_get_clearance", "AEC 以 cover_days/销量派生滞销候选，非多宝鱼清仓引擎，且 t_amz_inventory_health 当前为空表",
            jdbc.queryForList(sql.toString(), params.toArray()), markets);
    }

    /** 数据健康：data_enough=false 与关键字段缺失计数（全站点口径，兼容旧调用）。 */
    public Object getHygiene() {
        return getHygiene(new LinkedHashMap<>());
    }

    /** 数据健康：data_enough=false 与关键字段缺失计数（可按 pool 站点过滤）。 */
    public Object getHygiene(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        List<String> markets = poolMarketIds(a.get("pool"));
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) AS total, "
            + "SUM(CASE WHEN data_enough = 0 THEN 1 ELSE 0 END) AS insufficient_data, "
            + "SUM(CASE WHEN cover_days IS NULL THEN 1 ELSE 0 END) AS missing_cover, "
            + "SUM(CASE WHEN suggest_qty IS NULL THEN 1 ELSE 0 END) AS missing_suggest "
            + "FROM " + REPLENISH_TABLE + " WHERE groupid = ?");
        params.add(groupId);
        appendPool(sql, params, markets);
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), params.toArray());
        return snapshot("restock_get_hygiene", "AEC 补货数据健康派生（data_enough/字段缺失）", rows, markets);
    }

    /** 表行数概览。 */
    public Object getReferenceSummary() {
        String sql = "SELECT (SELECT COUNT(*) FROM db_amazon.t_replenish_result) AS replenish_result_rows, "
            + "(SELECT COUNT(*) FROM db_amazon.t_replenish_plan) AS replenish_plan_rows, "
            + "(SELECT COUNT(*) FROM db_amazon.t_replenish_rule) AS replenish_rule_rows, "
            + "(SELECT COUNT(*) FROM db_amazon.t_erp_ship_inboundplan) AS inbound_plan_rows";
        return snapshot("restock_get_reference_summary", "AEC 补货落库表行数，非多宝鱼参考表", jdbc.queryForList(sql));
    }

    // ---- ShipInbound / 地址表（当前为空表，返回空=真实）----

    public Object listInboundPlans(Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        int limit = clamp(a.get("limit"));
        // 注意：不按 status 过滤。AEC auditstatus 是 tinyint 数字码，多宝鱼 status 是 ACTIVE/VOIDED
        // 字符串，强套会触发 MySQL 类型转换错误。返回全部（含 auditstatus 原值）由调用方自筛。
        String sql = "SELECT id, name, number, marketplaceid, warehouseid, auditstatus, createdate "
            + "FROM db_amazon.t_erp_ship_inboundplan WHERE amazongroupid = ? ORDER BY createdate DESC LIMIT " + limit;
        return inboundSnapshot("restock_list_inbound_plans",
            "AEC 已落库 FBA 入库计划，非 Amazon 实时；status 过滤不支持（auditstatus 为数字码），请自筛",
            sql, List.of(groupId));
    }

    public Object getInboundPlan(Map<String, Object> args) {
        String id = str(args == null ? null : args.get("inbound_plan_id"));
        if (id == null) return Ports.jsonObject("ok", false, "error", "inbound_plan_id_required");
        String sql = "SELECT * FROM db_amazon.t_erp_ship_inboundplan WHERE id = ? AND amazongroupid = ? LIMIT 1";
        List<Object> params = new ArrayList<>(); params.add(id); params.add(groupId);
        return inboundSnapshot("restock_get_inbound_plan", "AEC 已落库 FBA 入库计划详情，非实时", sql, params);
    }

    public Object listShipmentDrafts(Map<String, Object> args) {
        int limit = clamp(args == null ? null : args.get("limit"));
        String sql = "SELECT s.ShipmentId, s.name, s.ShipmentStatus, s.DestinationFulfillmentCenterId, "
            + "s.TotalUnits, s.createdate FROM db_amazon.t_erp_ship_inboundshipment s "
            + "JOIN db_amazon.t_erp_ship_inboundplan p ON s.inboundplanid = p.id "
            + "WHERE p.amazongroupid = ? ORDER BY s.createdate DESC LIMIT " + limit;
        return inboundSnapshot("restock_list_shipment_drafts", "AEC 已落库入库货件，非 Amazon draft 实时", sql, List.of(groupId));
    }

    public Object getShipmentDraft(Map<String, Object> args) {
        String id = str(args == null ? null : args.get("draft_id"));
        if (id == null) return Ports.jsonObject("ok", false, "error", "draft_id_required");
        String sql = "SELECT s.* FROM db_amazon.t_erp_ship_inboundshipment s "
            + "JOIN db_amazon.t_erp_ship_inboundplan p ON s.inboundplanid = p.id "
            + "WHERE s.ShipmentId = ? AND p.amazongroupid = ? LIMIT 1";
        List<Object> params = new ArrayList<>(); params.add(id); params.add(groupId);
        return inboundSnapshot("restock_get_shipment_draft", "AEC 已落库入库货件详情，非实时", sql, params);
    }

    public Object getShipments(Map<String, Object> args) {
        String id = str(args == null ? null : args.get("draft_id"));
        if (id == null) return Ports.jsonObject("ok", false, "error", "draft_id_required");
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        String shipmentId = str(a.get("shipment_id"));
        List<Object> params = new ArrayList<>(); params.add(id); params.add(groupId);
        String sql = "SELECT s.ShipmentId, s.DestinationFulfillmentCenterId, s.ShipmentStatus, "
            + "s.TotalUnits, s.carrier, s.transtyle, s.shiped_date FROM db_amazon.t_erp_ship_inboundshipment s "
            + "JOIN db_amazon.t_erp_ship_inboundplan p ON s.inboundplanid = p.id "
            + "WHERE s.ShipmentId = ? AND p.amazongroupid = ?";
        if (shipmentId != null && !shipmentId.isEmpty()) { sql += " AND s.ShipmentId = ?"; params.add(shipmentId); }
        return inboundSnapshot("restock_get_shipments", "AEC 已落库入库货件，非 Amazon getShipment 实时", sql, params);
    }

    public Object getInboundSettings() {
        String sql = "SELECT id, name, addressLine1, city, stateOrProvinceCode, countryCode, postalCode, "
            + "contact, phone, isdefault FROM db_amazon.t_erp_ship_address WHERE groupid = ? LIMIT " + MAX_ROWS;
        return inboundSnapshot("restock_get_inbound_settings", "AEC 已落库发货地址，非 Amazon 实时前置条件", sql, List.of(groupId));
    }

    // ---------------- 通用辅助 ----------------

    private Object snapshot(String tool, String note, List<Map<String, Object>> rows) {
        return snapshot(tool, note, rows, null);
    }

    private Object snapshot(String tool, String note, List<Map<String, Object>> rows, List<String> markets) {
        Map<String, Object> out = Ports.jsonObject("ok", true, "source", "aec-replenish-snapshot",
            "tool", tool, "semantics_note", note, "groupid", groupId,
            "rows", normalize(rows), "total", rows == null ? 0 : rows.size());
        if (markets != null) out.put("marketplaceids", markets);
        return out;
    }

    /** pool 解析：空=不过滤(null)；国家码/站点组→marketplaceid 白名单；其余按原值作为 marketplaceid 过滤。 */
    private static List<String> poolMarketIds(Object pool) {
        String s = str(pool);
        if (s == null) return null;
        List<String> mapped = POOL_MARKETPLACE_IDS.get(s.toUpperCase(java.util.Locale.ROOT));
        return mapped != null ? mapped : List.of(s);
    }

    private static void appendPool(StringBuilder sql, List<Object> params, List<String> markets) {
        if (markets == null || markets.isEmpty()) return;
        sql.append(" AND marketplaceid IN (");
        for (int i = 0; i < markets.size(); i++) {
            if (i > 0) sql.append(',');
            sql.append('?');
            params.add(markets.get(i));
        }
        sql.append(')');
    }

    private static boolean truthy(Object v) {
        String s = str(v);
        return s != null && ("true".equalsIgnoreCase(s) || "1".equals(s) || "yes".equalsIgnoreCase(s));
    }

    private Object inboundSnapshot(String tool, String note, String sql, List<Object> params) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, params.toArray());
        return snapshot(tool, note, rows);
    }

    private static List<Map<String, Object>> normalize(List<Map<String, Object>> in) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (in == null) return out;
        for (Map<String, Object> row : in) {
            Map<String, Object> r = new LinkedHashMap<>();
            if (row != null) for (Map.Entry<String, Object> e : row.entrySet()) r.put(e.getKey(), jsonSafe(e.getValue()));
            out.add(r);
        }
        return out;
    }

    /** JDBC 原生类型 → JsonSupport 安全类型（与 StoreDataTools/StoreAdsTools 一致）。 */
    private static Object jsonSafe(Object v) {
        if (v == null) return null;
        if (v instanceof String || v instanceof Boolean || v instanceof Integer || v instanceof Long) return v;
        // MySQL BIGINT UNSIGNED 经 JDBC 返回 BigInteger；转 double 会丢精度（如 groupid 102184196314759643 被四舍五入成 ...648），
        // 超过 JS 安全整数的 ID 必须以字符串返回，否则模型复制 groupid 调后续工具时查不到数据。
        if (v instanceof java.math.BigInteger) {
            java.math.BigInteger bi = (java.math.BigInteger) v;
            if (bi.abs().compareTo(java.math.BigInteger.valueOf(9007199254740991L)) <= 0) return bi.longValue();
            return bi.toString();
        }
        if (v instanceof java.math.BigDecimal) {
            java.math.BigDecimal bd = (java.math.BigDecimal) v;
            if (bd.scale() <= 0) {
                java.math.BigInteger bi = bd.toBigIntegerExact();
                if (bi.abs().compareTo(java.math.BigInteger.valueOf(9007199254740991L)) <= 0) return bi.longValue();
                return bd.toPlainString();
            }
        }
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isFinite(d) && d == Math.rint(d) && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) return (long) d;
            return d;
        }
        if (v instanceof java.sql.Timestamp || v instanceof java.util.Date) return String.valueOf(v);
        if (v instanceof byte[]) return java.util.Base64.getEncoder().encodeToString((byte[]) v);
        return String.valueOf(v);
    }

    private static String str(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }

    private static int clamp(Object v) {
        if (v == null) return MAX_ROWS;
        try { int n = Integer.parseInt(String.valueOf(v)); return n < 1 ? 1 : Math.min(n, MAX_ROWS); }
        catch (NumberFormatException e) { return MAX_ROWS; }
    }
}
