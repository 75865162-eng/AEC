package com.aec.amazon.strategy.engine;

import com.aec.amazon.strategy.pojo.entity.ProductDemandForecast;
import com.aec.amazon.strategy.pojo.entity.ProductSeasonalityWeights;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * P1 需求预测引擎（核心，无状态纯计算，可单测）。
 *
 * <p>口径（P0-P4 规划 5.3）：</p>
 * <ol>
 *   <li>两种模式都保留：
 *     <br>基准月对比 BASE_MONTH：Forecast = 基准需求 × (目标月权重 / 基准月权重)
 *     <br>全年标准化 YEAR_NORMALIZED：Forecast_m = 基准需求 × (W_m / W_base)，W_base=全年均权重</li>
 *   <li>基准需求经趋势、生命周期、供货约束修正后的值（本引擎接收已修正的基准需求）。</li>
 *   <li>权重系数口径：与 P0/P3 统一为权重比直达，系数范围 1~10 倍（目标月权重 ÷ 基准月权重，
 *     &lt;1 按 1 计、&gt;10 按 10 计；无权重/权重≤0 → 1）。</li>
 *   <li>低基数风险：基准销量极低(&lt;阈值)或断货/新品导致的人为低基数仅标记 lowBaseRisk，
 *     不改变权重系数（权重仍按 1~10 倍计算），须人工确认。</li>
 *   <li>置信度三级（v1.3.0 起只衡量输入数据完备度，与销量规模/低基数风险解耦）：
 *     HIGH(当前 7/15 天窗口齐备 且 去年同窗口三月销量齐全)、MEDIUM(窗口/去年同窗口缺任一项)、
 *     LOW(缺失关键输入：无目标月季节权重)；NEEDS_DATA(近30天销量缺失或为0，不生成预测，
 *     不再记为 LOW)。低基数风险由 lowBaseRisk 单独标记，权重仍按 1~10 倍计算，不改变置信度。</li>
 *   <li>总需求 = 自然需求预测 + 广告增量预测；广告增量由调用方传入(广告归因不重复计入历史总量)。</li>
 *   <li>缺失输出 NEEDS_DATA，窗口预测留 NULL，不补零。</li>
 * </ol>
 */
@Component
public class DemandForecastEngine {

    /**
     * 引擎版本。v1.1.0 起 forecast60/90 口径统一为"沿用 forecast30、不线性放大"
     * （任务书 D6/3.6 冻结口径，2026-12-12）。v1.0.0 为旧版按月×2/×3外推，仅历史数据保留。
     * v1.4.0 起权重系数与 P0/P3 统一为 1~10 倍（低基数仅标记风险，不拦截权重）。
     */
    public static final String CALC_VERSION = "v1.4.0-p1-weight-ratio-1-10";

    public static final String MODE_BASE_MONTH = "BASE_MONTH";
    public static final String MODE_YEAR_NORMALIZED = "YEAR_NORMALIZED";

    public static final String CONF_HIGH = "HIGH";
    public static final String CONF_MEDIUM = "MEDIUM";
    public static final String CONF_LOW = "LOW";
    /** 无有效月销量基准，不生成预测：不是“低置信度”，而是没有预测 */
    public static final String CONF_NEEDS_DATA = "NEEDS_DATA";

    static final int LOW_BASE_SALES = 30;      // 月销 < 30 视为低基数 → 标记风险
    static final BigDecimal MIN_WEIGHT_RATIO = new BigDecimal("1.0");  // 权重系数下限
    static final BigDecimal MAX_WEIGHT_RATIO = new BigDecimal("10.0"); // 权重系数上限

