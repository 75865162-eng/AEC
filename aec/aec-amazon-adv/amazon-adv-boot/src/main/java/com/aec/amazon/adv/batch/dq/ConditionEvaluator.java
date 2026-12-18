package com.aec.amazon.adv.batch.dq;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

/**
 * 自动加词条件组求值器（P2）。
 *
 * DSL 结构（与前端 conditionDict.js 对应）：
 * {
 *   "groupLogic":"OR",
 *   "groups":[
 *     {"id":"g1","logic":"AND","conditions":[
 *       {"timeBasis":"CYCLE","window":"LAST_7_DAYS","excludeRecentDays":0,
 *        "metric":"CLICKS","agg":"SUM","op":"GTE","valueType":"FIXED","value":0}
 *     ]}
 *   ]
 * }
 *
 * 组间 OR（满足任一条件组）；组内 AND/OR。
 * 指标在已聚合的扫描行上判定；缺失指标按"不满足该条件"处理（不臆造数据）。
 */
public final class ConditionEvaluator {

    private ConditionEvaluator() {}

    /** DSL 是否有效（含至少一个非空条件组） */
    public static boolean hasConditions(String dslJson) {
        if (dslJson == null || dslJson.trim().isEmpty()) return false;
        try {
            JSONObject dsl = JSON.parseObject(dslJson);
            JSONArray groups = dsl.getJSONArray("groups");
            if (groups == null || groups.isEmpty()) return false;
            for (int i = 0; i < groups.size(); i++) {
                JSONObject g = groups.getJSONObject(i);
                JSONArray cs = g == null ? null : g.getJSONArray("conditions");
                if (cs != null && !cs.isEmpty()) return true;
            }
        } catch (Exception ignore) {}
        return false;
    }

    /**
     * 从 DSL 推导扫描回看天数：取所有条件 window 中最大的天数。
     * 用于下推 SQL，保证扫描数据覆盖最长窗口；无有效窗口返回 null（调用方用默认天数）。
     */
    public static Integer deriveLookbackDays(String dslJson) {
        if (!hasConditions(dslJson)) return null;
        int max = 0;
        try {
            JSONObject dsl = JSON.parseObject(dslJson);
            JSONArray groups = dsl.getJSONArray("groups");
            for (int i = 0; i < groups.size(); i++) {
                JSONArray cs = groups.getJSONObject(i).getJSONArray("conditions");
                if (cs == null) continue;
                for (int j = 0; j < cs.size(); j++) {
                    String w = cs.getJSONObject(j).getString("window");
                    int d = windowDays(w);
                    if (d > max) max = d;
                }
            }
        } catch (Exception ignore) {}
        return max > 0 ? max : null;
    }

    /**
     * 扫描需要覆盖的最早天数（含今天）：所有条件按「窗口天数 + 排除近N天」取最大值。
     * 例：LAST_7_DAYS 且排除近2天 → 需要回看 9 天（今天-8 ~ 今天-2）。
     */
    public static int maxLookbackDays(String dslJson) {
        if (!hasConditions(dslJson)) return 1;
        int max = 1;
        try {
            JSONObject dsl = JSON.parseObject(dslJson);
            JSONArray groups = dsl.getJSONArray("groups");
            for (int i = 0; i < groups.size(); i++) {
                JSONArray cs = groups.getJSONObject(i).getJSONArray("conditions");
                if (cs == null) continue;
                for (int j = 0; j < cs.size(); j++) {
                    JSONObject c = cs.getJSONObject(j);
                    int span = windowSpanDays(c.getString("window"));
                    int ex = excludeDays(c);
                    if (span > 0) {
                        int need = span + ex;
                        if (need > max) max = need;
                    }
                }
            }
        } catch (Exception ignore) {}
        return max;
    }

