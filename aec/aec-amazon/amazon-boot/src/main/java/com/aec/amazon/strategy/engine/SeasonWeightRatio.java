package com.aec.amazon.strategy.engine;

/**
 * 淡旺季权重比（v3：权重直接按比值放大销量，不再使用固定上限/低基数特殊限制）。
 *
 * <p>口径（2026-12-18 用户确认）：</p>
 * <ul>
 *   <li>淡旺季权重比 R = 到货月权重 ÷ 当前月权重；例：当月权重 10、近30天实际销量 50、到货月权重 50 → R=5 → 销量目标 250；</li>
 *   <li>权重范围 10~100，系数范围 1~10 倍：R&lt;1 时按 1 计，R&gt;10 时按 10 计；</li>
 *   <li>任一月权重缺失/≤0 → R=1（不调整）。</li>
 * </ul>
 * <p>P0 补货主引擎与 P3 三场景共用此唯一定义。</p>
 */
public final class SeasonWeightRatio {

    /** 系数下限：权重只放大，不缩小。 */
    public static final double MIN_RATIO = 1.0;
    /** 系数上限：权重 10~100 对应最大 10 倍。 */
    public static final double MAX_RATIO = 10.0;

    private SeasonWeightRatio() {}

    /**
     * @param w12          12 个月权重（下标 0=1月 ... 11=12月）；为空返回 1
     * @param currentMonth 当前月 1~12
     * @param targetMonth  到货月 1~12
     */
    public static double ratio(int[] w12, int currentMonth, int targetMonth) {
        if (w12 == null || currentMonth < 1 || currentMonth > 12 || targetMonth < 1 || targetMonth > 12) return 1.0;
        int cw = w12[currentMonth - 1];
        int tw = w12[targetMonth - 1];
        if (cw <= 0 || tw <= 0) return 1.0;
        double r = (double) tw / (double) cw;
        if (r <= MIN_RATIO) return MIN_RATIO;
        if (r > MAX_RATIO) return MAX_RATIO;
        return r;
    }
}
