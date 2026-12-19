package com.aec.ai.lili;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.aec.ai.lili.Ports.McpTransport;
import com.aec.ai.lili.Ports.ToolNotDispatchedException;

/**
 * ERP 只读数据 transport（AEC 迁移补齐）。
 *
 * <p>把现有 ERP 的只读查询 API 暴露为 MCP 工具：内部用调度账号(默认 1/1)登录本机网关拿
 * jsessionid，缓存 30 分钟，再带登录态调用 /amazon 与 /amazonadv 的现成查询端点。
 * 只读取、不写库、不改 ERP 业务逻辑与数据契约；返回值只取 Result.data，统一传输层，
 * 不把 userinfo/session 等凭证字段透传给工具结果。
 *
 * <p>可被 RuntimeTools 作为 {@link com.aec.ai.lili.RuntimeTools.ProviderId#ERP}
 * provider 挂载，工具名带 erp__ 前缀。所有工具 annotations.readOnlyHint=true。
 */
public final class ErpReadOnlyTransport implements McpTransport {

    private static final long TOKEN_TTL_MS = 30L * 60 * 1000;
    private static final int MAX_ROWS = 50;

    private final String gateway;
    private final String account;
    private final String password;
    private final HttpClient http;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<String> token = new AtomicReference<>("");
    private volatile long tokenExpireAt = 0;