    /**
     * 计算需求预测，就地填充 f 的预测输出字段，返回同一实例。
     *
     * @param f  含多窗口销量、mode、基准/目标权重、低基数信号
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
        f.setCalcTime(new java.util.Date());

        Integer monthSales = f.getSalesMonth();
        // 无基准销量 → NEEDS_DATA，不补零
        if (monthSales == null || monthSales <= 0) {
            markNeedsData(f, "无有效月销量基准");
            return f;
        }

        // ---- 基准需求：多窗口中位数降噪（7/15/30 归一到月）----
        BigDecimal dailyFrom30 = BigDecimal.valueOf(monthSales).divide(BigDecimal.valueOf(30), 4, RoundingMode.HALF_UP);
        BigDecimal baseDemand = normalizeBase(f, dailyFrom30);

        // ---- 低基数风险：独立标记，不拦截权重系数 ----
        boolean lowBase = monthSales < LOW_BASE_SALES || lifecycleLowBase || stockoutLowBase;
        f.setLowBaseRisk(lowBase);

        // ---- 目标/基准权重 ----
        BigDecimal targetW = resolveWeight(f, sw, targetMonth);
        BigDecimal baseW = f.getBaseWeight();
        if (baseW == null || baseW.compareTo(BigDecimal.ZERO) == 0) baseW = BigDecimal.valueOf(SeasonalityWeightEngine.W_NEUTRAL);
        f.setTargetWeight(targetW);
        f.setBaseWeight(baseW);

        BigDecimal factor;
        if (targetW == null) {
            // 无目标月权重：不放大，系数=1，但降置信度
            factor = BigDecimal.ONE;
        } else if (MODE_BASE_MONTH.equals(f.getMode())) {
            factor = targetW.divide(baseW, 4, RoundingMode.HALF_UP);
        } else {
            // YEAR_NORMALIZED：W_m / W_base(全年均权重)
            BigDecimal avgW = sw == null ? null : new SeasonalityWeightEngine().averageWeight(sw);
            if (avgW == null || avgW.compareTo(BigDecimal.ZERO) == 0) {
                factor = targetW.divide(BigDecimal.valueOf(SeasonalityWeightEngine.W_NEUTRAL), 4, RoundingMode.HALF_UP);
            } else {
                factor = targetW.divide(avgW, 4, RoundingMode.HALF_UP);
            }
        }

        // 权重系数统一夹逼到 [1, 10] 倍：低于1按1、高于10按10（与 P0/P3 SeasonWeightRatio 一致）
        if (factor.compareTo(MIN_WEIGHT_RATIO) < 0) factor = MIN_WEIGHT_RATIO;
        else if (factor.compareTo(MAX_WEIGHT_RATIO) > 0) factor = MAX_WEIGHT_RATIO;

        // ---- 趋势修正 ----
        f.setTrend(detectTrend(f));

        // ---- 自然需求预测 = 基准需求 × 权重系数（不含广告归因）----
        BigDecimal natural = baseDemand.multiply(factor).setScale(2, RoundingMode.HALF_UP);
        f.setNaturalForecast(natural);

        // ---- 总需求 = 自然 + 广告增量（广告增量可空=0，不重复计历史广告归因）----
        BigDecimal ad = adIncremental == null ? BigDecimal.ZERO : adIncremental;
        if (ad.compareTo(BigDecimal.ZERO) < 0) ad = BigDecimal.ZERO;
        f.setAdIncremental(ad.setScale(2, RoundingMode.HALF_UP));

        BigDecimal forecast30 = natural.add(ad).setScale(2, RoundingMode.HALF_UP);
        f.setForecast30(forecast30);
        // 【D6/3.6 冻结口径 2026-12-12】forecast60/90 沿用 forecast30，不做 ×2/×3 线性放大。
        // 旧版(v1.0.0)的 ×2/×3 会把短窗口需求误当作已核算的 60/90 天真实需求，误导补货决策；
        // 真正的 60/90/180 天跨度由 P3 InventorySimulationEngine 的 simulationDays(90~180) 独立逐日模拟驱动，
        // 与本字段无关（全仓确认 forecast60/90 无下游 get 消费者）。因此此处只保留同值，口径诚实。
        f.setForecast60(forecast30);
        f.setForecast90(forecast30);

        // ---- 置信度三级（纳入去年同窗口完整性：缺任一月 → 最多 MEDIUM）----
        f.setConfidence(confidence(f, targetW == null, histComplete));
        f.setDataEnough(!lowBase && f.getSalesFifteen() != null && f.getSalesSeven() != null);
        if (lowBase) {
            f.setReason((stockoutLowBase ? "断货" : lifecycleLowBase ? "新品/无历史" : "低基数")
                    + "导致低基数风险,权重仍按1~10倍计算,须人工确认");
        }
        return f;
    }

    /** 基准需求：优先近30天；若近7天/15天有值，用加权降噪(7:15:30 = 0.3:0.3:0.4 归一到日，D10 冻结口径) */
    private BigDecimal normalizeBase(ProductDemandForecast f, BigDecimal dailyFrom30) {
        Integer s7 = f.getSalesSeven(), s15 = f.getSalesFifteen();
        if (s7 != null && s15 != null && s7 >= 0 && s15 >= 0) {
            BigDecimal d7 = BigDecimal.valueOf(s7).divide(BigDecimal.valueOf(7), 4, RoundingMode.HALF_UP);
            BigDecimal d15 = BigDecimal.valueOf(s15).divide(BigDecimal.valueOf(15), 4, RoundingMode.HALF_UP);
            // 加权降噪：7日日均×0.3 + 15日日均×0.3 + 30日日均×0.4（D10 冻结，代码与注释一致）
            BigDecimal daily = d7.multiply(new BigDecimal("0.3"))
                    .add(d15.multiply(new BigDecimal("0.3")))
                    .add(dailyFrom30.multiply(new BigDecimal("0.4")));
            return daily.multiply(BigDecimal.valueOf(30)).setScale(2, RoundingMode.HALF_UP);
        }
        return dailyFrom30.multiply(BigDecimal.valueOf(30)).setScale(2, RoundingMode.HALF_UP);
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
     * 置信度（v1.3.0 口径：只衡量数据完备度，不因销量规模判 LOW）：
     *   <ol>
     *     <li>无目标月权重（关键输入缺失）→ LOW；</li>
     *     <li>当前窗口历史不足(缺 7/15 天) → MEDIUM；</li>
     *     <li>去年同窗口(目标月+后2月)销量缺任一月/未取得 → MEDIUM；</li>
     *     <li>以上全部齐备 → HIGH。</li>
     *   </ol>
     * 低基数风险（月销&lt;30/新品/断货）由 lowBaseRisk 独立标记，权重系数仍按 1~10 倍，不再把置信度打成 LOW；
     * 无月销量基准时由 {@link #markNeedsData} 标记 NEEDS_DATA（没有预测，而非低置信度）。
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