    /** 条件对应的时间区间 [start, end]（相对 today 偏移，含首尾） */
    public static LocalDate[] windowRange(JSONObject c, LocalDate today) {
        int ex = excludeDays(c);
        LocalDate baseEnd = today.minusDays(ex);
        String w = c == null ? null : c.getString("window");
        if ("TODAY".equals(w)) {
            return new LocalDate[]{baseEnd, baseEnd};
        }
        if ("YESTERDAY".equals(w)) {
            LocalDate d = baseEnd.minusDays(1);
            return new LocalDate[]{d, d};
        }
        int n = windowSpanDays(w);
        if (n <= 0) n = 7; // 兜底：未识别的窗口按近7天
        return new LocalDate[]{baseEnd.minusDays(n - 1), baseEnd};
    }

    /** 条件窗口唯一键：window|excludeRecentDays */
    public static String windowKey(JSONObject c) {
        String w = c == null ? null : c.getString("window");
        return (w == null ? "" : w) + "|" + excludeDays(c);
    }

    private static int excludeDays(JSONObject c) {
        if (c == null) return 0;
        try {
            Object v = c.get("excludeRecentDays");
            if (v == null) return 0;
            int n = new BigDecimal(String.valueOf(v)).intValue();
            return Math.max(0, n);
        } catch (Exception e) {
            return 0;
        }
    }

    private static int windowSpanDays(String w) {
        if (w == null) return 0;
        if ("TODAY".equals(w) || "YESTERDAY".equals(w)) return 1;
        if (w.startsWith("LAST_") && w.endsWith("_DAYS")) {
            try { return Integer.parseInt(w.substring(5, w.length() - 5)); } catch (Exception e) { return 0; }
        }
        return 0;
    }

    private static int windowDays(String w) {
        if (w == null) return 0;
        if ("TODAY".equals(w)) return 1;
        if ("YESTERDAY".equals(w)) return 2;
        if (w.startsWith("LAST_") && w.endsWith("_DAYS")) {
            try { return Integer.parseInt(w.substring(5, w.length() - 5)); } catch (Exception e) { return 0; }
        }
        return 0;
    }

    /** 候选行是否满足 DSL（任一条件组命中） */
    public static boolean matches(String dslJson, Map<String, Object> row) {
        return matches(dslJson, row, null);
    }

    /**
     * 候选行是否满足 DSL。rowResolver 按条件（不同时间窗口）返回对应的聚合行；
     * 为 null 时统一使用 defaultRow。缺失数据返回 null 时按条件不成立处理。
     */
    public static boolean matches(String dslJson, Map<String, Object> defaultRow,
                                  Function<JSONObject, Map<String, Object>> rowResolver) {
        if (!hasConditions(dslJson)) return true; // 无 DSL 视为不拦截（调用方不应走到这里）
        try {
            JSONObject dsl = JSON.parseObject(dslJson);
            String groupLogic = dsl.getString("groupLogic");
            boolean anyGroup = !"AND".equals(groupLogic); // 默认/OR
            JSONArray groups = dsl.getJSONArray("groups");
            for (int i = 0; i < groups.size(); i++) {
                JSONObject g = groups.getJSONObject(i);
                boolean groupResult = evalGroup(g, defaultRow, rowResolver);
                if (anyGroup) {
                    if (groupResult) return true;
                } else {
                    if (!groupResult) return false;
                }
            }
            return !anyGroup; // OR 全不满足→false；AND 全满足→true
        } catch (Exception e) {
            return false; // 解析异常：保守不通过，不臆造
        }
    }

    private static Map<String, Object> resolveRow(JSONObject c, Map<String, Object> defaultRow,
                                                  Function<JSONObject, Map<String, Object>> rowResolver) {
        if (rowResolver == null) return defaultRow;
        Map<String, Object> r = rowResolver.apply(c);
        return r != null ? r : defaultRow;
    }

    private static boolean evalGroup(JSONObject g, Map<String, Object> row,
                                     Function<JSONObject, Map<String, Object>> rowResolver) {
        JSONArray cs = g.getJSONArray("conditions");
        if (cs == null || cs.isEmpty()) return true;
        boolean isOr = "OR".equals(g.getString("logic"));
        for (int i = 0; i < cs.size(); i++) {
            JSONObject c = cs.getJSONObject(i);
            boolean ok = evalCondition(c, resolveRow(c, row, rowResolver));
            if (isOr) { if (ok) return true; }
            else { if (!ok) return false; }
        }
        return !isOr;
    }