    public ErpReadOnlyTransport(String gateway, String account, String password) {
        this.gateway = trimTrailingSlash(gateway == null || gateway.isEmpty() ? "http://127.0.0.1:8080" : gateway);
        this.account = account == null || account.isEmpty() ? "1" : account;
        this.password = password == null || password.isEmpty() ? "1" : password;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    private static String trimTrailingSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    /**
     * 广告活动类型归一化：ERP service 按大写 SP/SD/SB/ALL 判断，默认 SP。
     * 包级可见便于确定性单测（修复小写 sp 导致汇总/关键词返回空的历史 bug）。
     */
    static String normalizeCampaignType(Object value) {
        String s = value == null ? "SP" : String.valueOf(value).trim();
        if (s.isEmpty()) return "SP";
        // ERP 大小写约定不一致：SP/SD/SB 判断用大写，而 "all" 判断用小写。
        // 实测：sp->空、SP->有数据；ALL->空、all->有数据。故 all 特判小写，其余转大写。
        if ("all".equalsIgnoreCase(s)) return "all";
        return s.toUpperCase(java.util.Locale.ROOT);
    }

    /** 工具注册清单：全部 readOnlyHint=true。 */
    @Override
    public List<Map<String, Object>> listTools() {
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(tool("ads_profiles",
            "列出店铺的广告授权站点（profile）。返回每个 profile 的 id/countrycode/marketplaceid/currencycode；id 即其他广告工具所需的 profileid。需要 groupid。只读。",
            new String[]{"groupid"}));
        tools.add(tool("ads_campaign_summary",
            "读取亚马逊广告活动汇总指标（曝光/点击/花费/订单/销售额/ACOS）。必填 groupid、profileid(由 ads_profiles 的 id 获得)、fromDate、endDate(YYYY-MM-DD)；campaignType(sp/sb/sd) 可选。只读，不改动广告。",
            new String[]{"groupid", "profileid", "fromDate", "endDate"}, "campaignType"));
        tools.add(tool("ads_campaign_list",
            "读取广告活动列表（分页：current 第几页默认1，size 每页条数默认50最大200）。必填 groupid、profileid、fromDate、endDate；campaignType、name、current、size 可选。只读。",
            new String[]{"groupid", "profileid", "fromDate", "endDate"}, "campaignType", "name", "current", "size"));
        tools.add(tool("ads_adgroup_summary",
            "读取广告组汇总指标。必填 groupid、profileid、fromDate、endDate；campaignType 可选。只读。",
            new String[]{"groupid", "profileid", "fromDate", "endDate"}, "campaignType"));
        tools.add(tool("ads_keyword_list",
            "读取 SP 关键词列表与表现（分页：current 第几页默认1，size 每页条数默认50最大200，返回 total/totalPages 可翻页）。必填 groupid、profileid、fromDate、endDate；campaignType、name、current、size 可选。10 万级全量关键词不要逐页扫，按表现筛选全量候选优先用 MCP 工具 ads_keyword_performance。只读。",
            new String[]{"groupid", "profileid", "fromDate", "endDate"}, "campaignType", "name", "current", "size"));
        tools.add(tool("product_list",
            "读取 ERP 商品资料清单（SKU/ASIN/标题/站点）。需要 groupid；marketplaceid、search、current、size 可选。只读。",
            new String[]{"groupid"}, "marketplaceid", "search", "current", "size"));
        tools.add(tool("product_local_list",
            "读取本地产品主档清单（ERP material 主档，SKU 即 ASIN）。这是淡旺季生成的产品主数据源。search(名称/SKU)、current、size、sort、order 可选，mtype 默认 product。只读，不改动主档。",
            new String[]{}, "search", "current", "size", "sort", "order", "mtype"));
        tools.add(tool("product_local_detail",
            "读取单个本地产品主档全字段（含 workbookDetail 工作簿/淡旺季镜像）。必填 id（本地产品ID，可由 product_local_list 的 id 获得）；也可传 sku 按 SKU 查。只读。",
            new String[]{}, "id", "sku"));
        tools.add(tool("product_pageviews",
            "读取商品 7 日访问量与转化率（sessions/unitSessionPercentage）。需要 groupid、marketplaceid；search、日期可选。只读。",
            new String[]{"groupid", "marketplaceid"}, "search", "startDate", "endDate", "current", "size"));
        tools.add(tool("product_inventory",
            "读取单个 SKU 的 FBA 库存与补货建议（来自已落库的库存表 AmzInventoryPlanning/FBAInventory，不实时调 Amazon API）。需要 groupid、marketplaceid、sku；只读。",
            new String[]{"groupid", "marketplaceid", "sku"}));
        tools.add(tool("product_price_history",
            "读取商品调价历史（已落库的改价记录：price/shipprice/oldprice/lowestprice/refprice）。需要 pid（商品ID，可由 product_list 的 id 获得）；byday 可选（起始日期）。只读。",
            new String[]{"pid"}, "byday"));
        tools.add(tool("inventory_warehouse",
            "读取 FBA 仓库库存分页（已落库：可售/预留/在途/不可售等）。需要 groupid、marketplaceid；search、current、size 可选。只读。",
            new String[]{"groupid", "marketplaceid"}, "search", "current", "size"));
        tools.add(tool("inventory_fba_daily",
            "读取 FBA 库存按日明细（已落库历史表）。需要 groupid、fromdate、enddate；sku、warehouse、current、size 可选。只读。",
            new String[]{"groupid", "fromdate", "enddate"}, "sku", "warehouse", "current", "size"));
        tools.add(tool("sales_summary",
            "读取销售报表（按日/周/月汇总，已落库）。需要 groupid、fromdatestr、enddatestr；summaryType(day/week/month)、sku、marketplace 可选。只读。",
            new String[]{"groupid", "fromdatestr", "enddatestr"}, "summaryType", "sku", "marketplace"));
        tools.add(tool("settlement_profit",
            "读取商品利润总览（销售额/退款/FBA费/佣金/广告费/利润/利润率，已落库结算表）。需要 groupid、fromDate、endDate；marketplaceid、currency 可选。只读。",
            new String[]{"groupid", "fromDate", "endDate"}, "marketplaceid", "currency"));
        tools.add(tool("fee_summary_by_type",
            "读取交易费用按类型汇总（已落库交易报告表）。需要 groupid、marketplaceid、startDate、endDate。只读。",
            new String[]{"groupid", "marketplaceid", "startDate", "endDate"}));
        tools.add(tool("ads_cost_by_month",
            "读取广告费用按月汇总（已落库广告报表）。需要 groupid、profileid、begin、end（均为 YYYY-MM-DD 完整日期）；currency 可选。只读。",
            new String[]{"groupid", "profileid", "begin", "end"}, "currency"));
        tools.add(tool("ads_product_report",
            "读取广告产品(SKU/ASIN)报表分页（已落库）。需要 groupid、profileid、fromDate、endDate；campaignType、current、size 可选。只读。",
            new String[]{"groupid", "profileid", "fromDate", "endDate"}, "campaignType", "current", "size"));
        tools.add(tool("product_rank_history",
            "读取商品 BSR 排名历史（已落库）。需要 id（商品ID）。只读。",
            new String[]{"id"}));
        // P1 经营标签/淡旺季只读工具：来自 /api/v1/strategy 现成查询端点，不写库、不改标签/权重。
        tools.add(tool("strategy_tags",
            "读取商品四项经营标签（A生命周期/B库存健康/C经营策略/F经营目标，含来源人工/系统/AI、locked）。本地产品(SKU即ASIN)用 asin 查询，子SKU(msku)用 sku 查询；marketplaceid、dimension 可选，limit 可选(默认500)。只读，不改动标签。",
            new String[]{}, "sku", "asin", "marketplaceid", "dimension", "limit"));
        tools.add(tool("strategy_weights",
            "读取全站季节权重（淡旺季，10-100分）。无必填参数。只读，不改动权重。",
            new String[]{}));
        tools.add(tool("strategy_weight",
            "读取单个商品季节权重（淡旺季各月分数）。必填 sku；marketplaceid 可选。只读。",
            new String[]{"sku"}, "marketplaceid"));
        tools.add(tool("strategy_forecasts",
            "读取需求预测（7/30/60/90多窗口、三级置信度 HIGH/MEDIUM/LOW/NEEDS_DATA，高置信度优先）。sku/confidence/marketplaceid 可选，limit 可选(默认200)。marketplaceid 如 US=ATVPDKIKX0DER。只读。",
            new String[]{}, "sku", "confidence", "marketplaceid", "limit"));
        tools.add(tool("strategy_health",
            "读取库存健康五档（马上断货/不足/合适/冗余/严重积压，风险优先，NEEDS_DATA 排最后）。sku/status/riskLevel/marketplaceid 可选，limit 可选(默认200)。marketplaceid 如 US=ATVPDKIKX0DER。只读。",
            new String[]{}, "sku", "status", "riskLevel", "marketplaceid", "limit"));
        tools.add(tool("profit_fact_list",
            "读取销售利润列表（按 asin/sku/msku/shop 聚合销售额/费用/利润等，来自已落库利润事实层）。必填 groupid(来自 meta_list_stores，整串原样传)、begin、end(YYYY-MM-DD)；dim 默认 asin、search(ASIN/SKU 过滤)、marketplaceid、page、pageSize(<=200) 可选。只读。",
            new String[]{"groupid", "begin", "end"}, "dim", "search", "marketplaceid", "page", "pageSize"));
        return tools;
    }

    private Map<String, Object> tool(String name, String description, String[] required, String... optional) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        for (String r : required) props.putObject(r).put("type", "string");
        for (String o : optional) props.putObject(o).put("type", "string");
        ArrayNode req = schema.putArray("required");
        for (String r : required) req.add(r);
        Map<String, Object> annotations = new LinkedHashMap<>();
        annotations.put("readOnlyHint", true);
        annotations.put("destructiveHint", false);
        annotations.put("idempotentHint", true);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", description);
        m.put("inputSchema", mapper.convertValue(schema, Map.class));
        m.put("annotations", annotations);
        return m;
    }

