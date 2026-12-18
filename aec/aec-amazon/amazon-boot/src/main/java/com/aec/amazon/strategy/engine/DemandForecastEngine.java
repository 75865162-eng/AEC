package com.aec.amazon.strategy.engine;

import com.aec.amazon.strategy.pojo.entity.ProductDemandForecast;
import com.aec.amazon.strategy.pojo.entity.ProductSeasonalityWeights;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * P1 需求预测引擎（核心，无状态纯计算，可单测）。
 *
 * <p>口径（2026-12-18 统一为 P0 基数 + 单一口径）：</p>
 * <ol>
 *   <li>唯一基数：P0 加权日均 avgSales（补货结果 avg_sales，店铺日销公式默认 7日50%+15日30%+30日20%）。</li>
 *   <li>权重系数与 P0/P3 统一为权重比直达：目标月权重 ÷ 当前月权重，
 *     系数范围 1~10 倍（&lt;1 按 1 计、&gt;10 按 10 计；缺失/权重≤0 → 1）。</li>
 *   <li>自然需求 = P0加权日均 × 30 × 权重系数 R；总需求 = 自然需求 + 广告增量（广告增量默认 0）。</li>
 *   <li>无有效加权日均（空或≤0）或 P0 data_enough=0 → NEEDS_DATA，不补零。</li>
 *   <li>低基数风险：月销&lt;30 或新品/断货信号 → 仅标记 lowBaseRisk，不拦截权重系数，须人工确认。</li>
 *   <li>置信度三级（只衡量输入数据完备度）：HIGH(当前 7/15 天窗口齐备 且 去年同窗口三月齐全)、
 *     MEDIUM(窗口/去年同窗口缺任一项)、LOW(无目标月季节权重)；NEEDS_DATA(无 P0 基数/数据不足)。</li>
 *   <li>forecast60/90 沿用 forecast30，不做线性放大。</li>
 * </ol>
 */
@Component
public class DemandForecastEngine {

    /**
     * 引擎版本。v1.1.0 起 forecast60/90 沿用 forecast30、不线性放大。
     * v1.4.0 起权重系数与 P0/P3 统一为 1~10 倍。
     * v1.5.0 起唯一基数改为 P0 加权日均 avg_sales，去掉 7/15/30 加权基数与双模式。
     */
    public static final String CALC_VERSION = "v1.5.0-p0-avg-daily-single-formula";

    /** 唯一预测口径：P0 加权日均 × 30 × 权重比 R（保留 mode 字段兼容旧表展示） */
    public static final String MODE_P0_AVG_DAILY = "P0_AVG_DAILY";

    public static final String CONF_HIGH = "HIGH";
    public static final String CONF_MEDIUM = "MEDIUM";
    public static final String CONF_LOW = "LOW";
    /** 无有效 P0 基数，不生成预测：不是“低置信度”，而是没有预测 */
    public static final String CONF_NEEDS_DATA = "NEEDS_DATA";

    static final int LOW_BASE_SALES = 30;      // 月销 < 30 视为低基数 → 标记风险
    static final BigDecimal MIN_WEIGHT_RATIO = new BigDecimal("1.0");  // 权重系数下限
    static final BigDecimal MAX_WEIGHT_RATIO = new BigDecimal("10.0"); // 权重系数上限

