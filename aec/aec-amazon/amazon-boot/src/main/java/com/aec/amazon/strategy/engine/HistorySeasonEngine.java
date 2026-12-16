package com.aec.amazon.strategy.engine;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * 历史同期销量叠加层计算引擎（纯计算，可单测，不读写数据库）。
 *
 * <p>用户定稿口径（2026-12-17）：历史系数是乘在"当前已算结果"上的额外一层，
 * 专门捕捉 W1~W12 季节模型表达不了的非季节波动（如 7 月促销导致的暴涨）。
 * 算法（v2.0 §4）：</p>
 * <pre>
 *   ① 历史季节指数 histIndex = 去年目标窗口日均销量 ÷ 去年全年日均销量
 *   ② 系统季节指数 sysIndex  = 目标窗口日历天数加权平均权重 ÷ 全年日历天数加权平均权重（§4.3 正规算法）
 *   ③ 历史叠加系数 histCoef  = clamp(1 + (histIndex − sysIndex) × α, 0.70, 1.30)
 *   ④ 最终预测日均           = 当前已算结果 P0 × histCoef × 理想系数 g
 * </pre>
 * <p>铁律：历史数据缺失/不完整/为0/异常/跨店串数据 → histCoef=1.00 + 状态标记，
 * 公式无缝退回原逻辑，绝不把建议量清零。只用去年销量，不用去年库存/在途。</p>
 *
 * @author aec team
 * @since 2026-12-17
 */
@Component
public class HistorySeasonEngine {

    public static final String CALC_VERSION = "v2.1.0-history-overlay";

    public static final double DEFAULT_ALPHA = 0.20;
    public static final double COEF_MIN = 0.70;
    public static final double COEF_MAX = 1.30;

    // ---- 数据质量状态枚举 ----
    public static final String S_VALID = "VALID";
    public static final String S_PARTIAL = "PARTIAL_HISTORY";
    public static final String S_ZERO_WIN = "ZERO_HISTORY_UNVERIFIED";
    public static final String S_NO_YEAR = "NO_HISTORY_SALES";
    public static final String S_SKU_MISMATCH = "SKU_NOT_COMPARABLE";
    public static final String S_CROSS_SHOP = "CROSS_SHOP_MISMATCH";
    public static final String S_MARKET_MISMATCH = "MARKETPLACE_MISMATCH";
    public static final String S_STOCKOUT_UNKNOWN = "STOCKOUT_STATUS_UNKNOWN";
    public static final String S_NO_HISTORY = "NO_HISTORY";

    /** 历史月销单行（去年某月，按 sku+market 已过滤）。 */
    public static class MonthSale {
        public final int month;      // 1..12
        public final int quantity;   // 月销量，>=0
        public final int days;       // 该月日历天数
        public MonthSale(int month, int quantity, int days) {
            this.month = month; this.quantity = quantity; this.days = days;
        }
    }

    /** 计算结果（全部可落库溯源）。 */
    public static class Result {
        public double histCoef = 1.0;
        public Double histIndex = null;
        public Double sysIndex = null;
        public double alpha = DEFAULT_ALPHA;
        public String status = S_NO_HISTORY;
        public List<Integer> refMonths = new ArrayList<>();
        public Map<Integer, Integer> monthlyQty = new LinkedHashMap<>();
        public int yearTotalQty = 0;
        public int refTotalQty = 0;
        public int refDays = 0;
        public String matchBasis = "";
        public String version = CALC_VERSION;

