package com.aec.ai.lili;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

import com.aec.ai.lili.RuntimeTools.ExtraSkillTool;

/**
 * P1 广告只读工具：把多宝鱼 ads_* 语义映射到 AEC【真实落库的广告表】。
 *
 * <p>连接层复用 P0 的独立业务库只读连接（bizJdbcTemplate，专用只读账号），全程只读、
 * 参数化查询、200 行上限，不造数据、不猜字段。所有表/字段均来自生产库真实结构审计
 * （db_amazon_adv：t_amz_adv_profile / t_amz_adv_auth / t_amz_adv_campaigns /
 * t_amz_adv_report_request / t_amz_adv_budget_rules 等）。</p>
 *
 * <p>能力边界：
 * <ul>
 *   <li>5 个工具基于真实表落地：ads_get_connection_status / ads_list_entities /
 *       ads_get_sync_status / ads_get_data_health / ads_list_recommendations；</li>
 *   <li>4 个多宝鱼工具 AEC 无对应能力（需 SUGGESTED BIDS 实时接口 / ACOS 阈值配置 /
 *       prepare→confirm 写闸门），返回结构化 {@code capability_unsupported}，明确不造数据。</li>
 * </ul>
 *
 * <p>以 ExtraSkillTool 注入现有 lili MCP，工具名保持标准名（无 provider 前缀），
 * 不改静态 ToolExecution，零回归。</p>
 */
public final class StoreAdsTools {

    private static final int MAX_ROWS = 200;

    /** ads_list_entities 的 entity_type → 真实表白名单（仅映射生产库确实存在的表）。 */
    private static final Map<String, String> ENTITY_TABLES = new LinkedHashMap<>();
    static {
        ENTITY_TABLES.put("sp_campaigns", "db_amazon_adv.t_amz_adv_campaigns");
        ENTITY_TABLES.put("sp_ad_groups", "db_amazon_adv.t_amz_adv_adgroups");
        ENTITY_TABLES.put("sp_product_ads", "db_amazon_adv.t_amz_adv_productads");
        ENTITY_TABLES.put("sp_keywords", "db_amazon_adv.t_amz_adv_keywords");
        ENTITY_TABLES.put("sp_negative_keywords", "db_amazon_adv.t_amz_adv_keywords_negativa");
        ENTITY_TABLES.put("sp_campaigns_sd", "db_amazon_adv.t_amz_adv_campaigns_sd");
        ENTITY_TABLES.put("sp_campaigns_hsa", "db_amazon_adv.t_amz_adv_campaigns_hsa");
        ENTITY_TABLES.put("sp_ad_groups_sd", "db_amazon_adv.t_amz_adv_adgroups_sd");
        ENTITY_TABLES.put("sp_product_ads_sd", "db_amazon_adv.t_amz_adv_productads_sd");
        ENTITY_TABLES.put("sp_keywords_sd", "db_amazon_adv.t_amz_adv_keywords_hsa");
    }

    private final JdbcTemplate jdbc;

    public StoreAdsTools(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------- 工具定义（ExtraSkillTool）----------------

    private static final Map<String, Object> EMPTY_SCHEMA =
        Ports.jsonObject("type", "object", "properties", new LinkedHashMap<String, Object>());

    private static Map<String, Object> storeScopeSchema(Object... optional) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("store_scope", Ports.jsonObject("type", "string",
            "description", "ads profile id（来自 ads_get_connection_status）。"));
        for (int i = 0; i + 1 < optional.length; i += 2)
            props.put((String) optional[i], optional[i + 1]);
        Map<String, Object> s = Ports.jsonObject("type", "object", "properties", props,
            "required", List.of("store_scope"));
        return s;
    }

