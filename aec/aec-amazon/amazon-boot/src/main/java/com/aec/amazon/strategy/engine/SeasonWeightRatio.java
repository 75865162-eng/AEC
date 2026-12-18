package com.aec.amazon.strategy.engine;

/**
 * 淡旺季权重比（v2：取消"季节系数/到货窗口"层，只靠淡旺季权重 W1~W12 直达）。
 *
 * <p>口径（2026-12-18 用户拍板）：</p>
 * <ul>
 *   <li>淡旺季权重比 R = 到货月权重 W(到货月) ÷ 当前月权重 W(当前月)，权重范围 10~100（100=中性）；</li>
 *   <li>任一月权重缺失/≤0 → R=1（不调整）；</li>
 *   <li>风控：R 上限 2.0（与需求预测最大放大倍数一致）；</li>
 *   <li>低基数（近30天销量&lt;30 或 上架≤30天）只降不升：R&gt;1 时取 1。</li>
 * </ul>
 * <p>P0 补货主引擎与 P3 三场景共用此唯一定义。</p>
 */
public final class SeasonWeightRatio {

    /** 单次最大放大倍数（与 DemandForecastEngine.MAX_AMPLIFY 对齐）。 */
    public static final double MAX_RATIO = 2.0;

    private SeasonWeightRatio() {}

    /**
     * @param w12          12 个月权重（下标 0=1月 ... 11=12月）；为空返回 1
     * @param currentMonth 当前月 1~12
     * @param targetMonth  到货月 1~12
     * @param lowBase      是否低基数（只降不升）
     */
    public static double ratio(int[] w12, int currentMonth, int targetMonth, boolean lowBase) {
        if (w12 == null || currentMonth < 1 || currentMonth > 12 || targetMonth < 1 || targetMonth > 12) return 1.0;
        int cw = w12[currentMonth - 1];
        int tw = w12[targetMonth - 1];
        if (cw <= 0 || tw <= 0) return 1.0;
        double r = (double) tw / (double) cw;
        if (r <= 0) return 1.0;
        if (lowBase && r > 1.0) r = 1.0;
        if (r > MAX_RATIO) r = MAX_RATIO;
        return r;
    }
}