        public Map<String, Object> toDetail() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("refMonths", refMonths);
            m.put("monthlyQty", monthlyQty);
            m.put("yearTotalQty", yearTotalQty);
            m.put("refTotalQty", refTotalQty);
            m.put("refDays", refDays);
            m.put("histIndex", histIndex);
            m.put("sysIndex", sysIndex);
            m.put("histCoef", histCoef);
            m.put("alpha", alpha);
            m.put("dataStatus", status);
            m.put("matchBasis", matchBasis);
            m.put("engineVersion", version);
            return m;
        }
    }

    /**
     * 计算历史叠加系数。
     *
     * @param yearMonthSales 去年12个月的月销（已按 sku+market+店铺 精确匹配过滤）
     * @param weights        W1~W12 权重（int[12]，索引0=1月；值可为 null 用 0 占位表示缺权重）
     * @param targetMonth    到货目标月（1..12）
     * @param windowMonths   参考窗口月数（默认3：目标月+后续2月）
     * @param alpha          历史影响权重（默认0.20）
     * @param skuComparable  SKU 是否可判定为同一商品（false → SKU_NOT_COMPARABLE）
     * @param shopMatched    店铺是否匹配（false → CROSS_SHOP_MISMATCH）
     * @param marketMatched  Marketplace 是否匹配（false → MARKETPLACE_MISMATCH）
     */
    public Result compute(List<MonthSale> yearMonthSales, int[] weights, int targetMonth,
                          int windowMonths, double alpha,
                          boolean skuComparable, boolean shopMatched, boolean marketMatched) {
        Result r = new Result();
        r.alpha = alpha;
        if (windowMonths < 1) windowMonths = 3;
        if (alpha < 0) alpha = 0;

        // ---- 数据质量硬门槛：任一不满足 → 系数 1.00 ----
        if (!skuComparable) { r.status = S_SKU_MISMATCH; return r; }
        if (!shopMatched) { r.status = S_CROSS_SHOP; return r; }
        if (!marketMatched) { r.status = S_MARKET_MISMATCH; return r; }

        // 去年目标窗口月份（跨年：11月→11,12,次年1；12月→12,次年1,2）
        List<Integer> refMonths = new ArrayList<>();
        for (int i = 0; i < windowMonths; i++) {
            int m = ((targetMonth - 1 + i) % 12) + 1;
            refMonths.add(m);
        }
        r.refMonths = refMonths;
        r.matchBasis = "去年同窗口[" + refMonths + "]销量, sku+market+店铺精确匹配";

        if (yearMonthSales == null || yearMonthSales.isEmpty()) { r.status = S_NO_YEAR; return r; }

        Map<Integer, MonthSale> byMonth = new LinkedHashMap<>();
        int yearQty = 0, yearDays = 0;
        for (MonthSale ms : yearMonthSales) {
            byMonth.put(ms.month, ms);
            yearQty += Math.max(0, ms.quantity);
            yearDays += ms.days;
        }
        r.yearTotalQty = yearQty;
        for (Integer m : refMonths) {
            MonthSale ms = byMonth.get(m);
            if (ms != null) { r.monthlyQty.put(m, Math.max(0, ms.quantity)); r.refDays += ms.days; }
        }
        // 全年销量为0 → 无基准
        if (yearQty <= 0 || yearDays <= 0) { r.status = S_NO_YEAR; return r; }

        // 窗口3个月必须全部有数据，否则视为部分历史 → 1.00
        for (Integer m : refMonths) {
            if (!byMonth.containsKey(m)) { r.status = S_PARTIAL; return r; }
        }
        r.refTotalQty = sumOf(r.monthlyQty);
        // 窗口销量为0 → 无法证明非断货 → 1.00
        if (r.refTotalQty <= 0 || r.refDays <= 0) { r.status = S_ZERO_WIN; return r; }

        // ---- 历史季节指数 ----
        double histYearDaily = (double) yearQty / yearDays;
        double histWinDaily = (double) r.refTotalQty / r.refDays;
        r.histIndex = histWinDaily / histYearDaily;

        // ---- 系统季节指数（§4.3 按日历天数加权）----
        r.sysIndex = computeSysIndex(weights, refMonths, yearMonthSales);
        if (r.sysIndex == null || r.sysIndex <= 0) { r.status = S_STOCKOUT_UNKNOWN; return r; }

        // ---- 叠加系数 ----
        double raw = 1 + (r.histIndex - r.sysIndex) * r.alpha;
        r.histCoef = clamp(raw, COEF_MIN, COEF_MAX);
        r.status = S_VALID;
        return r;
    }

    /** §4.3 系统季节指数 = 窗口内 Σ(w_m·天数)/窗口天数 ÷ 全年 Σ(w_m·天数)/全年天数。 */
    private Double computeSysIndex(int[] weights, List<Integer> refMonths, List<MonthSale> yearMonthSales) {
        if (weights == null || weights.length < 12) return null;
        Map<Integer, Integer> daysOfMonth = new LinkedHashMap<>();
        int yearDays = 0;
        double yearWeightedSum = 0;
        for (int m = 1; m <= 12; m++) {
            int w = weights[m - 1];
            int days = daysOf(m);
            daysOfMonth.put(m, days);
            yearDays += days;
            yearWeightedSum += w * days;
        }
        if (yearWeightedSum <= 0 || yearDays <= 0) return null;
        double yearWAvg = yearWeightedSum / yearDays;

        double winWeightedSum = 0, winDays = 0;
        for (Integer m : refMonths) {
            int w = weights[m - 1];
            int days = daysOfMonth.getOrDefault(m, daysOf(m));
            winWeightedSum += w * days;
            winDays += days;
        }
        if (winDays <= 0) return null;
        double winWAvg = winWeightedSum / winDays;
        return winWAvg / yearWAvg;
    }

    /** 由到货日期推算参考月份列表（供 Mapper 查询与详情展示）。 */
    public static List<Integer> refMonthsOf(int targetMonth, int windowMonths) {
        List<Integer> out = new ArrayList<>();
        if (windowMonths < 1) windowMonths = 3;
        for (int i = 0; i < windowMonths; i++) out.add(((targetMonth - 1 + i) % 12) + 1);
        return out;
    }

    private static int sumOf(Map<Integer, Integer> m) {
        int s = 0;
        for (Integer v : m.values()) s += v == null ? 0 : v;
        return s;
    }

    private static int daysOf(int month) {
        return java.time.YearMonth.of(2026, month).lengthOfMonth(); // 非闰年基准，稳定可复现
    }

    private static double clamp(double v, double min, double max) {
        if (v < min) return min;
        if (v > max) return max;
        return v;
    }
}