    private static boolean evalCondition(JSONObject c, Map<String, Object> row) {
        String metric = c.getString("metric");
        String op = c.getString("op");
        String valueType = c.getString("valueType");
        BigDecimal target = resolveTarget(c, row, valueType);
        if (target == null) return false;
        BigDecimal actual = metricValue(metric, row);
        if (actual == null) return false; // 指标数据缺失：不臆造，条件不成立

        if ("BETWEEN".equals(op)) {
            BigDecimal lo = dec(c.get("value"));
            BigDecimal hi = dec(c.get("value2"));
            if (lo == null || hi == null) return false;
            return actual.compareTo(lo) >= 0 && actual.compareTo(hi) <= 0;
        }
        int cmp = actual.compareTo(target);
        if ("GTE".equals(op)) return cmp >= 0;
        if ("LTE".equals(op)) return cmp <= 0;
        if ("GT".equals(op)) return cmp > 0;
        if ("LT".equals(op)) return cmp < 0;
        if ("EQ".equals(op)) return cmp == 0;
        return false;
    }

    private static BigDecimal resolveTarget(JSONObject c, Map<String, Object> row, String valueType) {
        if ("DYNAMIC".equals(valueType)) {
            return metricValue(c.getString("dynamicMetric"), row);
        }
        return dec(c.get("value"));
    }

    /** 把 12 个指标映射到扫描行的可计算值；无法从行数据得出时返回 null */
    private static BigDecimal metricValue(String metric, Map<String, Object> row) {
        if (metric == null || row == null) return null;
        BigDecimal clicks = dec(row.get("clicks"));
        BigDecimal impressions = dec(row.get("impressions"));
        BigDecimal conversions = dec(row.get("conversions"));
        BigDecimal cost = dec(row.get("cost"));
        BigDecimal sales = dec(row.get("sales"));
        switch (metric) {
            case "IMPRESSIONS": return impressions;
            case "CLICKS": return clicks;
            case "COST": return cost;
            case "ORDERS": return conversions; // 归因订单量（行内 conversions 即 7d 归因订单）
            case "UNITS": return null;          // 销量：扫描行未采集，缺失不臆造
            case "SALES": return sales;
            case "ACOS": return (cost != null && sales != null && sales.compareTo(BigDecimal.ZERO) > 0)
                    ? cost.divide(sales, 4, BigDecimal.ROUND_HALF_UP) : null;
            case "ROAS": return (cost != null && sales != null && cost.compareTo(BigDecimal.ZERO) > 0)
                    ? sales.divide(cost, 4, BigDecimal.ROUND_HALF_UP) : null;
            case "CPC": return (cost != null && clicks != null && clicks.compareTo(BigDecimal.ZERO) > 0)
                    ? cost.divide(clicks, 4, BigDecimal.ROUND_HALF_UP) : null;
            case "CPA": return (cost != null && conversions != null && conversions.compareTo(BigDecimal.ZERO) > 0)
                    ? cost.divide(conversions, 4, BigDecimal.ROUND_HALF_UP) : null;
            case "CTR": return (clicks != null && impressions != null && impressions.compareTo(BigDecimal.ZERO) > 0)
                    ? clicks.divide(impressions, 6, BigDecimal.ROUND_HALF_UP) : null;
            case "CVR": return (conversions != null && clicks != null && clicks.compareTo(BigDecimal.ZERO) > 0)
                    ? conversions.divide(clicks, 4, BigDecimal.ROUND_HALF_UP) : null;
            default: return null;
        }
    }

    private static BigDecimal dec(Object o) {
        if (o == null) return null;
        try { return new BigDecimal(String.valueOf(o)); } catch (Exception e) { return null; }
    }
}
