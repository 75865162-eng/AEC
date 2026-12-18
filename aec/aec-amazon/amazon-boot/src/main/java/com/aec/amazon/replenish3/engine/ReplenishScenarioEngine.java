package com.aec.amazon.replenish3.engine;

import com.aec.amazon.replenish3.pojo.entity.ProductReplenishScenario;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * P3 三场景预测引擎（无状态纯计算，可单测）。
 *
 * <p>口径（P0-P4 规划 7.2/7.3）：</p>
 * <ol>
 *   <li>三场景：CONSERVATIVE(保守,自然需求×弱系数,广告零增量) / BASE(基准,P1自然+广告增量) /
 *       GROWTH(增长,广告增量提升)；每 ASIN 同时生成三场景供决策对比。</li>
 *   <li>广告增量不重复：总需求 = 自然需求预测 + 广告增量预测，
 *       严禁 = 历史总销量 + 广告归因销售额。广告增量是"相对当前策略的增量"。</li>
 *   <li>低基数/低置信度保护：CONF_LOW 或 lowBaseRisk 时禁止放大，GROWTH 退化为 BASE，
 *       不臆造增长（杜绝 166×10 误备货）。</li>
 *   <li>权重是相对需求指数，不是增长百分比：场景系数只做小幅情景偏移且有上限，
 *       不直接把采购量放大 N 倍。</li>
 *   <li>缺失输出 NEEDS_DATA，forecast 留 NULL，不补零。</li>
 * </ol>
 */
@Component
public class ReplenishScenarioEngine {

    /**
     * 引擎版本。v1.1.0 起 60/90 天场景预测沿用 30 天值、不做 ×2/×3 线性放大
     * （任务书 D6/3.6 冻结口径，2026-12-12）；跨月需求以 simulationDays(90~180) 逐日模拟为准。
     */
    public static final String CALC_VERSION = "v1.1.0-p3-scenario";

    public static final String S_CONSERVATIVE = "CONSERVATIVE";
    public static final String S_BASE = "BASE";
    public static final String S_GROWTH = "GROWTH";

    // 场景系数（相对基准需求；相对指数小幅偏移，不放大 N 倍）
    static final BigDecimal CONSERVATIVE_FACTOR = new BigDecimal("0.85"); // 保守：需求偏弱 15%
    static final BigDecimal GROWTH_FACTOR = new BigDecimal("1.15");       // 增长：需求偏强 15%（有上限）
    static final BigDecimal MAX_FACTOR = new BigDecimal("1.30");          // 任何场景放大上限

    /**
     * 就地计算某场景的 30/60/90 天预测，返回同一实例。
     *
     * @param s              目标场景行（含 sku/scenario，输出预测字段）
     * @param natural30      P1 自然需求预测（30 天，已剔除广告归因重复）
     * @param adIncremental  P1 广告增量预测（相对当前策略，非广告归因销售额）
     * @param confidence     P1 预测置信度 HIGH/MEDIUM/LOW
     * @param lowBaseRisk    是否低基数风险
     */
    public ProductReplenishScenario evaluate(ProductReplenishScenario s,
                                             BigDecimal natural30, BigDecimal adIncremental,
                                             String confidence, Boolean lowBaseRisk) {
        if (s == null) return null;
        s.setFormulaVersion(CALC_VERSION);
        s.setCalcTime(new java.util.Date());
        s.setConfidence(confidence);
        s.setLowBaseRisk(lowBaseRisk);

        // 无有效自然需求 → NEEDS_DATA，不补零；置信度记为 NEEDS_DATA（没有预测，不是低置信度）
        if (natural30 == null || natural30.compareTo(BigDecimal.ZERO) <= 0) {
            s.setConfidence("NEEDS_DATA");
            s.setNaturalForecast30(null);
            s.setAdIncremental30(null);
            s.setForecast30(null); s.setForecast60(null); s.setForecast90(null);
            s.setDataEnough(false);
            s.setAlertType("NEEDS_DATA");
            s.setReason("NEEDS_DATA: 无有效自然需求预测基准");
            return s;
        }

        BigDecimal ad = adIncremental == null ? BigDecimal.ZERO : adIncremental;
        if (ad.compareTo(BigDecimal.ZERO) < 0) ad = BigDecimal.ZERO;

        boolean restricted = "LOW".equals(confidence) || Boolean.TRUE.equals(lowBaseRisk);
        BigDecimal sceneFactor = sceneFactor(s.getScenario(), restricted);

        // 自然需求按场景系数微调（有上限；低基数/低置信度系数=1 不放大）
        BigDecimal naturalAdj = natural30.multiply(sceneFactor).setScale(2, RoundingMode.HALF_UP);

        // 广告增量按场景调整：保守=0，基准=原值，增长=适度提升；受限场景一律不提升
        BigDecimal adAdj = adByScenario(s.getScenario(), ad, restricted);

        BigDecimal total30 = naturalAdj.add(adAdj).setScale(2, RoundingMode.HALF_UP);
        s.setNaturalForecast30(naturalAdj);
        s.setAdIncremental30(adAdj.setScale(2, RoundingMode.HALF_UP));
        s.setForecast30(total30);
        // 【D6/3.6 冻结口径 2026-12-12】60/90 天场景预测沿用 30 天值，不再 ×2/×3 放大。
        // 逐日库存模拟(90~180天)由 InventorySimulationEngine 以 forecast30 日均基准独立驱动，不依赖本字段。
        s.setForecast60(total30);
        s.setForecast90(total30);
        s.setDataEnough(!restricted);

        if (restricted) {
            s.setReason("低基数/低置信度: 禁止放大,增长场景退化为基准,须人工确认");
        } else {
            s.setReason("场景=" + s.getScenario() + ": 总需求=自然(" + naturalAdj + ")+广告增量(" + adAdj + ")");
        }
        return s;
    }

    /** 场景对自然需求的系数：受限时恒为 1（不放大）；否则 Conservative<1, Base=1, Growth>1 且有上限 */
    BigDecimal sceneFactor(String scenario, boolean restricted) {
        if (restricted) return BigDecimal.ONE;
        if (S_CONSERVATIVE.equals(scenario)) return CONSERVATIVE_FACTOR;
        if (S_GROWTH.equals(scenario)) return GROWTH_FACTOR.min(MAX_FACTOR);
        return BigDecimal.ONE; // BASE
    }

    /** 广告增量相对当前策略的偏移；保守清零，增长小幅提升且受限时不提升 */
    BigDecimal adByScenario(String scenario, BigDecimal ad, boolean restricted) {
        if (ad.compareTo(BigDecimal.ZERO) == 0) return BigDecimal.ZERO;
        if (S_CONSERVATIVE.equals(scenario)) return BigDecimal.ZERO;
        if (S_GROWTH.equals(scenario) && !restricted) {
            return ad.multiply(GROWTH_FACTOR).setScale(2, RoundingMode.HALF_UP);
        }
        return ad; // BASE 或受限
    }
}