    @Override
    public Object callTool(String name, Map<String, Object> args, Map<String, Object> schema) {
        if (args == null) args = new LinkedHashMap<>();
        try {
            String sid = ensureToken();
            switch (name) {
                case "ads_profiles":
                    return get(sid, "/amazonadv/api/v1/advReport/getProfileIdByGroup",
                        "advgroupid=" + enc(args.get("groupid")));
                case "ads_campaign_summary":
                    return post(sid, "/amazonadv/api/v1/advCampaignManager/getSumCampaign", adsQuery(args));
                case "ads_campaign_list":
                    return post(sid, "/amazonadv/api/v1/advCampaignManager/getCampaignList", adsQuery(args));
                case "ads_adgroup_summary":
                    return post(sid, "/amazonadv/api/v1/advAdgroupManager/getSumAdGroup", adsQuery(args));
                case "ads_keyword_list":
                    return post(sid, "/amazonadv/api/v1/advKeywordManager/getKeywordList", adsQuery(args));
                case "product_list": {
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "groupid", args.get("groupid"));
                    put(body, "marketplaceid", args.get("marketplaceid"));
                    put(body, "search", args.get("search"));
                    body.put("current", clampInt(args.get("current"), 1, 1, 10000));
                    body.put("size", clampInt(args.get("size"), MAX_ROWS, 1, MAX_ROWS));
                    return post(sid, "/amazon/api/v1/report/product/productInfo/productList", body);
                }
                case "product_local_list": {
                    // 读本地产品主档（ERP material），SKU 即 ASIN。调度账号登录态自带租户 companyid。
                    // MAX_ROWS 放宽到 200，供 AI 批量读取产品；仍只读、只取 Result.data。
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "mtype", args.getOrDefault("mtype", "product"));
                    put(body, "search", args.get("search"));
                    put(body, "sort", args.get("sort"));
                    put(body, "order", args.get("order"));
                    body.put("current", clampInt(args.get("current"), 1, 1, 10000));
                    body.put("size", clampInt(args.get("size"), 200, 1, 500));
                    return post(sid, "/erp/api/v1/material/list", body);
                }
                case "product_local_detail": {
                    // 优先按 id 读详情端点；仅给 sku 时先用 list 按 SKU 精确检索拿 id。
                    String id = args.get("id") == null ? null : String.valueOf(args.get("id"));
                    String sku = args.get("sku") == null ? null : String.valueOf(args.get("sku"));
                    if (id == null || id.isEmpty()) {
                        if (sku == null || sku.isEmpty())
                            throw new ToolNotDispatchedException("ERP_READ_FAILED");
                        ObjectNode q = mapper.createObjectNode();
                        q.put("mtype", "product"); q.put("search", sku);
                        q.put("current", 1); q.put("size", 10);
                        Map<String, Object> page = post(sid, "/erp/api/v1/material/list", q);
                        Object rec = firstRecord(page);
                        if (rec == null) throw new ToolNotDispatchedException("ERP_READ_FAILED");
                        id = String.valueOf(JsonSupport.obj(rec).get("id"));
                    }
                    return get(sid, "/erp/api/v1/material/getMaterialInfo", "id=" + enc(id));
                }
                case "product_pageviews": {
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "groupid", args.get("groupid"));
                    put(body, "marketplaceid", args.get("marketplaceid"));
                    put(body, "search", args.get("search"));
                    put(body, "startDate", args.get("startDate"));
                    put(body, "endDate", args.get("endDate"));
                    body.put("current", clampInt(args.get("current"), 1, 1, 10000));
                    body.put("size", clampInt(args.get("size"), MAX_ROWS, 1, MAX_ROWS));
                    return post(sid, "/amazon/api/v1/report/product/amzProductPageviews/getPageViewsList", body);
                }
                case "product_inventory":
                    // 改为读已落库库存表（AmzInventoryPlanning/FBAInventory），不再实时调 Amazon SP-API。
                    return get(sid, "/amazon/api/v0/inventry/findFBA",
                        "groupid=" + enc(args.get("groupid")) + "&marketplaceid=" + enc(args.get("marketplaceid"))
                            + "&sku=" + enc(args.get("sku")));
                case "product_price_history":
                    return get(sid, "/amazon/api/v1/product/priceRecord/getPriceRecord",
                        "pid=" + enc(args.get("pid")) + "&byday=" + enc(args.get("byday")));
                case "inventory_warehouse": {
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "groupid", args.get("groupid"));
                    put(body, "marketplaceid", args.get("marketplaceid"));
                    put(body, "search", args.get("search"));
                    body.put("current", clampInt(args.get("current"), 1, 1, 10000));
                    body.put("size", clampInt(args.get("size"), MAX_ROWS, 1, MAX_ROWS));
                    return post(sid, "/amazon/api/v1/inventoryRpt/getWarehouse", body);
                }
                case "inventory_fba_daily": {
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "groupid", args.get("groupid"));
                    put(body, "sku", args.get("sku"));
                    put(body, "warehouse", args.get("warehouse"));
                    put(body, "fromdate", args.get("fromdate"));
                    put(body, "enddate", args.get("enddate"));
                    body.put("current", clampInt(args.get("current"), 1, 1, 10000));
                    body.put("size", clampInt(args.get("size"), MAX_ROWS, 1, MAX_ROWS));
                    return post(sid, "/amazon/api/v1/inventoryRpt/getFBAInvDayDetail", body);
                }
                case "sales_summary": {
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "groupid", args.get("groupid"));
                    put(body, "fromdatestr", args.get("fromdatestr"));
                    put(body, "enddatestr", args.get("enddatestr"));
                    put(body, "summaryType", args.getOrDefault("summaryType", "day"));
                    put(body, "sku", args.get("sku"));
                    put(body, "marketplace", args.get("marketplace"));
                    body.put("current", clampInt(args.get("current"), 1, 1, 10000));
                    body.put("size", clampInt(args.get("size"), MAX_ROWS, 1, MAX_ROWS));
                    return post(sid, "/amazon/api/v1/salessum/getOrderData", body);
                }
                case "settlement_profit": {
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "groupid", args.get("groupid"));
                    put(body, "marketplaceid", args.get("marketplaceid"));
                    put(body, "fromDate", args.get("fromDate"));
                    put(body, "endDate", args.get("endDate"));
                    put(body, "currency", args.get("currency"));
                    return post(sid, "/amazon/api/v1/settlement/getSettlementOverAll", body);
                }
                case "fee_summary_by_type": {
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "groupid", args.get("groupid"));
                    put(body, "marketplaceid", args.get("marketplaceid"));
                    put(body, "startDate", args.get("startDate"));
                    put(body, "endDate", args.get("endDate"));
                    return post(sid, "/amazon/api/v1/fin/transactionReport/getFeeSummaryByType", body);
                }
                case "ads_cost_by_month": {
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "groupid", args.get("groupid"));
                    put(body, "profileid", args.get("profileid"));
                    put(body, "begin", args.get("begin"));
                    put(body, "end", args.get("end"));
                    put(body, "currency", args.get("currency"));
                    return post(sid, "/amazonadv/api/v1/advReport/getCostGroupByMonth", body);
                }
                case "ads_product_report":
                    return post(sid, "/amazonadv/api/v1/advProductAdsManager/getProductAdList", adsQuery(args));
                case "product_rank_history":
                    return get(sid, "/amazon/api/v1/report/product/productRank/rank",
                        "id=" + enc(args.get("id")));
                // P1 经营标签/淡旺季：GET /api/v1/strategy/*，返回 Result.data，只读不写。
                case "strategy_tags":
                    return get(sid, "/amazon/api/v1/strategy/tags",
                        "sku=" + enc(args.get("sku")) + "&asin=" + enc(args.get("asin"))
                            + "&marketplaceid=" + enc(args.get("marketplaceid"))
                            + "&dimension=" + enc(args.get("dimension"))
                            + "&limit=" + clampInt(args.get("limit"), 500, 1, 5000));
                case "strategy_weights":
                    return get(sid, "/amazon/api/v1/strategy/weights", "");
                case "strategy_weight":
                    return get(sid, "/amazon/api/v1/strategy/weight",
                        "sku=" + enc(args.get("sku")) + "&marketplaceid=" + enc(args.get("marketplaceid")));
                case "strategy_forecasts":
                    return get(sid, "/amazon/api/v1/strategy/forecasts",
                        "sku=" + enc(args.get("sku")) + "&confidence=" + enc(args.get("confidence"))
                            + "&marketplaceid=" + enc(args.get("marketplaceid"))
                            + "&limit=" + clampInt(args.get("limit"), 200, 1, 5000));
                case "strategy_health":
                    return get(sid, "/amazon/api/v1/strategy/health",
                        "sku=" + enc(args.get("sku")) + "&status=" + enc(args.get("status"))
                            + "&riskLevel=" + enc(args.get("riskLevel"))
                            + "&marketplaceid=" + enc(args.get("marketplaceid"))
                            + "&limit=" + clampInt(args.get("limit"), 200, 1, 5000));
                case "profit_fact_list": {
                    ObjectNode body = mapper.createObjectNode();
                    put(body, "dim", args.getOrDefault("dim", "asin"));
                    put(body, "begin", args.get("begin"));
                    put(body, "end", args.get("end"));
                    put(body, "search", args.get("search"));
                    put(body, "marketplaceId", args.get("marketplaceid"));
                    put(body, "groupId", args.get("groupid"));
                    body.put("page", clampInt(args.get("page"), 1, 1, 10000));
                    body.put("pageSize", clampInt(args.get("pageSize"), 50, 1, 200));
                    return post(sid, "/amazon/api/v1/profit/fact/list", body);
                }
                default:
                    throw new ToolNotDispatchedException("RUNTIME_TOOL_UNAVAILABLE_OR_FORBIDDEN");
            }
        } catch (ToolNotDispatchedException e) {
            throw e;
        } catch (Exception e) {
            throw new ToolNotDispatchedException("ERP_READ_FAILED");
        }
    }

    /** 包级可见便于单测：分页字段必须是 ERP BasePageQuery 的 currentpage/pagesize（不是 current/size）。 */
    ObjectNode adsQuery(Map<String, Object> args) {
        ObjectNode body = mapper.createObjectNode();
        put(body, "groupid", args.get("groupid"));
        put(body, "profileid", args.get("profileid"));
        // 修复：ERP 的 getSumCampaigns/getKeywordList 按大写 SP/SD/SB/ALL 判断，
        // 传小写 sp 会导致汇总指标和关键词系统性返回空。统一转大写。
        put(body, "campaignType", normalizeCampaignType(args.get("campaignType")));
        put(body, "fromDate", args.get("fromDate"));
        put(body, "endDate", args.get("endDate"));
        put(body, "name", args.get("name"));
        // 修复：ERP 广告查询 DTO QueryForList/BasePageQuery 的分页字段是 currentpage/pagesize，
        // 传 current/size 会被忽略并永远返回第 1 页默认 10 条（实测 size=200 仍返回 page=1/limit=10）。
        body.put("currentpage", clampInt(args.get("current"), 1, 1, 10000));
        body.put("pagesize", clampInt(args.get("size"), MAX_ROWS, 1, 200));
        return body;
    }

    /** 只取 Result.data；code 非成功时返回结构化错误，不抛凭证。 */
    /**
     * 受控写转发：仅供经 prepare→confirm 闸门校验后的写工具调用，复用调度账号 session。
     * 普通只读工具不得调用；调用方必须先完成跨租户校验与确认短语校验。
     * body 可为 Map/List/ObjectNode，统一序列化为 JSON。
     */
    public Map<String, Object> callWrite(String path, Object body) throws Exception {
        String sid = ensureToken();
        String json = mapper.writeValueAsString(body == null ? mapper.createObjectNode() : body);
        HttpRequest req = HttpRequest.newBuilder(URI.create(gateway + path))
            .timeout(Duration.ofSeconds(60))
            .header("Content-Type", "application/json")
            .header("jsessionid", sid).header("token", sid)
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
        return unwrap(http.send(req, HttpResponse.BodyHandlers.ofString()).body());
    }

    private Map<String, Object> post(String sid, String path, ObjectNode body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(gateway + path))
            .timeout(Duration.ofSeconds(60))
            .header("Content-Type", "application/json")
            .header("jsessionid", sid).header("token", sid)
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build();
        return unwrap(http.send(req, HttpResponse.BodyHandlers.ofString()).body());
    }

    private Map<String, Object> get(String sid, String path, String query) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(gateway + path + "?" + query))
            .timeout(Duration.ofSeconds(60))
            .header("jsessionid", sid).header("token", sid)
            .GET().build();
        return unwrap(http.send(req, HttpResponse.BodyHandlers.ofString()).body());
    }

    private Map<String, Object> unwrap(String raw) throws Exception {
        JsonNode root = mapper.readTree(raw == null || raw.isEmpty() ? "{}" : raw);
        Map<String, Object> out = new LinkedHashMap<>();
        // 裸数组返回（如 getProfileIdByGroup 直接返回 List）：无 Result 包装
        if (root.isArray()) {
            out.put("ok", true);
            out.put("data", mapper.convertValue(root, Object.class));
            return out;
        }
        int code = root.path("code").asInt(-1);
        // 无 code 但非数组（部分端点直接返回对象）：视为成功
        if (!root.has("code") && !root.has("msg")) {
            out.put("ok", true);
            out.put("data", mapper.convertValue(root, Object.class));
            return out;
        }
        if (code != 200 && code != 0) {
            out.put("ok", false);
            out.put("error", "ERP_API_" + code);
            out.put("message", root.path("msg").asText(""));
            return out;
        }
        out.put("ok", true);
        JsonNode data = root.get("data");
        out.put("data", data == null ? null : mapper.convertValue(data, Object.class));
        return out;
    }

    private String ensureToken() throws Exception {
        long now = System.currentTimeMillis();
        String cached = token.get();
        if (cached != null && !cached.isEmpty() && now < tokenExpireAt) return cached;
        synchronized (this) {
            if (token.get() != null && !token.get().isEmpty() && System.currentTimeMillis() < tokenExpireAt) return token.get();
            ObjectNode body = mapper.createObjectNode();
            body.put("account", account);
            body.put("password", password);
            HttpRequest req = HttpRequest.newBuilder(URI.create(gateway + "/admin/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            JsonNode root = mapper.readTree(resp.body() == null ? "{}" : resp.body());
            JsonNode data = root.get("data");
            String sid = data == null ? null : data.path("session").asText(null);
            if (sid == null || sid.isEmpty()) throw new IllegalStateException("ERP_LOGIN_FAILED");
            token.set(sid);
            tokenExpireAt = System.currentTimeMillis() + TOKEN_TTL_MS;
            return sid;
        }
    }

    /** 从 unwrap 返回的 {ok,data:{records:[...]}} 中取首条记录，取不到返回 null。 */
    private static Object firstRecord(Object result) {
        if (!(result instanceof Map)) return null;
        Object data = ((Map<?, ?>) result).get("data");
        if (!(data instanceof Map)) return null;
        Object records = ((Map<?, ?>) data).get("records");
        if (records instanceof List && !((List<?>) records).isEmpty()) return ((List<?>) records).get(0);
        return null;
    }

    private static void put(ObjectNode node, String key, Object value) {
        if (value == null) return;
        String s = String.valueOf(value);
        if (!s.isEmpty()) node.put(key, s);
    }

    private static int clampInt(Object value, int def, int min, int max) {
        if (value == null) return def;
        try {
            int n = Integer.parseInt(String.valueOf(value));
            return Math.max(min, Math.min(max, n));
        } catch (NumberFormatException e) { return def; }
    }

    private static String enc(Object value) {
        try { return java.net.URLEncoder.encode(value == null ? "" : String.valueOf(value), "UTF-8"); }
        catch (Exception e) { return ""; }
    }
}
