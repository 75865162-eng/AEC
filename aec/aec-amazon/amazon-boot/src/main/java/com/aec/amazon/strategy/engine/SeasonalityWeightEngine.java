package com.aec.amazon.strategy.engine;

import com.aec.amazon.strategy.pojo.entity.ProductSeasonalityWeights;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * P1 季节权重引擎（核心，无状态纯计算，可单测）。
 *
 * <p>口径（P0-P4 规划 5.3 / 5.2）：</p>
 * <ul>
 *   <li>12 月权重取值 10~100，100=中性(不放大)；NULL=无权重(NEEDS_DATA，不伪造)。</li>
 *   <li>父级继承、子级覆盖：子 ASIN 缺失月份继承父级对应月权重。</li>
 *   <li>权重变更留版本，权重本身不直接触发预算/采购动作。</li>
 *   <li>季节阶段识别：按当前月权重相对全年均值的偏离判定淡季/平季/旺季。</li>
 * </ul>
 *
 * <p>数据源诚实性：生产 t_product_in_presale 为空表，本引擎不读取也不伪造预销量；
 * 权重来自运营配置(MANUAL)或系统默认中性值，未配置月份一律 NULL(NEEDS_DATA)。</p>
 */
@Component
public class SeasonalityWeightEngine {

    public static final String CALC_VERSION = "v1.0.0-p1-season";
    public static final int W_NEUTRAL = 100;   // 中性权重：不放大
    public static final int W_MIN = 10;
    public static final int W_MAX = 100;

    /** 阶段代码 */
    public static final String PHASE_PEAK = "PEAK";      // 旺季
    public static final String PHASE_NORMAL = "NORMAL";  // 平季
    public static final String PHASE_LOW = "LOW";        // 淡季
    public static final String PHASE_NEEDS_DATA = "NEEDS_DATA";

    /**
     * 子级继承父级权重：只填补子级 NULL 的月份，父级也 NULL 则保持 NULL(NEEDS_DATA)。
     * 就地修改 child，返回同一实例。
     */
    public ProductSeasonalityWeights inherit(ProductSeasonalityWeights child, ProductSeasonalityWeights parent) {
        if (child == null) return null;
        if (parent == null) return child; // 无父级：保持自身，缺月仍为 NULL
        child.setW1(firstNonNull(child.getW1(), parent.getW1()));
        child.setW2(firstNonNull(child.getW2(), parent.getW2()));
        child.setW3(firstNonNull(child.getW3(), parent.getW3()));
        child.setW4(firstNonNull(child.getW4(), parent.getW4()));
        child.setW5(firstNonNull(child.getW5(), parent.getW5()));
        child.setW6(firstNonNull(child.getW6(), parent.getW6()));
        child.setW7(firstNonNull(child.getW7(), parent.getW7()));
        child.setW8(firstNonNull(child.getW8(), parent.getW8()));
        child.setW9(firstNonNull(child.getW9(), parent.getW9()));
        child.setW10(firstNonNull(child.getW10(), parent.getW10()));
        child.setW11(firstNonNull(child.getW11(), parent.getW11()));
        child.setW12(firstNonNull(child.getW12(), parent.getW12()));
        return child;
    }

    /** 取某月权重（1~12），未配置返回 null */
    public Integer weightOf(ProductSeasonalityWeights w, int month) {
        if (w == null || month < 1 || month > 12) return null;
        switch (month) {
            case 1: return w.getW1();  case 2: return w.getW2();  case 3: return w.getW3();
            case 4: return w.getW4();  case 5: return w.getW5();  case 6: return w.getW6();
            case 7: return w.getW7();  case 8: return w.getW8();  case 9: return w.getW9();
            case 10: return w.getW10(); case 11: return w.getW11(); case 12: return w.getW12();
            default: return null;
        }
    }

    /**
     * 全年平均权重（仅对已配置月份求均值）；无任何配置返回 null(NEEDS_DATA)。
     */
    public BigDecimal averageWeight(ProductSeasonalityWeights w) {
        if (w == null) return null;
        int sum = 0, cnt = 0;
        for (int m = 1; m <= 12; m++) {
            Integer v = weightOf(w, m);
            if (v != null) { sum += v; cnt++; }
        }
        if (cnt == 0) return null;
        return BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(cnt), 2, RoundingMode.HALF_UP);
    }

    /**
     * 季节阶段识别：当前月权重相对全年均值。
     * 偏离 >= +15% 为旺季，<= -15% 为淡季，其余平季；无数据 NEEDS_DATA。
     */
    public String phaseOf(ProductSeasonalityWeights w, int month) {
        Integer cur = weightOf(w, month);
        BigDecimal avg = averageWeight(w);
        if (cur == null || avg == null || avg.compareTo(BigDecimal.ZERO) == 0) return PHASE_NEEDS_DATA;
        BigDecimal ratio = BigDecimal.valueOf(cur).divide(avg, 4, RoundingMode.HALF_UP);
        if (ratio.compareTo(new BigDecimal("1.15")) >= 0) return PHASE_PEAK;
        if (ratio.compareTo(new BigDecimal("0.85")) <= 0) return PHASE_LOW;
        return PHASE_NORMAL;
    }

    /** 权重是否合法（10~100）；null 视为未配置(允许，表示 NEEDS_DATA) */
    public boolean validWeight(Integer v) {
        return v == null || (v >= W_MIN && v <= W_MAX);
    }

    /** 全年标准化系数：某月权重 / 全年均权重；无数据返回 null */
    public BigDecimal normalizedFactor(ProductSeasonalityWeights w, int month) {
        Integer cur = weightOf(w, month);
        BigDecimal avg = averageWeight(w);
        if (cur == null || avg == null || avg.compareTo(BigDecimal.ZERO) == 0) return null;
        return BigDecimal.valueOf(cur).divide(avg, 4, RoundingMode.HALF_UP);
    }

    /** D维季节阶段标签代码 */
    public String seasonTagCode(String phase) {
        if (phase == null) return "NEEDS_DATA";
        switch (phase) {
            case PHASE_PEAK: return "D_PEAK";
            case PHASE_LOW: return "D_LOW";
            case PHASE_NORMAL: return "D_NORMAL";
            default: return "NEEDS_DATA";
        }
    }

    private Integer firstNonNull(Integer a, Integer b) { return a != null ? a : b; }
}