    /** 供 LiliMcpController 注入 RuntimeTools.Options.extraSkillTools。 */
    public List<ExtraSkillTool> extraSkillTools() {
        List<ExtraSkillTool> out = new ArrayList<>();
        out.add(tool("ads_get_connection_status",
            "List the seller's REAL Amazon Ads authorizations and profiles from t_amz_adv_profile joined to t_amz_adv_auth. Each profile id is the store_scope for other ads tools. Read-only.",
            EMPTY_SCHEMA, (n, a) -> getConnectionStatus()));
        out.add(tool("ads_list_entities",
            "Read current ads entities (campaigns/ad groups/product ads/keywords and negatives) from AEC's synced real tables. entity_type selects the table (sp_campaigns, sp_ad_groups, sp_product_ads, sp_keywords, sp_negative_keywords, and *_sd variants). Capped at 200 rows. Read-only; reflects last sync, not live Ads API.",
            storeScopeSchema("entity_type", Ports.jsonObject("type", "string",
                "description", "one of " + String.join(", ", ENTITY_TABLES.keySet())),
                "limit", Ports.jsonObject("type", "integer")),
            (n, a) -> listEntities(a)));
        out.add(tool("ads_get_sync_status",
            "Recent report sync runs for a profile from t_amz_adv_report_request: request time, status and per-request outcome. Read-only.",
            storeScopeSchema("limit", Ports.jsonObject("type", "integer")),
            (n, a) -> getSyncStatus(a)));
        out.add(tool("ads_get_data_health",
            "Data freshness/completeness signals for a profile derived from REAL synced report_request timestamps and statuses. Read-only.",
            storeScopeSchema(), (n, a) -> getDataHealth(a)));
        out.add(tool("ads_list_recommendations",
            "List the seller's configured ads automation rules (budget/bidding rules) from AEC's real tables. NOTE: these are seller-configured rules, not Amazon-generated optimization suggestions. Read-only.",
            storeScopeSchema("status", Ports.jsonObject("type", "string"),
                "limit", Ports.jsonObject("type", "integer")),
            (n, a) -> listRecommendations(a)));
        // 4 个 C 级：AEC 无对应能力，明确返回 unsupported，不造数据。
        out.add(tool("ads_get_bid_recommendations",
            "Amazon SUGGESTED BIDS. NOT available in AEC (no live Suggested Bids API integration). Returns capability_unsupported.",
            storeScopeSchema(), (n, a) -> unsupported("ads_get_bid_recommendations",
                "AEC 未接入 Amazon SUGGESTED BIDS 实时接口，无真实数据源，拒绝返回猜测值。")));
        out.add(tool("ads_get_settings",
            "ACOS thresholds / click-cost gates. NOT available in AEC (no such config table). Returns capability_unsupported.",
            storeScopeSchema(), (n, a) -> unsupported("ads_get_settings",
                "AEC 无 ACOS 阈值/点击成本闸门配置表，无真实数据源，拒绝返回猜测值。")));
        out.add(tool("ads_prepare_apply",
            "Step-1 write plan for applying recommendations. NOT available in AEC (no prepare→confirm gate). Returns capability_unsupported.",
            storeScopeSchema("recommendation_ids", Ports.jsonObject("type", "string")),
            (n, a) -> unsupported("ads_prepare_apply",
                "AEC 无 prepare→confirm 写闸门协议，且本工具仅只读执行器可用，拒绝生成写计划。")));
        out.add(tool("ads_prepare_changes",
            "Step-1 write plan for authoring ads changes. NOT available in AEC (no prepare→confirm gate). Returns capability_unsupported.",
            storeScopeSchema("changes_json", Ports.jsonObject("type", "string")),
            (n, a) -> unsupported("ads_prepare_changes",
                "AEC 无 prepare→confirm 写闸门协议，且本工具仅只读执行器可用，拒绝生成写计划。")));
        return out;
    }

    private static ExtraSkillTool tool(String name, String desc, Map<String, Object> schema,
                                       com.aec.ai.lili.Ports.ToolExecutor dispatch) {
        return new ExtraSkillTool(
            new Ports.ToolDefinition(name, desc, schema, Ports.annotations(true)), dispatch);
    }

