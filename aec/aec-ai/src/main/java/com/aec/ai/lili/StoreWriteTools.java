package com.aec.ai.lili;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.jdbc.core.JdbcTemplate;

import com.aec.ai.lili.RuntimeTools.ExtraSkillTool;

/**
 * P4 写工具（经用户逐项放行）：把 7 个 AEC【真实广告写端点】接入 lili MCP，
 * 全部经统一 prepare→confirm 闸门保护，默认不执行任何写，仅在确认短语原样回传后执行。
 *
 * <p>安全设计（四道闸门，缺一不可）：
 * <ol>
 *   <li>注册闸门：所有工具 annotations.readOnlyHint=false + writeGated=true，
 *       RuntimeTools 仅在 writeGated 时放行，且标记 APPROVAL_REQUIRED；</li>
 *   <li>prepare 闸门：prepare 只做跨租户校验 + 生成一次性 plan/confirm_phrase，不写；</li>
 *   <li>跨租户闸门：prepare 用只读连接查 profile.advauthid→auth.groupid，
 *       必须等于服务端注入的 erpGroupId，否则拒绝（fail-closed）；</li>
 *   <li>confirm 闸门：confirm 必须原样回传 confirm_phrase，plan 一次性消费（防重放），
 *       TTL 30 分钟，且确认时再次校验 profile 归属。</li>
 * </ol>
 *
 * <p>口径声明：这 7 个工具是 AEC 真实端点，工具名为多宝鱼风格，但【不是多宝鱼标准工具】
 * （多宝鱼 107 工具无"建/改/删活动"原子写工具）。desc 已明确标注。绝不造数据、不改未放行端点。
 */
public final class StoreWriteTools {

    private static final long PLAN_TTL_MS = 30L * 60 * 1000;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 一次性写计划，confirm 后立即移除，防重放。业务 body 在 prepare 时冻结，confirm 不得替换。 */
    private static final class WritePlan {
        final String tool;
        final String profileid;
        final String campaignType;
        final String groupid;
        final String confirmPhrase;
        final Object frozenBody;
        final long createdAt;
        WritePlan(String tool, String profileid, String campaignType, String groupid,
                  String confirmPhrase, Object frozenBody) {
            this.tool = tool; this.profileid = profileid; this.campaignType = campaignType;
            this.groupid = groupid; this.confirmPhrase = confirmPhrase; this.frozenBody = frozenBody;
            this.createdAt = System.currentTimeMillis();
        }
        boolean expired() { return System.currentTimeMillis() - createdAt > PLAN_TTL_MS; }
    }

    private final ConcurrentHashMap<String, WritePlan> plans = new ConcurrentHashMap<>();

    private final JdbcTemplate jdbc;
    private final ErpReadOnlyTransport transport;
    private final String erpGroupId;

    public StoreWriteTools(JdbcTemplate jdbc, ErpReadOnlyTransport transport, String erpGroupId) {
        this.jdbc = jdbc;
        this.transport = transport;
        this.erpGroupId = erpGroupId == null ? "" : erpGroupId.trim();
    }

    // ---------------- 工具定义 ----------------

    private static final Map<String, Object> EMPTY_SCHEMA =
        Ports.jsonObject("type", "object", "properties", new LinkedHashMap<String, Object>());

