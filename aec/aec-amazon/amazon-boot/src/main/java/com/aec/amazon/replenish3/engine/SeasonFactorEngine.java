package com.aec.amazon.replenish3.engine;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Calendar;
import java.util.Date;

/**
 * 补货季节系数引擎（无状态纯计算，可单测）。
 *
 * <p>目的：把运营填写的 W1~W12 淡旺季权重，真正换算成「到货窗口的需求放大/收缩系数」，
 * 并乘进补货建议量，实现「填写的淡旺季影响补货数量」。</p>
 *
 * <p>口径（对齐《AEC-淡旺季补货数量公式设计 v1.0》步骤 2~4）：</p>
 * <ol>
 *   <li>月季节指数 f_m = clamp(w_m / w̄, 0.5, 2.0)，w̄ = 全年已配置月份均值。</li>
 *   <li>到货窗口系数 S = Σ(f_m × 该月窗口内天数) / 窗口总天数；窗口 = 到货日 → 到货日 + 覆盖天数。</li>
 *   <li>生效系数 S_eff = 1 + (S − 1) × λ，λ = 季节强度(0~1)；低基数/低置信度时 λ 减半。</li>
 *   <li>无权重 / 全年均值 ≤0 → 系数 = 1（退化为无季节调整），不放大不缩小。</li>
 * </ol>
 *
 * <p>季节只在本层作用一次：P1 需求预测保持「去季节的基准需求」（BASE_MONTH 且目标月=基准月，系数恒 1），
 * 由本引擎在补货建议层统一乘入，避免 P0/P1/P3 多重季节叠加。</p>
 */
@Component
public class SeasonFactorEngine {

    public static final String CALC_VERSION = "v1.0.0-p3-season-factor";

    static final double CLAMP_MIN = 0.5;
    static final double CLAMP_MAX = 2.0;

    /** 季节系数结果 */
    public static class SeasonFactor {
        /** 生效系数（乘到 30 天需求 / 日均上） */
        public BigDecimal effFactor = BigDecimal.ONE;
        /** 到货窗口加权系数 S（未乘 λ） */
        public BigDecimal windowS = BigDecimal.ONE;
        /** 全年均值 w̄（已配置月份） */
        public BigDecimal meanWeight;
        /** 生效强度 λ（低基数折半后） */
        public BigDecimal effectiveIntensity = BigDecimal.ZERO;
        /** 中文说明（供前端 reason 展示） */
        public String detail = "无季节权重,系数=1";
    }

    /**
     * 计算到货窗口季节系数。
     *
     * @param weights    12 月权重（索引 0~11 对应 w1~w12；null 表示该月未配置）
     * @param today      今天
     * @param arriveDate 预计到货日
     * @param coverDays  目标覆盖天数（补的货覆盖到货后多少天）
     * @param intensity  季节强度 λ（0~1，来自 t_replenish_config.season_intensity）
     * @param lowBase    低基数/低置信度（λ 折半，防止小样本乘季节失真）
     */
    public SeasonFactor seasonFactor(int[] weights, Date today, Date arriveDate,
                                     int coverDays, double intensity, boolean lowBase) {
        SeasonFactor r = new SeasonFactor();
        if (coverDays < 1) coverDays = 1;

        // 全年均值（仅已配置月份）
        int sum = 0, cnt = 0;
        if (weights != null) {
            for (int m = 0; m < 12; m++) {
                if (weights[m] > 0) { sum += weights[m]; cnt++; }
            }
        }
        if (cnt == 0 || sum <= 0) {
            r.detail = "无季节权重(W1~W12未配置),系数=1";
            return r;
        }
        double mean = (double) sum / cnt;
        r.meanWeight = BigDecimal.valueOf(mean).setScale(2, RoundingMode.HALF_UP);

        // 月指数 f_m（缺失月按中性 1）
        double[] fm = new double[12];
        for (int m = 0; m < 12; m++) {
            if (weights[m] <= 0) { fm[m] = 1.0; continue; }
            fm[m] = clamp(weights[m] / mean, CLAMP_MIN, CLAMP_MAX);
        }

        // 到货窗口逐日加权
        Calendar cal = Calendar.getInstance();
        cal.setTime(arriveDate);
        double acc = 0;
        for (int d = 0; d < coverDays; d++) {
            int month = cal.get(Calendar.MONTH); // 0~11
            acc += fm[month];
            cal.add(Calendar.DATE, 1);
        }
        double windowS = acc / coverDays;
        r.windowS = BigDecimal.valueOf(windowS).setScale(4, RoundingMode.HALF_UP);

        // 强度 λ：低基数折半
        double lambda = lowBase ? intensity * 0.5 : intensity;
        if (lambda < 0) lambda = 0;
        if (lambda > 1) lambda = 1;
        r.effectiveIntensity = BigDecimal.valueOf(lambda).setScale(2, RoundingMode.HALF_UP);

        double eff = 1 + (windowS - 1) * lambda;
        eff = clamp(eff, CLAMP_MIN, CLAMP_MAX);
        r.effFactor = BigDecimal.valueOf(eff).setScale(4, RoundingMode.HALF_UP);

        String dir = eff > 1.0001 ? "放大" : (eff < 0.9999 ? "收缩" : "不变");
        r.detail = "到货窗口季节系数×" + r.effFactor.stripTrailingZeros().toPlainString()
                + "(窗口均值S=" + r.windowS.stripTrailingZeros().toPlainString()
                + ",全年均值w̄=" + r.meanWeight.stripTrailingZeros().toPlainString()
                + ",强度λ=" + r.effectiveIntensity.stripTrailingZeros().toPlainString()
                + (lowBase ? ",低基数λ折半" : "") + "," + dir + ")";
        return r;
    }

    private static double clamp(double v, double lo, double hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }
}
