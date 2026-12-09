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
 *   <li>7 个工具基于真实表 / 真实端点落地：ads_get_connection_status / ads_list_entities /
 *       ads_get_sync_status / ads_get_data_health / ads_list_recommendations /
 *       ads_get_bid_recommendations（实时 Amazon Suggested Bids，经 ERP 只读转发）/ 
 *       ads_prepare_changes（真实校验型预览，基于已落库实体，只读不写）；</li>
 *   <li>2 个多宝鱼工具 AEC 无对应能力（ACOS 阈值配置表 / 应用已批准建议的写闸门，
 *       后者由 StoreWriteTools 的 7 个 prepare→confirm 工具覆盖），返回结构化
 *       {@code capability_unsupported}，明确不造数据。</li>
 * </ul>
 *
 * <p>ads_prepare_changes 为只读预览：解析 changes_json，按真实广告实体核对目标对象存在性与
 * 当前值，生成 before/after 预览与一次性 preview_id；不写库、不生成可执行 confirm_phrase
 * （避免空头承诺），真正执行须走 Seller Central 或 StoreWriteTools 的写闸门。
 * ads_get_bid_recommendations 为实时外呼，如实标注数据源，失败返回结构化错误不造数据。</p>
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
    private final ErpReadOnlyTransport transport;

    public StoreAdsTools(JdbcTemplate jdbc) {
        this(jdbc, null);
    }

    public StoreAdsTools(JdbcTemplate jdbc, ErpReadOnlyTransport transport) {
        this.jdbc = jdbc;
        this.transport = transport;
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
        // 实时竞价建议：经 ERP 只读转发调 AEC/amazon-adv 的 getKeywordSuggestBid（真实 Amazon 官方建议价）。
        out.add(tool("ads_get_bid_recommendations",
            "Amazon SUGGESTED BIDS, LIVE from Amazon Ads API via AEC (not ACOS-derived). Pass keyword_ids "
            + "(comma-separated real keyword ids from ads_list_entities sp_keywords) with store_scope to get "
            + "the real suggested bid range Seller Central shows. Real external read; returns structured error "
            + "if the upstream/auth is unavailable — never a guessed value.",
            storeScopeSchema("keyword_ids", Ports.jsonObject("type", "string",
                "description", "comma-separated real keyword ids to look up live suggested bids.")),
            (n, a) -> getBidRecommendations(a)));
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
            "READ-ONLY validation preview for a batch of ads changes (never writes). Pass store_scope and "
            + "changes_json (JSON array; each item has a 'kind' such as set_bid / add_negative_keyword / "
            + "set_budget / set_*_state, plus target ids/values). Each item is checked against AEC's real "
            + "synced ad entities and returned with before/after and a validation status, plus a one-time "
            + "preview_id for the batch. No confirm_phrase is issued and nothing is written — to actually "
            + "execute, use the StoreWriteTools ads_* prepare→confirm tools or Seller Central. "
            + "Unknown/found-no-match entities are reported, never fabricated.",
            storeScopeSchema("changes_json", Ports.jsonObject("type", "string",
                "description", "JSON array of change items; each has kind + target ids/values.")),
            (n, a) -> prepareChanges(a)));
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

    /** ads_get_bid_recommendations：按真实 keywordId 查归属后，实时读取 Amazon 官方建议竞价。 */
    public Object getBidRecommendations(Map<String, Object> args) {
        Long profileId = parseLong(args == null ? null : args.get("store_scope"));
        if (profileId == null) return Ports.jsonObject("ok", false, "error", "invalid_store_scope");
        String idsRaw = str(args == null ? null : args.get("keyword_ids"));
        if (idsRaw == null || idsRaw.isEmpty())
            return Ports.jsonObject("ok", false, "error", "keyword_ids_required",
                "hint", "传入 ads_list_entities(sp_keywords) 返回的真实 keywordId（逗号分隔）。");
        if (transport == null)
            return Ports.jsonObject("ok", false, "error", "transport_unavailable",
                "reason", "未配置 ERP 只读转发通道，拒绝返回猜测的建议价。");

        List<Object> results = new ArrayList<>();
        List<Object> unresolved = new ArrayList<>();
        String[] ids = idsRaw.split(",");
        int count = 0;
        for (String raw : ids) {
            if (count++ >= MAX_ROWS) break;
            String id = raw == null ? "" : raw.trim();
            if (id.isEmpty()) continue;
            Long keywordId;
            try { keywordId = Long.valueOf(id); }
            catch (NumberFormatException e) { unresolved.add(Ports.jsonObject("keyword_id", id, "status", "invalid_id")); continue; }
            // 归属校验：keywordId 必须真实存在于该 profile 的已落库关键词表，防跨租户查询与造数据。
            List<Map<String, Object>> found = normalize(jdbc == null ? new ArrayList<>()
                : jdbc.queryForList("SELECT keywordid, keywordtext, matchtype, bid, state "
                    + "FROM db_amazon_adv.t_amz_adv_keywords WHERE profileid = ? AND keywordid = ? LIMIT 1",
                    profileId, keywordId));
            if (found.isEmpty()) {
                unresolved.add(Ports.jsonObject("keyword_id", id, "status", "not_found_in_profile"));
                continue;
            }
            Map<String, Object> term = found.get(0);
            Map<String, Object> live = transport.getKeywordSuggestedBid(String.valueOf(profileId), id);
            if (!Boolean.TRUE.equals(live.get("ok"))) {
                unresolved.add(Ports.jsonObject("keyword_id", id, "status", "live_lookup_failed",
                    "error", live.get("error"), "message", live.get("message")));
                continue;
            }
            results.add(Ports.jsonObject("keyword_id", keywordId,
                "keyword_text", term.get("keywordtext"), "match_type", term.get("matchtype"),
                "current_bid", term.get("bid"), "state", term.get("state"),
                "suggested_bid", live.get("data"), "source", live.get("source")));
        }
        return Ports.jsonObject("ok", true, "source", "amazon-suggested-bids:live-via-aec",
            "profileid", profileId, "resolved", results.size(), "unresolved", unresolved.size(),
            "data", results, "not_resolved", unresolved,
            "note", "suggested_bid 为 Amazon 官方实时建议价（经 AEC/amazon-adv 转发）；"
                + "current_bid 为 AEC 已落库当前出价。实时外呼失败或找不到归属关键词的条目列在 not_resolved，未编造数值。");
    }

    /** ads_prepare_changes：只读校验型预览，基于真实广告实体核对目标对象，绝不写库。 */
    public Object prepareChanges(Map<String, Object> args) {
        Long profileId = parseLong(args == null ? null : args.get("store_scope"));
        if (profileId == null) return Ports.jsonObject("ok", false, "error", "invalid_store_scope");
        String changesRaw = str(args == null ? null : args.get("changes_json"));
        if (changesRaw == null || changesRaw.isEmpty())
            return Ports.jsonObject("ok", false, "error", "changes_json_required");

        List<Object> items;
        try { items = JsonSupport.parseArray(changesRaw); }
        catch (Exception e) { return Ports.jsonObject("ok", false, "error", "invalid_changes_json", "message", String.valueOf(e.getMessage())); }
        if (items == null || items.isEmpty())
            return Ports.jsonObject("ok", false, "error", "empty_changes_json");
        if (items.size() > MAX_ROWS)
            return Ports.jsonObject("ok", false, "error", "too_many_changes", "max", MAX_ROWS);

        List<Object> preview = new ArrayList<>();
        for (Object o : items) {
            Map<String, Object> item = JsonSupport.obj(o);
            if (item == null) { preview.add(Ports.jsonObject("status", "invalid_item")); continue; }
            preview.add(validateChange(profileId, item));
        }
        String previewId = "PREVIEW-" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql:db_amazon_adv",
            "preview_id", previewId, "executed", false, "writable", false,
            "profileid", profileId, "items", preview.size(),
            "preview", preview,
            "note", "这是只读校验型预览：before 来自 AEC 已落库真实实体，after 为请求的目标值，未写任何数据、"
                + "不生成可执行 confirm_phrase。真正执行须经 Seller Central 或 StoreWriteTools 的 prepare→confirm 写闸门。",
            "nextPath", "/amazon-ads");
    }

    /** 校验单条变更：按 kind 查真实实体，返回 before/after 与校验状态；查不到如实标注。 */
    private Map<String, Object> validateChange(Long profileId, Map<String, Object> item) {
        String kind = str(item.get("kind"));
        Object before = null;
        String status;
        String reason = null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kind", kind == null ? "" : kind);
        for (String key : new String[]{"target_id", "campaign_id", "ad_group_id", "keyword_id",
            "keyword_text", "match_type", "bid", "budget", "state", "target_value"})
            if (item.containsKey(key)) out.put(key, item.get(key));

        if (kind == null) { out.put("status", "missing_kind"); return out; }
        if (jdbc == null) { out.put("status", "no_datasource"); out.put("reason", "未配置只读业务库连接"); return out; }

        try {
            switch (kind) {
                case "set_bid": {
                    Long keywordId = parseLong(item.get("keyword_id"));
                    if (keywordId == null) { status = "missing_keyword_id"; break; }
                    List<Map<String, Object>> rows = normalize(jdbc.queryForList(
                        "SELECT bid FROM db_amazon_adv.t_amz_adv_keywords WHERE profileid=? AND keywordid=? LIMIT 1",
                        profileId, keywordId));
                    if (rows.isEmpty()) { status = "not_found_in_profile"; break; }
                    before = rows.get(0).get("bid"); status = "validated"; break;
                }
                case "add_negative_keyword": {
                    Long campaignId = parseLong(item.get("campaign_id"));
                    if (campaignId == null) { status = "missing_campaign_id"; break; }
                    List<Map<String, Object>> rows = normalize(jdbc.queryForList(
                        "SELECT campaignid FROM db_amazon_adv.t_amz_adv_campaigns WHERE profileid=? AND campaignid=? LIMIT 1",
                        profileId, campaignId));
                    status = rows.isEmpty() ? "campaign_not_found_in_profile" : "validated"; break;
                }
                case "set_budget": {
                    Long campaignId = parseLong(item.get("campaign_id"));
                    if (campaignId == null) { status = "missing_campaign_id"; break; }
                    List<Map<String, Object>> rows = normalize(jdbc.queryForList(
                        "SELECT budget FROM db_amazon_adv.t_amz_adv_campaigns WHERE profileid=? AND campaignid=? LIMIT 1",
                        profileId, campaignId));
                    if (rows.isEmpty()) { status = "campaign_not_found_in_profile"; break; }
                    before = rows.get(0).get("budget"); status = "validated"; break;
                }
                case "set_campaign_state":
                case "set_ad_group_state":
                case "set_keyword_state": {
                    boolean isCampaign = "set_campaign_state".equals(kind);
                    boolean isAdGroup = "set_ad_group_state".equals(kind);
                    String table = isCampaign ? "t_amz_adv_campaigns"
                        : isAdGroup ? "t_amz_adv_adgroups" : "t_amz_adv_keywords";
                    String idCol = isCampaign ? "campaignid" : isAdGroup ? "adgroupid" : "keywordid";
                    String idField = isCampaign ? "campaign_id" : isAdGroup ? "ad_group_id" : "keyword_id";
                    Long targetId = parseLong(item.get(idField));
                    if (targetId == null) { status = "missing_" + idField; break; }
                    List<Map<String, Object>> rows = normalize(jdbc.queryForList(
                        "SELECT state FROM db_amazon_adv." + table + " WHERE profileid=? AND " + idCol + "=? LIMIT 1",
                        profileId, targetId));
                    if (rows.isEmpty()) { status = "not_found_in_profile"; break; }
                    before = rows.get(0).get("state"); status = "validated"; break;
                }
                default:
                    status = "kind_not_verifiable";
                    reason = "该 kind 无对应的真实实体校验查询，未编造校验结果；请人工核对或在 Seller Central 执行。";
            }
        } catch (Exception e) {
            status = "validation_error";
            reason = e.getMessage() == null ? "VALIDATION_FAILED" : e.getMessage();
        }
        out.put("status", status);
        out.put("before", before);
        out.put("after", firstPresent(item, "target_value", "bid", "budget", "state"));
        if (reason != null) out.put("reason", reason);
        return out;
    }

    /** 目标值：优先 target_value，其次按字段名取，均来自请求本身而非编造。 */
    private static Object firstPresent(Map<String, Object> item, String... keys) {
        for (String k : keys) if (item.containsKey(k) && item.get(k) != null) return item.get(k);
        return null;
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
