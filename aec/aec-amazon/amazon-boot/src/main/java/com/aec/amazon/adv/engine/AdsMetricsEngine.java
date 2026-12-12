package com.aec.amazon.adv.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 广告指标统一计算引擎（终极任务书 3.4）。
 *
 * <p>统一口径（不可变更）：
 * <ul>
 *   <li>CTR  = clicks / impressions</li>
 *   <li>CPC  = spend / clicks</li>
 *   <li>CVR  = orders / clicks</li>
 *   <li>ACoS = spend / adSales</li>
 *   <li>ROAS = adSales / spend</li>
 *   <li>TACoS= spend / totalSales</li>
 * </ul>
 * 分母为0 → N/A；无数据(null) → NEEDS_DATA；不适用 → N/A，三者区分（任务书3.4第4条）。
 * 合计行必须用汇总分子/分母重算，禁止对各行比率求平均（第5/6条）。
 * adSales 不重复计入 totalSales（第7条）；毛利率分母固定 salesIncome（D13）。
 */
public final class AdsMetricsEngine {

    private static final int SCALE = 8;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /** 分母状态：区分零分母、无数据、不适用 */
    public enum DenomState { OK, ZERO_DIVISOR, NEEDS_DATA, NOT_APPLICABLE }

    /** 比率结果：值与状态，展示层按状态显示 N/A / -- / 数值 */
    public static final class Ratio {
        private final BigDecimal value;   // 百分数（CTR/CVR/ACoS/ROAS/TACoS ×100）
        private final DenomState state;
        Ratio(BigDecimal value, DenomState state) { this.value = value; this.state = state; }
        public BigDecimal getValue() { return value; }
        public DenomState getState() { return state; }
        public boolean isCalculable() { return state == DenomState.OK; }
    }

    /** 原始累计量（合计行先累加这些，再调用比率方法） */
    public static final class Totals {
        public BigDecimal impressions = BigDecimal.ZERO;
        public BigDecimal clicks = BigDecimal.ZERO;
        public BigDecimal spend = BigDecimal.ZERO;
        public BigDecimal adSales = BigDecimal.ZERO;
        public BigDecimal totalSales = BigDecimal.ZERO;
        public BigDecimal orders = BigDecimal.ZERO;

        public Totals add(BigDecimal imp, BigDecimal clk, BigDecimal sp, BigDecimal ads,
                          BigDecimal ts, BigDecimal ord) {
            impressions = nz(impressions, imp);
            clicks = nz(clicks, clk);
            spend = nz(spend, sp);
            adSales = nz(adSales, ads);
            totalSales = nz(totalSales, ts);
            orders = nz(orders, ord);
            return this;
        }
    }

    /** CTR = clicks/impr ×100 */
    public Ratio ctr(BigDecimal clicks, BigDecimal impressions) {
        return percentRatio(clicks, impressions);
    }

    /** CPC = spend/clicks（金额，不乘100） */
    public Ratio cpc(BigDecimal spend, BigDecimal clicks) {
        return amountRatio(spend, clicks);
    }

    /** CVR = orders/clicks ×100 */
    public Ratio cvr(BigDecimal orders, BigDecimal clicks) {
        return percentRatio(orders, clicks);
    }

    /** ACoS = spend/adSales ×100 */
    public Ratio acos(BigDecimal spend, BigDecimal adSales) {
        return percentRatio(spend, adSales);
    }

    /** ROAS = adSales/spend（倍数，不乘100） */
    public Ratio roas(BigDecimal adSales, BigDecimal spend) {
        return amountRatio(adSales, spend);
    }

    /** TACoS = spend/totalSales ×100（totalSales 不含重复归因的广告销售） */
    public Ratio tacos(BigDecimal spend, BigDecimal totalSales) {
        return percentRatio(spend, totalSales);
    }

    /** 从累计量一次性得到全部指标（合计行专用：先汇总再计算） */
    public Metrics all(Totals t) {
        Metrics m = new Metrics();
        m.ctr = ctr(t.clicks, t.impressions);
        m.cpc = cpc(t.spend, t.clicks);
        m.cvr = cvr(t.orders, t.clicks);
        m.acos = acos(t.spend, t.adSales);
        m.roas = roas(t.adSales, t.spend);
        m.tacos = tacos(t.spend, t.totalSales);
        return m;
    }

    public static final class Metrics {
        public Ratio ctr, cpc, cvr, acos, roas, tacos;
    }

    private Ratio percentRatio(BigDecimal num, BigDecimal den) {
        if (num == null || den == null) return new Ratio(null, DenomState.NEEDS_DATA);
        if (den.compareTo(BigDecimal.ZERO) == 0) return new Ratio(null, DenomState.ZERO_DIVISOR);
        // 先乘100再除法，避免"先按8位截断再乘100"放大截断误差
        BigDecimal pct = num.multiply(HUNDRED).divide(den, SCALE, RoundingMode.HALF_UP);
        return new Ratio(pct, DenomState.OK);
    }

    private Ratio amountRatio(BigDecimal num, BigDecimal den) {
        return divide(num, den);
    }

    private Ratio divide(BigDecimal num, BigDecimal den) {
        if (num == null || den == null) return new Ratio(null, DenomState.NEEDS_DATA);
        if (den.compareTo(BigDecimal.ZERO) == 0) return new Ratio(null, DenomState.ZERO_DIVISOR);
        return new Ratio(num.divide(den, SCALE, RoundingMode.HALF_UP), DenomState.OK);
    }

    private static BigDecimal nz(BigDecimal base, BigDecimal add) {
        return add == null ? base : base.add(add);
    }
}
