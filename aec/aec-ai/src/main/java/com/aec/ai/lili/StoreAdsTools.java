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
 *   <li>7 个工具基于真实表落地：ads_get_connection_status / ads_list_entities /
 *       ads_get_sync_status / ads_get_data_health / ads_list_recommendations /
 *       ads_get_bid_recommendations（基于已落库真实报表数据 + 通用广告调节规则推导建议价，
 *       不依赖 Amazon 官方建议接口、不实时外呼）/ ads_prepare_changes（真实校验型预览，
 *       基于已落库实体，只读不写）；</li>
 *   <li>2 个多宝鱼工具 AEC 无对应能力（ACOS 阈值配置表 / 应用已批准建议的写闸门，
 *       后者由 StoreWriteTools 的 7 个 prepare→confirm 工具覆盖），返回结构化
 *       {@code capability_unsupported}，明确不造数据。</li>
 * </ul>
 *
 * <p>ads_prepare_changes 为只读预览：解析 changes_json，按真实广告实体核对目标对象存在性与
 * 当前值，生成 before/after 预览与一次性 preview_id；不写库、不生成可执行 confirm_phrase
 * （避免空头承诺），真正执行须走 Seller Central 或 StoreWriteTools 的写闸门。
 * ads_get_bid_recommendations 为只读规则推导：聚合最近 N 天真实报表（曝光/点击/花费/归因转化/销售），
 * 按通用广告调节规则（ACOS 偏高或转化差则降价、无曝光则提价、健康则维持）给出建议价与理由；
 * 无真实数据的条目标注 insufficient_data，绝不编造建议价，也不写回任何出价。</p>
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
            "Read current ads entities (campaigns/ad groups/product ads/keywords and negatives) from AEC's synced real tables. entity_type selects the table (sp_campaigns, sp_ad_groups, sp_product_ads, sp_keywords, sp_negative_keywords, and *_sd variants). CAPPED at 200 rows with NO ordering (not the full dataset — use ads_keyword_performance for full-coverage performance screening). Read-only; reflects last sync, not live Ads API.",
            storeScopeSchema("entity_type", Ports.jsonObject("type", "string",
                "description", "one of " + String.join(", ", ENTITY_TABLES.keySet())),
                "limit", Ports.jsonObject("type", "integer")),
            (n, a) -> listEntities(a)));
        out.add(tool("ads_keyword_performance",
            "Aggregate REAL SP keyword performance for the store's active serving chain (keyword+adgroup+campaign all enabled) "
            + "over the last N days from AEC's synced report tables (rpt2_sp_keywords + attributed), and screen keywords by tier. "
            + "Always returns a store-level tier summary (keywords_total/by_state, active_chain_total, reported_in_window, has_cost, "
            + "zero_click, no_report_in_window, never_reported_full_history) plus paginated rows for bucket: "
            + "has_cost (cost>0) | zero_click (impressions>0 & clicks=0) | no_report (no report row in window — NOT the same as no impressions) | all. "
            + "Optional min_impressions, asin (keywords in adgroups advertising this ASIN), sort_by(cost|impressions|clicks|sales|bid|keyword_id), "
            + "sort_dir(desc|asc), page, page_size(max 200). Use this for full-coverage screening instead of ads_list_entities (which is capped at 200 rows). Read-only.",
            storeScopeSchema(
                "days", Ports.jsonObject("type", "integer", "description", "lookback window in days, default 30, max 180"),
                "bucket", Ports.jsonObject("type", "string",
                    "description", "has_cost | zero_click | no_report | all; default has_cost"),
                "min_impressions", Ports.jsonObject("type", "integer",
                    "description", "only rows with impressions >= this value"),
                "asin", Ports.jsonObject("type", "string",
                    "description", "only keywords in ad groups that have a product ad for this ASIN"),
                "sort_by", Ports.jsonObject("type", "string",
                    "description", "cost | impressions | clicks | sales | bid | keyword_id | report_days; default cost"),
                "sort_dir", Ports.jsonObject("type", "string", "description", "desc (default) or asc"),
                "page", Ports.jsonObject("type", "integer", "description", "1-based page, default 1"),
                "page_size", Ports.jsonObject("type", "integer", "description", "rows per page, default 50, max 200")),
            (n, a) -> keywordPerformance(a)));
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
            "READ-ONLY bid advice derived from AEC's real synced ad reports (NOT Amazon Suggested Bids, no live "
            + "external call). Pass keyword_ids (comma-separated real keyword ids; MAX 200 ids per call, N+1 query per id) "
            + "with store_scope. First screen candidates with ads_keyword_performance, then derive for the shortlisted ids. "
            + "Aggregates the last 30 days of real impressions/clicks/cost/attributed conversions+sales, and applies general "
            + "ad-tuning rules. Items without report rows are marked insufficient_data (no-report is NOT treated as no-impression). "
            + "Returns current_bid, suggested_bid, action and reason; never fabricates a value, and nothing is written back.",
            storeScopeSchema("keyword_ids", Ports.jsonObject("type", "string",
                "description", "comma-separated real keyword ids to derive bid advice from.")),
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
        long total = 0;
        try {
            List<Map<String, Object>> cnt = normalize(jdbc.queryForList(
                "SELECT COUNT(*) AS total FROM " + table + " WHERE profileid = ?", profileId));
            if (!cnt.isEmpty()) total = (long) num(cnt.get(0).get("total"));
        } catch (Exception ignore) {
            // 计数失败不影响主查询；total 未知时返回 -1
            total = -1;
        }
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql:db_amazon_adv",
            "entity_type", et, "table", table, "rows", rows.size(), "limit", limit,
            "total", total, "truncated", total >= 0 && total > rows.size(),
            "note", "来自 AEC 已落库的同步数据，反映最近一次同步，非 Ads API 实时值。仅返回前 " + limit
                + " 条（上限 " + MAX_ROWS + "）、无 ORDER BY，不代表全量；"
                + "按报表表现筛选全量关键词请用 ads_keyword_performance。",
            "data", rows);
    }

    private static final int PERF_MAX_PAGE_SIZE = 200;
    private static final Map<String, String> PERF_SORT = new LinkedHashMap<>();
    static {
        PERF_SORT.put("cost", "cost");
        PERF_SORT.put("impressions", "impressions");
        PERF_SORT.put("clicks", "clicks");
        PERF_SORT.put("sales", "sales_7d");
        PERF_SORT.put("bid", "bid");
        PERF_SORT.put("keyword_id", "keyword_id");
        PERF_SORT.put("report_days", "report_days");
    }

    /**
     * ads_keyword_performance：按近 N 天真实 SP 关键词报表分桶筛选（全量覆盖可投放链路，不受 200 行样本限制）。
     * 只读聚合：t_amz_adv_keywords + adgroups + campaigns（均 enabled、campaignType=sp）
     * LEFT JOIN rpt2_sp_keywords 聚合 + rpt2_sp_keywords_attributed 聚合。缺报表如实归入 no_report，
     * 不把“无报表行”伪装成“零曝光”。
     */
    public Object keywordPerformance(Map<String, Object> args) {
        Long profileId = parseLong(args == null ? null : args.get("store_scope"));
        if (profileId == null) return Ports.jsonObject("ok", false, "error", "invalid_store_scope");
        String bucket = str(args == null ? null : args.get("bucket"));
        if (bucket == null || bucket.isEmpty()) bucket = "has_cost";
        bucket = bucket.toLowerCase(Locale.ROOT);
        if (!List.of("has_cost", "zero_click", "no_report", "all").contains(bucket))
            return Ports.jsonObject("ok", false, "error", "unsupported_bucket",
                "supported", List.of("has_cost", "zero_click", "no_report", "all"));
        if (jdbc == null)
            return Ports.jsonObject("ok", false, "error", "datasource_unavailable",
                "reason", "未配置只读业务库连接，无法读取真实报表数据，拒绝返回猜测值。");

        int days = intArg(args == null ? null : args.get("days"), 30, 1, 180);
        Integer minImp = optInt(args == null ? null : args.get("min_impressions"));
        String asin = str(args == null ? null : args.get("asin"));
        String sortBy = str(args == null ? null : args.get("sort_by"));
        String sortDir = str(args == null ? null : args.get("sort_dir"));
        String sortCol = PERF_SORT.get(sortBy == null ? "" : sortBy.toLowerCase(Locale.ROOT));
        if (sortCol == null) sortCol = "cost";
        String dir = "asc".equalsIgnoreCase(sortDir == null ? "" : sortDir) ? "ASC" : "DESC";
        int page = intArg(args == null ? null : args.get("page"), 1, 1, 100000);
        int pageSize = intArg(args == null ? null : args.get("page_size"), 50, 1, PERF_MAX_PAGE_SIZE);

        String start = java.time.LocalDate.now().minusDays(days).toString();
        String activeJoin =
            "FROM db_amazon_adv.t_amz_adv_keywords k "
            + "JOIN db_amazon_adv.t_amz_adv_adgroups g ON g.adGroupId = k.adGroupId AND g.profileid = k.profileid "
            + "JOIN db_amazon_adv.t_amz_adv_campaigns c ON c.campaignId = k.campaignId AND c.profileid = k.profileid "
            + "WHERE k.profileid = ? AND LOWER(COALESCE(k.campaignType,'')) = 'sp' "
            + "AND LOWER(COALESCE(k.state,'')) = 'enabled' "
            + "AND LOWER(COALESCE(g.state,'')) = 'enabled' "
            + "AND LOWER(COALESCE(c.state,'')) = 'enabled' ";

        // 1) 整店分桶摘要（不受 bucket/asin 过滤影响，用于判断本次该处理哪一层、总量多大）
        Map<String, Object> summary = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> stateRows = normalize(jdbc.queryForList(
                "SELECT LOWER(COALESCE(state,'unknown')) AS state, COUNT(*) AS cnt "
                    + "FROM db_amazon_adv.t_amz_adv_keywords WHERE profileid = ? GROUP BY 1", profileId));
            Map<String, Object> byState = new LinkedHashMap<>();
            long totalKw = 0;
            for (Map<String, Object> r : stateRows) {
                byState.put(str(r.get("state")), r.get("cnt"));
                totalKw += (long) num(r.get("cnt"));
            }
            summary.put("keywords_total", totalKw);
            summary.put("keywords_by_state", byState);

            List<Map<String, Object>> agg = normalize(jdbc.queryForList(
                "SELECT COUNT(*) AS active_chain_total, "
                    + "SUM(CASE WHEN r.keywordId IS NOT NULL THEN 1 ELSE 0 END) AS reported_in_window, "
                    + "SUM(CASE WHEN COALESCE(r.cost,0) > 0 THEN 1 ELSE 0 END) AS has_cost, "
                    + "SUM(CASE WHEN COALESCE(r.imp,0) > 0 AND COALESCE(r.clk,0) = 0 THEN 1 ELSE 0 END) AS zero_click, "
                    + "SUM(CASE WHEN COALESCE(r.imp,0) > 0 AND COALESCE(r.clk,0) = 0 AND COALESCE(r.cost,0) = 0 THEN 1 ELSE 0 END) AS zero_cost_with_impressions, "
                    + "SUM(CASE WHEN r.keywordId IS NULL THEN 1 ELSE 0 END) AS no_report_in_window, "
                    + "SUM(CASE WHEN rf.keywordId IS NULL THEN 1 ELSE 0 END) AS never_reported_full_history "
                    + "FROM db_amazon_adv.t_amz_adv_keywords k "
                    + "JOIN db_amazon_adv.t_amz_adv_adgroups g ON g.adGroupId = k.adGroupId AND g.profileid = k.profileid "
                    + "JOIN db_amazon_adv.t_amz_adv_campaigns c ON c.campaignId = k.campaignId AND c.profileid = k.profileid "
                    + "LEFT JOIN (SELECT DISTINCT keywordId FROM db_amazon_adv.t_amz_adv_rpt2_sp_keywords "
                    + "  WHERE profileid = ? AND bydate >= ?) r ON r.keywordId = k.keywordId "
                    + "LEFT JOIN (SELECT DISTINCT keywordId FROM db_amazon_adv.t_amz_adv_rpt2_sp_keywords "
                    + "  WHERE profileid = ?) rf ON rf.keywordId = k.keywordId "
                    + activeJoin,
                profileId, start, profileId, profileId));
            if (!agg.isEmpty()) summary.putAll(agg.get(0));

            List<Map<String, Object>> win = normalize(jdbc.queryForList(
                "SELECT MIN(bydate) AS report_min_date, MAX(bydate) AS report_max_date "
                    + "FROM db_amazon_adv.t_amz_adv_rpt2_sp_keywords WHERE profileid = ?", profileId));
            if (!win.isEmpty()) summary.put("report_window", win.get(0));
        } catch (Exception e) {
            return Ports.jsonObject("ok", false, "error", "summary_query_failed",
                "message", e.getMessage() == null ? "SUMMARY_FAILED" : e.getMessage());
        }

        // 2) 候选行：基于同一可投放链路 + 窗口报表聚合，按 bucket 过滤、安全白名单排序分页
        String baseSql =
            "SELECT k.keywordId AS keyword_id, k.keywordText AS keyword_text, k.matchType AS match_type, "
            + "k.state AS state, k.bid AS bid, k.campaignId AS campaign_id, k.adGroupId AS ad_group_id, "
            + "c.name AS campaign_name, g.name AS ad_group_name, "
            + "COALESCE(r.imp,0) AS impressions, COALESCE(r.clk,0) AS clicks, COALESCE(r.cost,0) AS cost, "
            + "COALESCE(a.conv,0) AS conversions_7d, COALESCE(a.sales,0) AS sales_7d, "
            + "COALESCE(r.report_days,0) AS report_days "
            + "FROM db_amazon_adv.t_amz_adv_keywords k "
            + "JOIN db_amazon_adv.t_amz_adv_adgroups g ON g.adGroupId = k.adGroupId AND g.profileid = k.profileid "
            + "JOIN db_amazon_adv.t_amz_adv_campaigns c ON c.campaignId = k.campaignId AND c.profileid = k.profileid "
            + "LEFT JOIN (SELECT keywordId, SUM(impressions) imp, SUM(clicks) clk, SUM(cost) cost, COUNT(*) report_days "
            + "  FROM db_amazon_adv.t_amz_adv_rpt2_sp_keywords WHERE profileid = ? AND bydate >= ? GROUP BY keywordId) r "
            + "  ON r.keywordId = k.keywordId "
            + "LEFT JOIN (SELECT keywordId, SUM(attributedConversions7d) conv, SUM(attributedSales7d) sales "
            + "  FROM db_amazon_adv.t_amz_adv_rpt2_sp_keywords_attributed WHERE bydate >= ? GROUP BY keywordId) a "
            + "  ON a.keywordId = k.keywordId "
            + activeJoin;
        List<Object> baseParams = new ArrayList<>();
        baseParams.add(profileId);
        baseParams.add(start);
        baseParams.add(start);
        baseParams.add(profileId);
        if (asin != null && !asin.isEmpty()) {
            baseSql += "AND EXISTS (SELECT 1 FROM db_amazon_adv.t_amz_adv_productads p "
                + "WHERE p.profileid = k.profileid AND p.adGroupId = k.adGroupId AND p.asin = ?) ";
            baseParams.add(asin);
        }

        String filter = "";
        List<Object> filterParams = new ArrayList<>();
        if ("has_cost".equals(bucket)) {
            filter += " WHERE t.cost > 0";
        } else if ("zero_click".equals(bucket)) {
            filter += " WHERE t.impressions > 0 AND t.clicks = 0";
        } else if ("no_report".equals(bucket)) {
            filter += " WHERE t.report_days = 0";
        }
        if (minImp != null) {
            filter += filter.isEmpty() ? " WHERE" : " AND";
            filter += " t.impressions >= ?";
            filterParams.add(minImp);
        }

        List<Object> countParams = new ArrayList<>(baseParams);
        countParams.addAll(filterParams);
        long totalRows = 0;
        List<Map<String, Object>> data = new ArrayList<>();
        try {
            List<Map<String, Object>> cnt = normalize(jdbc.queryForList(
                "SELECT COUNT(*) AS total FROM (" + baseSql + ") t" + filter, countParams.toArray()));
            if (!cnt.isEmpty()) totalRows = (long) num(cnt.get(0).get("total"));

            List<Object> pageParams = new ArrayList<>(countParams);
            pageParams.add(pageSize);
            pageParams.add((page - 1) * pageSize);
            List<Map<String, Object>> rows = normalize(jdbc.queryForList(
                "SELECT * FROM (" + baseSql + ") t" + filter
                    + " ORDER BY " + sortCol + " " + dir + ", keyword_id ASC LIMIT ? OFFSET ?",
                pageParams.toArray()));
            for (Map<String, Object> row : rows) {
                Map<String, Object> m = new LinkedHashMap<>(row);
                double cost = num(row.get("cost"));
                double sales = num(row.get("sales_7d"));
                double clicks = num(row.get("clicks"));
                double conv = num(row.get("conversions_7d"));
                m.put("acos", sales > 0 ? fmt(cost / sales) : null);
                m.put("cvr", clicks > 0 ? fmt(conv / clicks) : null);
                data.add(m);
            }
        } catch (Exception e) {
            return Ports.jsonObject("ok", false, "error", "query_failed",
                "message", e.getMessage() == null ? "QUERY_FAILED" : e.getMessage());
        }

        return Ports.jsonObject("ok", true,
            "source", "aec-biz-mysql:db_amazon_adv(rpt2_sp_keywords,last-" + days + "d)",
            "profileid", profileId, "days", days,
            "window", Ports.jsonObject("from", start, "to", java.time.LocalDate.now().toString()),
            "summary", summary,
            "bucket", bucket, "rows_total", totalRows, "page", page, "page_size", pageSize,
            "data", data,
            "note", "口径：可投放链路 = 关键词/广告组/活动均 enabled 的 SP 关键词；summary 为整店口径，不受 bucket/asin 过滤影响。"
                + "no_report 仅表示窗口内报表表无记录，不等于无曝光（可能是新词未起量或长期长尾），不得据此批量提价。"
                + "数据来自已落库报表，非 Ads API 实时值；只读。");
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
    /**
     * ads_get_bid_recommendations：基于 AEC 已落库的真实报表数据 + 通用广告调节规则推导建议价。
     * 全程只读、不实时外呼、不写回。缺数据的关键词标注 insufficient_data，绝不编造建议价。
     */
    public Object getBidRecommendations(Map<String, Object> args) {
        Long profileId = parseLong(args == null ? null : args.get("store_scope"));
        if (profileId == null) return Ports.jsonObject("ok", false, "error", "invalid_store_scope");
        String idsRaw = str(args == null ? null : args.get("keyword_ids"));
        if (idsRaw == null || idsRaw.isEmpty())
            return Ports.jsonObject("ok", false, "error", "keyword_ids_required",
                "hint", "传入 ads_list_entities(sp_keywords) 返回的真实 keywordId（逗号分隔）。");
        if (jdbc == null)
            return Ports.jsonObject("ok", false, "error", "datasource_unavailable",
                "reason", "未配置只读业务库连接，无法读取真实报表数据，拒绝返回猜测的建议价。");

        List<Object> results = new ArrayList<>();
        List<Object> unresolved = new ArrayList<>();
        int count = 0;
        for (String raw : idsRaw.split(",")) {
            if (count++ >= MAX_ROWS) break;
            String id = raw == null ? "" : raw.trim();
            if (id.isEmpty()) continue;
            Long keywordId;
            try { keywordId = Long.valueOf(id); }
            catch (NumberFormatException e) { unresolved.add(Ports.jsonObject("keyword_id", id, "status", "invalid_id")); continue; }

            // 归属校验：keywordId 必须真实存在于该 profile 的关键词表，防跨租户查询与造数据。
            List<Map<String, Object>> found;
            try {
                found = normalize(jdbc.queryForList(
                    "SELECT keywordid, keywordtext, matchtype, bid, state "
                        + "FROM db_amazon_adv.t_amz_adv_keywords WHERE profileid = ? AND keywordid = ? LIMIT 1",
                    profileId, keywordId));
            } catch (Exception e) {
                unresolved.add(Ports.jsonObject("keyword_id", id, "status", "lookup_failed",
                    "message", e.getMessage() == null ? "LOOKUP_FAILED" : e.getMessage()));
                continue;
            }
            if (found.isEmpty()) {
                unresolved.add(Ports.jsonObject("keyword_id", id, "status", "not_found_in_profile"));
                continue;
            }
            Map<String, Object> term = found.get(0);

            // 聚合最近 30 天真实报表：曝光/点击/花费来自 rpt2_sp_keywords，
            // 归因转化/销售来自 rpt2_sp_keywords_attributed（按 keywordId + bydate 关联）。
            double[] perf;
            try {
                perf = aggregateKeywordPerformance(profileId, keywordId);
            } catch (Exception e) {
                unresolved.add(Ports.jsonObject("keyword_id", id, "status", "performance_lookup_failed",
                    "message", e.getMessage() == null ? "PERF_LOOKUP_FAILED" : e.getMessage()));
                continue;
            }
            results.add(deriveBidAdvice(keywordId, term, perf));
        }
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql:db_amazon_adv(rpt2,last-30d)",
            "profileid", profileId, "resolved", results.size(), "unresolved", unresolved.size(),
            "data", results, "not_resolved", unresolved,
            "rules", BID_RULES,
            "note", "suggested_bid 由通用广告调节规则基于最近 30 天真实报表数据推导（非 Amazon 官方建议价、"
                + "无实时外呼），仅为建议、未写回任何出价。无真实数据的条目标注 insufficient_data；"
                + "真正执行须经 Seller Central 或 StoreWriteTools 的 prepare→confirm 写闸门。");
    }

    /** 通用广告调节规则说明（随响应返回，便于审计 agent 的推导依据）。 */
    private static final java.util.List<Object> BID_RULES = java.util.List.of(
        "1) 仅当窗口内确有报表记录且曝光=0、词在投(enabled) => 提价10%；窗口内完全无报表行的词一律 insufficient_data，不按无曝光提价；",
        "2) ACOS=cost/sales 偏高(>0.5) => 降价15%，压缩浪费；",
        "3) 有花费无归因转化(cost>0 且 conversions=0) => 降价20%，止损；",
        "4) 点击多但转化差(clicks>=20 且 CVR<2%) => 降价15%；",
        "5) 有曝光有转化且 ACOS 健康(<=0.5) => 维持当前出价；",
        "6) 无真实报表数据或出价缺失 => insufficient_data，不建议、不造数值。");

    /** 聚合一个关键词最近 30 天的真实表现，返回 [impressions, clicks, cost, conversions, sales, hasReport]。 */
    private double[] aggregateKeywordPerformance(Long profileId, Long keywordId) {
        String window = " AND bydate >= DATE_SUB(CURDATE(), INTERVAL 30 DAY)";
        List<Map<String, Object>> base = normalize(jdbc.queryForList(
            "SELECT COALESCE(SUM(impressions),0) AS imp, COALESCE(SUM(clicks),0) AS clk, "
                + "COALESCE(SUM(cost),0) AS cost, COUNT(*) AS days "
                + "FROM db_amazon_adv.t_amz_adv_rpt2_sp_keywords "
                + "WHERE profileid = ? AND keywordId = ?" + window,
            profileId, keywordId));
        List<Map<String, Object>> attr = normalize(jdbc.queryForList(
            "SELECT COALESCE(SUM(attributedConversions7d),0) AS conv, COALESCE(SUM(attributedSales7d),0) AS sales "
                + "FROM db_amazon_adv.t_amz_adv_rpt2_sp_keywords_attributed "
                + "WHERE keywordId = ?" + window,
            keywordId));
        double imp = base.isEmpty() ? 0 : num(base.get(0).get("imp"));
        double clk = base.isEmpty() ? 0 : num(base.get(0).get("clk"));
        double cost = base.isEmpty() ? 0 : num(base.get(0).get("cost"));
        double days = base.isEmpty() ? 0 : num(base.get(0).get("days"));
        double conv = attr.isEmpty() ? 0 : num(attr.get(0).get("conv"));
        double sales = attr.isEmpty() ? 0 : num(attr.get(0).get("sales"));
        return new double[]{imp, clk, cost, conv, sales, days};
    }

    /**
     * 纯函数：按通用规则从真实表现数据推导建议价。无副作用、可确定性测试。
     * perf = [impressions, clicks, cost, conversions, sales, reportDays]。
     */
    static Map<String, Object> deriveBidAdvice(Long keywordId, Map<String, Object> term, double[] perf) {
        double imp = perf[0], clk = perf[1], cost = perf[2], conv = perf[3], sales = perf[4], days = perf[5];
        Object currentRaw = term.get("bid");
        Double current = currentRaw == null ? null : num(currentRaw);
        String state = str(term.get("state"));
        double acos = sales > 0 ? cost / sales : -1;
        double cvr = clk > 0 ? conv / clk : 0;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keyword_id", keywordId);
        out.put("keyword_text", term.get("keywordtext"));
        out.put("match_type", term.get("matchtype"));
        out.put("state", state);
        out.put("current_bid", currentRaw);
        out.put("metrics", Ports.jsonObject(
            "window_days", 30, "report_days", (long) days,
            "impressions", (long) imp, "clicks", (long) clk,
            "cost", fmt(cost), "conversions_7d", (long) conv, "sales_7d", fmt(sales),
            "acos", acos < 0 ? null : fmt(acos), "cvr", fmt(cvr)));

        if (current == null || current <= 0 || days <= 0) {
            out.put("status", "insufficient_data");
            out.put("action", "none");
            out.put("suggested_bid", null);
            out.put("reason", "无真实出价或最近30天无报表数据，无法推导建议价；未造数值。");
            return out;
        }

        String action;
        double factor;
        String reason;
        if (imp <= 0 && "enabled".equalsIgnoreCase(state == null ? "" : state)) {
            action = "raise"; factor = 1.10;
            reason = "最近30天无曝光但词在投，提价10%争取曝光。";
        } else if (acos > 0.5) {
            action = "lower"; factor = 0.85;
            reason = "ACOS(" + fmt(acos) + ")偏高>0.5，降价15%压缩浪费。";
        } else if (cost > 0 && conv <= 0) {
            action = "lower"; factor = 0.80;
            reason = "有花费(" + fmt(cost) + ")但无归因转化，降价20%止损。";
        } else if (clk >= 20 && cvr < 0.02) {
            action = "lower"; factor = 0.85;
            reason = "点击(" + (long) clk + ")多但转化率(" + fmt(cvr) + ")<2%，降价15%。";
        } else if (conv > 0 && cost > 0 && acos >= 0 && acos <= 0.5) {
            action = "hold"; factor = 1.0;
            reason = "有转化且 ACOS(" + fmt(acos) + ")健康，维持当前出价。";
        } else {
            action = "hold"; factor = 1.0;
            reason = "真实数据不足以触发调价规则，维持当前出价。";
        }
        double suggested = Math.round(current * factor * 100.0) / 100.0;
        out.put("status", "derived");
        out.put("action", action);
        out.put("suggested_bid", fmt(suggested));
        out.put("reason", reason);
        return out;
    }

    private static double num(Object v) {
        if (v == null) return 0;
        try { return Double.parseDouble(String.valueOf(v)); }
        catch (NumberFormatException e) { return 0; }
    }

    /** 金额/比率统一格式化：去掉浮点尾噪，保留最多 4 位小数。 */
    private static String fmt(double v) {
        if (!Double.isFinite(v)) return null;
        return java.math.BigDecimal.valueOf(v).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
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

    private static int intArg(Object v, int def, int min, int max) {
        if (v == null) return def;
        try {
            int n = Integer.parseInt(String.valueOf(v).trim());
            return Math.max(min, Math.min(max, n));
        } catch (NumberFormatException e) { return def; }
    }

    private static Integer optInt(Object v) {
        if (v == null) return null;
        try { return Integer.valueOf(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { return null; }
    }
}