    // ---------------- 实现（全部基于真实表、参数化、只读）----------------

    /** ads_get_connection_status：profile join auth，返回真实 profile 与 group/shop 映射。 */
    public Object getConnectionStatus() {
        String sql = "SELECT p.id AS profileid, p.countryCode, p.currencyCode, p.marketplaceId, "
            + "p.sellerId, a.id AS authid, a.groupid, a.shopid, a.disable AS authDisabled "
            + "FROM db_amazon_adv.t_amz_adv_profile p LEFT JOIN db_amazon_adv.t_amz_adv_auth a ON a.id = p.advauthId "
            + "ORDER BY p.id LIMIT " + MAX_ROWS;
        List<Map<String, Object>> rows = normalize(jdbc.queryForList(sql));
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql:db_amazon_adv",
            "connections", rows, "total", rows.size());
    }

    /** ads_list_entities：entity_type → 真实表白名单，按 profileid 过滤，limit 上限。 */
    public Object listEntities(Map<String, Object> args) {
        Long profileId = parseLong(args == null ? null : args.get("store_scope"));
        if (profileId == null) return Ports.jsonObject("ok", false, "error", "invalid_store_scope");
        String et = args == null ? null : str(args.get("entity_type"));
        if (et == null || et.isEmpty()) return Ports.jsonObject("ok", false, "error", "entity_type_required");
        String table = ENTITY_TABLES.get(et.toLowerCase(Locale.ROOT));
        if (table == null)
            return Ports.jsonObject("ok", false, "error", "entity_type_unsupported",
                "supported", new ArrayList<>(ENTITY_TABLES.keySet()));
        int limit = clamp(args == null ? null : args.get("limit"));
        // 表名来自静态白名单（非用户输入拼接）；profileid 与 limit 均参数化。
        String sql = "SELECT * FROM " + table + " WHERE profileid = ? LIMIT " + limit;
        List<Map<String, Object>> rows = normalize(jdbc.queryForList(sql, profileId));
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql:db_amazon_adv",
            "entity_type", et, "table", table, "rows", rows.size(),
            "note", "来自 AEC 已落库的同步数据，反映最近一次同步，非 Ads API 实时值。",
            "data", rows);
    }

    /** ads_get_sync_status：t_amz_adv_report_request 按 profileId 过滤。 */
    public Object getSyncStatus(Map<String, Object> args) {
        Long profileId = parseLong(args == null ? null : args.get("store_scope"));
        if (profileId == null) return Ports.jsonObject("ok", false, "error", "invalid_store_scope");
        int limit = clamp(args == null ? null : args.get("limit"));
        String sql = "SELECT reportId, recordType, status, statusDetails, reportType, campaignType, "
            + "startDate, endDate, requesttime, opttime, treat_status "
            + "FROM db_amazon_adv.t_amz_adv_report_request WHERE profileId = ? "
            + "ORDER BY requesttime DESC LIMIT " + limit;
        List<Map<String, Object>> rows = normalize(jdbc.queryForList(sql, profileId));
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql:db_amazon_adv",
            "rows", rows.size(), "data", rows);
    }

    /** ads_get_data_health：基于真实 report_request 的最新成功/失败时间与近期失败数。 */
    public Object getDataHealth(Map<String, Object> args) {
        Long profileId = parseLong(args == null ? null : args.get("store_scope"));
        if (profileId == null) return Ports.jsonObject("ok", false, "error", "invalid_store_scope");
        String sql = "SELECT MAX(requesttime) AS lastRequest, MAX(opttime) AS lastProcessed, "
            + "COUNT(*) AS totalRequests, "
            + "SUM(CASE WHEN LOWER(COALESCE(status,'')) IN ('success','completed','done') THEN 1 ELSE 0 END) AS successCount, "
            + "SUM(CASE WHEN LOWER(COALESCE(status,'')) IN ('error','failed','failure') THEN 1 ELSE 0 END) AS failureCount "
            + "FROM db_amazon_adv.t_amz_adv_report_request WHERE profileId = ?";
        List<Map<String, Object>> rows = normalize(jdbc.queryForList(sql, profileId));
        Map<String, Object> m = rows.isEmpty() ? new LinkedHashMap<>() : rows.get(0);
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql:db_amazon_adv",
            "profileid", profileId, "health", m,
            "note", "由真实 report_request 状态与时间戳派生，未做主观健康度打分。");
    }

    /** ads_list_recommendations：真实配置规则（budget/bidding），明确标注非 SUGGESTED 建议。 */
    public Object listRecommendations(Map<String, Object> args) {
        Long profileId = parseLong(args == null ? null : args.get("store_scope"));
        if (profileId == null) return Ports.jsonObject("ok", false, "error", "invalid_store_scope");
        int limit = clamp(args == null ? null : args.get("limit"));
        String sql = "SELECT rule_id, profileid, campaigntype, rule_state, rule_type, "
            + "name, budget_increase_by, created_date, last_updated_date, rule_status "
            + "FROM db_amazon_adv.t_amz_adv_budget_rules WHERE profileid = ? ORDER BY last_updated_date DESC LIMIT " + limit;
        List<Map<String, Object>> rows = normalize(jdbc.queryForList(sql, profileId));
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql:db_amazon_adv",
            "rows", rows.size(),
            "note", "返回卖家已配置的预算/竞价自动化规则，非 Amazon 生成的优化建议（AEC 无后者数据源）。",
            "data", rows);
    }

    /** 无能力工具的结构化响应：明确、可审计、不造数据。 */
    public Object unsupported(String name, String reason) {
        return Ports.jsonObject("ok", false, "error", "capability_unsupported",
            "tool", name, "reason", reason,
            "nextPath", "/amazon-ads");
    }

    // ---------------- 工具方法 ----------------

    /**
     * JDBC 结果规范化：JsonSupport 只接受 String/Boolean/Integer/Long/Number/Map/Iterable，
     * 而 queryForList 会返回 java.sql.Date/Timestamp/BigDecimal/byte[] 等，直接序列化会抛
     * Unsupported JSON value。此处统一转成 JSON 安全类型（日期→字符串，byte[]→Base64）。
     */
    private static List<Map<String, Object>> normalize(List<Map<String, Object>> in) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (in == null) return out;
        for (Map<String, Object> row : in) {
            Map<String, Object> r = new LinkedHashMap<>();
            if (row != null) {
                for (Map.Entry<String, Object> e : row.entrySet()) {
                    r.put(e.getKey(), jsonSafe(e.getValue()));
                }
            }
            out.add(r);
        }
        return out;
    }

    private static Object jsonSafe(Object v) {
        if (v == null) return null;
        if (v instanceof String || v instanceof Boolean || v instanceof Integer || v instanceof Long) return v;
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isFinite(d) && d == Math.rint(d) && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
                return (long) d;   // 显式分支，避免三元运算符把 long/double 提升为 Double
            }
            return d;
        }
        if (v instanceof java.sql.Timestamp || v instanceof java.util.Date) return String.valueOf(v);
        if (v instanceof byte[]) return java.util.Base64.getEncoder().encodeToString((byte[]) v);
        return String.valueOf(v);
    }

    private static Long parseLong(Object v) {
        if (v == null) return null;
        try { return Long.valueOf(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { return null; }
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v).trim();
    }

    private static int clamp(Object v) {
        if (v == null) return MAX_ROWS;
        try {
            int n = Integer.parseInt(String.valueOf(v));
            if (n < 1) return 1;
            return Math.min(n, MAX_ROWS);
        } catch (NumberFormatException e) { return MAX_ROWS; }
    }
}