    /**
     * 计算需求预测，就地填充 f 的预测输出字段，返回同一实例。
     *
     * @param f  含 P0 加权日均 avgSales、dataEnough、销量窗口、基准/目标权重、低基数信号
     * @param sw 季节权重(可空)，用于取目标月权重；为空时权重取 f 上已有字段
     * @param targetMonth 目标月(1~12)
     * @param lifecycleLowBase 是否生命周期低基数(新品/无历史)，外部传入
     * @param stockoutLowBase 是否因断货导致的低基数，外部传入
     * @param adIncremental 广告增量预测(可空)；总需求=自然+广告增量
     * @param histComplete 去年同窗口(目标月+后2月)三月销量是否齐全(可空=未取得)；
     *                     仅用于置信度降级：false/null → 最多 MEDIUM，不改预测数值、不阻断补货
     */
    public ProductDemandForecast evaluate(ProductDemandForecast f, ProductSeasonalityWeights sw,
                                          int targetMonth, boolean lifecycleLowBase,
                                          boolean stockoutLowBase, BigDecimal adIncremental,
                                          Boolean histComplete) {
        if (f == null) return null;
        f.setFormulaVersion(CALC_VERSION);
        f.setMode(MODE_P0_AVG_DAILY);
        f.setCalcTime(new java.util.Date());

        // 唯一基数：P0 加权日均 avg_sales；缺失/≤0 或 data_enough=0 → NEEDS_DATA，不补零
        BigDecimal avgSales = f.getAvgSales();
        if (avgSales == null || avgSales.compareTo(BigDecimal.ZERO) <= 0) {
            markNeedsData(f, "无有效P0加权日均(avg_sales)");
            return f;
        }
        if (!Boolean.TRUE.equals(f.getDataEnough())) {
            markNeedsData(f, "P0数据不足(data_enough=0)");
            return f;
        }

        Integer monthSales = f.getSalesMonth();
        boolean lowBase = (monthSales != null && monthSales < LOW_BASE_SALES)
                || lifecycleLowBase || stockoutLowBase;
        f.setLowBaseRisk(lowBase);

        // 目标/基准权重（基准月=当前月）
        BigDecimal targetW = resolveWeight(f, sw, targetMonth);
        BigDecimal baseW = f.getBaseWeight();
        if (baseW != null && baseW.compareTo(BigDecimal.ZERO) == 0) baseW = null;
        f.setTargetWeight(targetW);
        f.setBaseWeight(baseW);

        boolean targetMissing = targetW == null || targetW.compareTo(BigDecimal.ZERO) <= 0;
        BigDecimal factor;
        if (targetMissing || baseW == null || baseW.compareTo(BigDecimal.ZERO) <= 0) {
            factor = BigDecimal.ONE;
        } else {
            factor = targetW.divide(baseW, 4, RoundingMode.HALF_UP);
            // 权重系数统一夹逼到 [1, 10] 倍：低于1按1、高于10按10（与 P0/P3 SeasonWeightRatio 一致）
            if (factor.compareTo(MIN_WEIGHT_RATIO) < 0) factor = MIN_WEIGHT_RATIO;
            else if (factor.compareTo(MAX_WEIGHT_RATIO) > 0) factor = MAX_WEIGHT_RATIO;
        }

        // ---- 趋势修正 ----
        f.setTrend(detectTrend(f));

        // ---- 自然需求 = P0加权日均 × 30 × 权重系数 R（不含广告归因）----
        BigDecimal baseDemand = avgSales.multiply(BigDecimal.valueOf(30)).setScale(4, RoundingMode.HALF_UP);
        BigDecimal natural = baseDemand.multiply(factor).setScale(2, RoundingMode.HALF_UP);
        f.setNaturalForecast(natural);

        // ---- 总需求 = 自然 + 广告增量（广告增量可空=0，不重复计历史广告归因）----
        BigDecimal ad = adIncremental == null ? BigDecimal.ZERO : adIncremental;
        if (ad.compareTo(BigDecimal.ZERO) < 0) ad = BigDecimal.ZERO;
        f.setAdIncremental(ad.setScale(2, RoundingMode.HALF_UP));

        BigDecimal forecast30 = natural.add(ad).setScale(2, RoundingMode.HALF_UP);
        f.setForecast30(forecast30);
        // forecast60/90 沿用 forecast30，不做 ×2/×3 线性放大
        f.setForecast60(forecast30);
        f.setForecast90(forecast30);

        // ---- 置信度三级（纳入去年同窗口完整性：缺任一月 → 最多 MEDIUM）----
        f.setConfidence(confidence(f, targetMissing, histComplete));
        f.setDataEnough(true);
        if (lowBase) {
            f.setReason((stockoutLowBase ? "断货" : lifecycleLowBase ? "新品/无历史" : "低基数")
                    + "导致低基数风险,权重仍按1~10倍计算,须人工确认");
        } else {
            f.setReason(null);
        }
        return f;
    }

    private BigDecimal resolveWeight(ProductDemandForecast f, ProductSeasonalityWeights sw, int month) {
        if (sw != null) {
            Integer w = new SeasonalityWeightEngine().weightOf(sw, month);
            if (w != null) return BigDecimal.valueOf(w);
        }
        return f.getTargetWeight();
    }

    /** 趋势：近7天日均 vs 近30天日均 */
    private String detectTrend(ProductDemandForecast f) {
        Integer s7 = f.getSalesSeven();
        if (s7 == null || f.getSalesMonth() == null || f.getSalesMonth() <= 0) return null;
        BigDecimal d7 = BigDecimal.valueOf(s7).divide(BigDecimal.valueOf(7), 4, RoundingMode.HALF_UP);
        BigDecimal d30 = BigDecimal.valueOf(f.getSalesMonth()).divide(BigDecimal.valueOf(30), 4, RoundingMode.HALF_UP);
        int cmp = d7.compareTo(d30);
        if (cmp > 0) return "UP";
        if (cmp < 0) return "DOWN";
        return "FLAT";
    }

    /**
     * 置信度（只衡量数据完备度，不因销量规模判 LOW）：
     *   <ol>
     *     <li>无目标月权重（关键输入缺失）→ LOW；</li>
     *     <li>当前窗口历史不足(缺 7/15 天) → MEDIUM；</li>
     *     <li>去年同窗口(目标月+后2月)销量缺任一月/未取得 → MEDIUM；</li>
     *     <li>以上全部齐备 → HIGH。</li>
     *   </ol>
     * 低基数风险（月销&lt;30/新品/断货）由 lowBaseRisk 独立标记，权重系数仍按 1~10 倍。
     * 无有效 P0 加权日均/数据不足时由 {@link #markNeedsData} 标记 NEEDS_DATA。
     */
    private String confidence(ProductDemandForecast f, boolean noTargetWeight,
                              Boolean histComplete) {
        if (noTargetWeight) return CONF_LOW;
        if (f.getSalesFifteen() == null || f.getSalesSeven() == null) return CONF_MEDIUM;
        if (!Boolean.TRUE.equals(histComplete)) return CONF_MEDIUM;
        return CONF_HIGH;
    }

    private void markNeedsData(ProductDemandForecast f, String reason) {
        f.setForecast30(null);
        f.setForecast60(null);
        f.setForecast90(null);
        f.setNaturalForecast(null);
        f.setDataEnough(false);
        f.setConfidence(CONF_NEEDS_DATA);
        f.setReason("NEEDS_DATA: " + reason);
    }

    /** F维经营目标标签代码（兼容 GROWTH 与 F_GROWTH 两种主档写法，保证映射闭环） */
    public String goalTagCode(String goal) {
        if (goal == null || goal.isEmpty()) return "NEEDS_DATA";
        switch (goal) {
            case "GROWTH": case "F_GROWTH": return "F_GROWTH";
            case "PROFIT": case "F_PROFIT": return "F_PROFIT";
            case "CLEARANCE": case "F_CLEARANCE": return "F_CLEARANCE";
            case "HOLD": case "F_HOLD": return "F_HOLD";
            default: return "NEEDS_DATA";
        }
    }
}