    /** 写工具统一 schema：phase(prepare/confirm) + 业务参数 + 确认字段。 */
    private static Map<String, Object> writeSchema(Object... business) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("phase", Ports.jsonObject("type", "string",
            "description", "固定二选一：prepare（预览，不写）或 confirm（确认执行）。缺省 prepare。"));
        props.put("confirm_phrase", Ports.jsonObject("type", "string",
            "description", "仅 confirm 阶段必填：把 prepare 返回的 confirm_phrase 原样回传。"));
        for (int i = 0; i + 1 < business.length; i += 2)
            props.put((String) business[i], business[i + 1]);
        return Ports.jsonObject("type", "object", "properties", props);
    }

    private static Map<String, Object> strProp(String desc) {
        return Ports.jsonObject("type", "string", "description", desc);
    }

    public List<ExtraSkillTool> extraSkillTools() {
        List<ExtraSkillTool> out = new ArrayList<>();
        // 活动：建 / 改 / 删
        out.add(writeTool("ads_create_campaign",
            "AEC REAL write endpoint (NOT a Lili-standard tool): create Amazon SP/SB/SD ad campaigns. "
            + "TWO-PHASE: call phase=prepare with store_scope+campaign_type+changes_json to preview and get confirm_phrase; "
            + "then call phase=confirm with the SAME confirm_phrase to actually write. Irreversible.",
            writeSchema("store_scope", strProp("ads profile id (from ads_get_connection_status)."),
                "campaign_type", strProp("SP / SB / SD."),
                "changes_json", strProp("createCampaignList jsonstr: JSON string with campaignArray."))));
        out.add(writeTool("ads_update_campaign",
            "AEC REAL write endpoint (NOT a Lili-standard tool): update ad campaigns. "
            + "TWO-PHASE prepare→confirm; confirm requires prepare's confirm_phrase verbatim. Irreversible.",
            writeSchema("store_scope", strProp("ads profile id."),
                "campaign_type", strProp("SP / SB / SD."),
                "changes_json", strProp("updateCampaignList jsonstr: JSON string with campaignArray."))));
        out.add(writeTool("ads_delete_campaigns",
            "AEC REAL write endpoint (NOT a Lili-standard tool): delete/archive ad campaigns. "
            + "TWO-PHASE prepare→confirm; confirm requires prepare's confirm_phrase verbatim. IRREVERSIBLE.",
            writeSchema("store_scope", strProp("ads profile id."),
                "campaign_type", strProp("SP / SB / SD."),
                "campaign_ids", strProp("comma-separated campaign ids to delete."))));
        // 规则：预算 建/改、竞价 建/改
        out.add(writeTool("ads_create_budget_rule",
            "AEC REAL write endpoint (NOT a Lili-standard tool): create a budget rule. "
            + "TWO-PHASE prepare→confirm; confirm requires prepare's confirm_phrase verbatim.",
            writeSchema("store_scope", strProp("ads profile id."),
                "campaign_type", strProp("SP / SB / SD."),
                "rule_json", strProp("JSONObject body passed to amzCreateBudgetRules."))));
        out.add(writeTool("ads_update_budget_rule",
            "AEC REAL write endpoint (NOT a Lili-standard tool): update a budget rule. "
            + "TWO-PHASE prepare→confirm; confirm requires prepare's confirm_phrase verbatim.",
            writeSchema("store_scope", strProp("ads profile id."),
                "campaign_type", strProp("SP / SB / SD."),
                "rule_json", strProp("JSONObject body passed to amzUpdateBudgetRules."))));
        out.add(writeTool("ads_create_bidding_rule",
            "AEC REAL write endpoint (NOT a Lili-standard tool): create a bidding rule. "
            + "TWO-PHASE prepare→confirm; confirm requires prepare's confirm_phrase verbatim.",
            writeSchema("store_scope", strProp("ads profile id."),
                "campaign_type", strProp("SP / SB / SD."),
                "rule_json", strProp("JSONObject body passed to amzCreateBiddingRules."))));
        out.add(writeTool("ads_update_bidding_rule",
            "AEC REAL write endpoint (NOT a Lili-standard tool): update a bidding rule. "
            + "TWO-PHASE prepare→confirm; confirm requires prepare's confirm_phrase verbatim.",
            writeSchema("store_scope", strProp("ads profile id."),
                "campaign_type", strProp("SP / SB / SD."),
                "rule_json", strProp("JSONObject body passed to amzUpdateBiddingRules."))));
        // 关键词竞价调整：由大模型/skill 产出 keyword_id+新出价，服务端补全真实关键词行后走既有 updateKeywordList 端点。
        out.add(writeTool("ads_update_keywords",
            "AEC REAL write endpoint (NOT a Lili-standard tool): update existing Amazon keyword bids. "
            + "TWO-PHASE prepare→confirm; confirm requires prepare's plan_id and confirm_phrase verbatim. "
            + "Pass store_scope + campaign_type(SP/SB, default SP) + changes_json: JSON array of "
            + "[{\"keyword_id\":\"<real keywordId>\",\"bid\":\"0.45\"}] (max 50). Server loads each keyword row "
            + "from AEC DB, verifies it belongs to the profile, preserves campaign/adGroup/text/matchType/state, "
            + "and only changes bid. Prepare returns before/after preview; nothing is written until confirm.",
            writeSchema("store_scope", strProp("ads profile id."),
                "campaign_type", strProp("SP / SB (default SP)."),
                "changes_json", strProp("JSON array of {keyword_id|keywordId, bid|new_bid}; max 50 items."))));
        return out;
    }

    /** 写工具：annotations.readOnlyHint=false（经 writeGated=true 放行进 registry）。 */
    private ExtraSkillTool writeTool(String name, String desc, Map<String, Object> schema) {
        Map<String, Object> ann = Ports.jsonObject("readOnlyHint", false, "destructiveHint", true);
        return new ExtraSkillTool(new Ports.ToolDefinition(name, desc, schema, ann),
            (n, a) -> dispatch(n, a), true);
    }

    // ---------------- 分发闸门 ----------------

    private Object dispatch(String name, Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        String phase = str(a.get("phase"));
        if (phase == null || phase.isEmpty() || "prepare".equalsIgnoreCase(phase))
            return prepare(name, a);
        if ("confirm".equalsIgnoreCase(phase)) return confirm(name, a);
        return Ports.jsonObject("ok", false, "error", "invalid_phase",
            "hint", "phase must be 'prepare' or 'confirm'.");
    }

    /** prepare：跨租户校验 + 生成一次性 plan，绝不写。 */
    private Object prepare(String tool, Map<String, Object> a) {
        String profileid = str(a.get("store_scope"));
        String campaignType = normalizeType(a.get("campaign_type"));
        if (profileid == null || !profileid.matches("\\d+"))
            return Ports.jsonObject("ok", false, "error", "invalid_store_scope");

        String[] owner = resolveOwner(profileid);
        if (owner == null)
            return Ports.jsonObject("ok", false, "error", "profile_not_found",
                "hint", "profile 不存在或无广告授权归属，拒绝写。");
        if (!erpGroupId.isEmpty() && !erpGroupId.equals(owner[0]))
            return Ports.jsonObject("ok", false, "error", "cross_tenant_write_denied",
                "hint", "该 profile 不属于本店铺（groupid 不匹配），拒绝写。");

        // 业务参数在 prepare 时构建并冻结；confirm 阶段无法替换 payload（防"预览无害/执行破坏"替换攻击）。
        Object frozenBody;
        List<Object> keywordPreview = null;
        if ("ads_update_keywords".equals(tool)) {
            if (!"SP".equals(campaignType) && !"SB".equals(campaignType))
                return Ports.jsonObject("ok", false, "error", "unsupported_campaign_type",
                    "hint", "ads_update_keywords 仅支持 SP/SB 关键词。");
            Map<String, Object> built = buildKeywordBidChange(profileid, campaignType, a);
            if (built.containsKey("error"))
                return Ports.jsonObject("ok", false, "error", built.get("error"),
                    "message", built.get("message") == null ? "" : built.get("message"));
            frozenBody = built.get("body");
            keywordPreview = asList(built.get("preview_items"));
        } else {
            frozenBody = buildBody(tool, a);
        }
        if (frozenBody == null)
            return Ports.jsonObject("ok", false, "error", "missing_business_payload",
                "hint", "缺少本工具业务参数（changes_json / campaign_ids / rule_json），或 JSON 格式无效，拒绝生成写计划。");

        String planId = randomToken(12);
        String confirmPhrase = "CONFIRM-" + randomToken(16);
        WritePlan plan = new WritePlan(tool, profileid, campaignType, owner[0], confirmPhrase, frozenBody);
        plans.put(planId, plan);
        pruneExpired();

        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("tool", tool);
        preview.put("phase", "prepare");
        preview.put("profileid", profileid);
        preview.put("campaign_type", campaignType);
        preview.put("verified_groupid", owner[0]);
        preview.put("shopid", owner[1]);
        preview.put("endpoint", endpointOf(tool, profileid, campaignType));
        preview.put("will_write", true);
        if (keywordPreview != null) preview.put("keyword_changes", keywordPreview);
        return Ports.jsonObject("ok", true, "source", "aec-real-write-gate",
            "plan_id", planId, "confirm_phrase", confirmPhrase,
            "expires_in_seconds", PLAN_TTL_MS / 1000,
            "preview", preview,
            "note", "这是 AEC 真实广告写端点（非多宝鱼标准工具）。prepare 未执行任何写。核对预览后，"
                + "用 phase=confirm 并把 confirm_phrase 原样回传才会真正写入，不可逆。");
    }

    /** confirm：一次性 plan + 确认短语原样回传 + 再次跨租户校验，然后执行真实写。 */
    private Object confirm(String tool, Map<String, Object> a) {
        String planId = str(a.get("plan_id"));
        String phrase = str(a.get("confirm_phrase"));
        if (planId == null || phrase == null)
            return Ports.jsonObject("ok", false, "error", "confirm_requires_plan_and_phrase");

        WritePlan plan = plans.get(planId);
        if (plan == null)
            return Ports.jsonObject("ok", false, "error", "plan_not_found_or_consumed",
                "hint", "plan 不存在或已消费（防重放）。请重新 prepare。");
        if (!plan.tool.equals(tool))
            return Ports.jsonObject("ok", false, "error", "plan_tool_mismatch");
        if (plan.expired()) {
            plans.remove(planId);
            return Ports.jsonObject("ok", false, "error", "plan_expired");
        }
        // 确认短语必须逐字符相等（原样回传）。
        if (!plan.confirmPhrase.equals(phrase))
            return Ports.jsonObject("ok", false, "error", "confirm_phrase_mismatch",
                "hint", "确认短语不匹配，拒绝写。请原样回传 prepare 返回的 confirm_phrase。");

        // 再次跨租户校验（confirm 时 profile 归属可能已变，fail-closed）。
        String[] owner = resolveOwner(plan.profileid);
        if (owner == null || (!erpGroupId.isEmpty() && !erpGroupId.equals(owner[0]))) {
            plans.remove(planId);
            return Ports.jsonObject("ok", false, "error", "cross_tenant_write_denied_at_confirm");
        }

        // 一次性消费：先移除再执行，任何执行异常都不允许重放。
        plans.remove(planId);

        // 使用 prepare 时冻结的 body；confirm 阶段传入的任何业务参数一律忽略，杜绝 payload 替换。
        Object body = plan.frozenBody;

        try {
            Object result = transport.callWrite(endpointOf(tool, plan.profileid, plan.campaignType), body);
            // 后端业务失败（Amazon 拒绝/参数错误）时 callWrite 返回 {ok:false,error,message}，不能当成功回给调用方。
            if (result instanceof Map && Boolean.FALSE.equals(((Map<?, ?>) result).get("ok"))) {
                Map<?, ?> rm = (Map<?, ?>) result;
                Object msg = rm.get("message") != null ? rm.get("message") : rm.get("error");
                return Ports.jsonObject("ok", false, "error", "write_failed",
                    "tool", tool, "plan_id", planId,
                    "message", msg == null ? "BACKEND_REJECTED" : String.valueOf(msg),
                    "result", result);
            }
            return Ports.jsonObject("ok", true, "source", "aec-real-write-gate",
                "executed", true, "tool", tool, "plan_id", planId,
                "verified_groupid", plan.groupid, "result", result);
        } catch (Exception e) {
            return Ports.jsonObject("ok", false, "error", "write_failed",
                "tool", tool, "plan_id", planId,
                "message", e.getMessage() == null ? "WRITE_FAILED" : e.getMessage());
        }
    }

    /** 跨租户校验：profile.advauthid → auth.groupid/shopid。只读账号查真实表。 */
    private String[] resolveOwner(String profileid) {
        if (jdbc == null) return null;
        try {
            String sql = "SELECT a.groupid AS groupid, a.shopid AS shopid "
                + "FROM db_amazon_adv.t_amz_adv_profile p "
                + "LEFT JOIN db_amazon_adv.t_amz_adv_auth a ON a.id = p.advauthId "
                + "WHERE p.id = ? LIMIT 1";
            List<Map<String, Object>> rows = jdbc.queryForList(sql, new java.math.BigInteger(profileid));
            if (rows == null || rows.isEmpty()) return null;
            Object g = rows.get(0).get("groupid");
            Object s = rows.get(0).get("shopid");
            if (g == null) return null;
            return new String[]{ String.valueOf(g), s == null ? "" : String.valueOf(s) };
        } catch (Exception e) {
            return null; // fail-closed
        }
    }

    // ---------------- 端点与参数 ----------------

    private String endpointOf(String tool, String profileid, String campaignType) {
        switch (tool) {
            case "ads_create_campaign":   return "/amazonadv/api/v1/advCampaignManager/createCampaignList";
            case "ads_update_campaign":   return "/amazonadv/api/v1/advCampaignManager/updateCampaignList";
            case "ads_delete_campaigns":  return "/amazonadv/api/v1/advCampaignManager/deleteCampaigns/" + profileid + "/" + campaignType;
            case "ads_create_budget_rule":return "/amazonadv/api/v1/campaign/budgetRules/amzCreateBudgetRules/" + profileid + "/" + campaignType;
            case "ads_update_budget_rule":return "/amazonadv/api/v1/campaign/budgetRules/amzUpdateBudgetRules/" + profileid + "/" + campaignType;
            case "ads_create_bidding_rule":return "/amazonadv/api/v1/campaign/biddingRules/amzCreateBudgetRules/" + profileid + "/" + campaignType;
            case "ads_update_bidding_rule":return "/amazonadv/api/v1/campaign/biddingRules/amzUpdateBudgetRules/" + profileid + "/" + campaignType;
            case "ads_update_keywords":  return "/amazonadv/api/v1/advKeywordManager/updateKeywordList/" + profileid + "/" + campaignType;
            default: return null;
        }
    }

    /** 构造写请求体：活动建/改走 jsonstr(Map)，删除走 ids(List)，规则走 JSONObject(Map)。 */
    private Object buildBody(String tool, Map<String, Object> a) {
        if ("ads_create_campaign".equals(tool) || "ads_update_campaign".equals(tool)) {
            String jsonstr = str(a.get("changes_json"));
            if (jsonstr == null || jsonstr.isEmpty()) return null;
            return Ports.jsonObject("jsonstr", jsonstr);
        }
        if ("ads_delete_campaigns".equals(tool)) {
            String ids = str(a.get("campaign_ids"));
            if (ids == null || ids.isEmpty()) return null;
            List<String> list = new ArrayList<>();
            for (String p : ids.split(",")) if (!p.trim().isEmpty()) list.add(p.trim());
            return list.isEmpty() ? null : list;
        }
        if ("ads_create_budget_rule".equals(tool) || "ads_update_budget_rule".equals(tool)
            || "ads_create_bidding_rule".equals(tool) || "ads_update_bidding_rule".equals(tool)) {
            String rule = str(a.get("rule_json"));
            if (rule == null || rule.isEmpty()) return null;
            try {
                return JsonSupport.parseObject(rule);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    /**
     * 构造关键词竞价更新载荷（prepare 冻结用）：
     * 校验 keyword_id 真实属于该 profile，补全 campaignId/adGroupId/keywordText/matchType/state，
     * 仅替换 bid；任何一条不存在即整体拒绝，不生成写计划。
     */
    private Map<String, Object> buildKeywordBidChange(String profileid, String campaignType, Map<String, Object> a) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (jdbc == null) { out.put("error", "datasource_unavailable"); out.put("message", "缺少只读业务库连接，无法校验关键词归属。"); return out; }
        String raw = str(a.get("changes_json"));
        if (raw == null || raw.isEmpty()) { out.put("error", "missing_business_payload"); out.put("message", "缺少 changes_json。"); return out; }
        List<Object> items;
        try { items = JsonSupport.parseArray(raw); }
        catch (Exception e) { out.put("error", "invalid_changes_json"); out.put("message", "changes_json 须为 JSON 数组。"); return out; }
        if (items == null || items.isEmpty()) { out.put("error", "empty_changes_json"); out.put("message", "changes_json 不能为空。"); return out; }
        if (items.size() > 50) { out.put("error", "too_many_changes"); out.put("message", "单次最多 50 条关键词竞价调整。"); return out; }

        String table = "SB".equalsIgnoreCase(campaignType)
            ? "db_amazon_adv.t_amz_adv_keywords_hsa" : "db_amazon_adv.t_amz_adv_keywords";
        List<Object> payloadKeywords = new ArrayList<>();
        List<Object> previewItems = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();

        for (Object o : items) {
            Map<String, Object> item = JsonSupport.obj(o);
            if (item == null) { out.put("error", "invalid_changes_json"); out.put("message", "changes_json 每条须为对象。"); return out; }
            String kid = str(item.get("keyword_id"));
            if (kid == null || kid.isEmpty()) kid = str(item.get("keywordId"));
            String bidRaw = str(item.get("bid"));
            if (bidRaw == null || bidRaw.isEmpty()) bidRaw = str(item.get("new_bid"));
            if (kid == null || !kid.matches("\\d+")) {
                out.put("error", "invalid_keyword_id"); out.put("message", "keyword_id 必填且必须为真实关键词 ID。"); return out;
            }
            if (!seen.add(kid)) { out.put("error", "duplicate_keyword_id"); out.put("message", "changes_json 中 keyword_id 重复: " + kid); return out; }
            if (bidRaw == null || bidRaw.isEmpty()) {
                out.put("error", "missing_bid"); out.put("message", "keyword_id=" + kid + " 缺少 bid。"); return out;
            }
            java.math.BigDecimal bid;
            try {
                bid = new java.math.BigDecimal(bidRaw).setScale(2, java.math.RoundingMode.HALF_UP);
            } catch (Exception e) {
                out.put("error", "invalid_bid"); out.put("message", "keyword_id=" + kid + " 的 bid 非法: " + bidRaw); return out;
            }
            if (bid.compareTo(java.math.BigDecimal.ZERO) <= 0 || bid.compareTo(new java.math.BigDecimal("10000")) > 0) {
                out.put("error", "invalid_bid"); out.put("message", "keyword_id=" + kid + " 的 bid 必须大于0且不超过10000。"); return out;
            }

            List<Map<String, Object>> rows;
            try {
                rows = jdbc.queryForList(
                    "SELECT keywordId AS keywordid, campaignId AS campaignid, adGroupId AS adgroupid, "
                        + "keywordText AS keywordtext, matchType AS matchtype, bid AS oldbid, state AS state "
                        + "FROM " + table + " WHERE profileid = ? AND keywordId = ? LIMIT 1",
                    new java.math.BigInteger(profileid), new java.math.BigInteger(kid));
            } catch (Exception e) {
                out.put("error", "keyword_lookup_failed");
                out.put("message", e.getMessage() == null ? "KEYWORD_LOOKUP_FAILED" : e.getMessage());
                return out;
            }
            if (rows == null || rows.isEmpty()) {
                out.put("error", "keyword_not_found_in_profile");
                out.put("message", "keyword_id=" + kid + " 不属于该店铺 profile，拒绝写。");
                return out;
            }
            Map<String, Object> row = rows.get(0);
            Map<String, Object> kw = new LinkedHashMap<>();
            kw.put("campaignid", String.valueOf(row.get("campaignid")));
            kw.put("adgroupid", String.valueOf(row.get("adgroupid")));
            kw.put("keywordtext", row.get("keywordtext") == null ? "" : String.valueOf(row.get("keywordtext")));
            kw.put("matchtype", row.get("matchtype") == null ? "" : String.valueOf(row.get("matchtype")));
            kw.put("keywordid", kid);
            kw.put("state", row.get("state") == null ? "enabled" : String.valueOf(row.get("state")));
            kw.put("bid", bid.toPlainString());
            payloadKeywords.add(kw);

            Map<String, Object> prev = new LinkedHashMap<>();
            prev.put("keyword_id", kid);
            prev.put("keyword_text", row.get("keywordtext"));
            prev.put("match_type", row.get("matchtype"));
            prev.put("before_bid", row.get("oldbid") == null ? null : String.valueOf(row.get("oldbid")));
            prev.put("after_bid", bid.toPlainString());
            prev.put("status", "validated");
            previewItems.add(prev);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("keywords", payloadKeywords);
        Map<String, Object> wrap = new LinkedHashMap<>();
        wrap.put("jsonstr", JsonSupport.stringify(payload));
        out.put("body", wrap);
        out.put("preview_items", previewItems);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object v) {
        return v instanceof List ? (List<Object>) v : null;
    }

    private void pruneExpired() {
        for (Map.Entry<String, WritePlan> e : plans.entrySet())
            if (e.getValue().expired()) plans.remove(e.getKey());
    }

    // ---------------- 工具方法 ----------------

    private static String normalizeType(Object v) {
        String s = v == null ? "SP" : String.valueOf(v).trim().toUpperCase(java.util.Locale.ROOT);
        if (s.isEmpty()) return "SP";
        return s;
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v).trim();
    }

    private static String randomToken(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
