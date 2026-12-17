package com.aec.amazon.replenish3;

import com.aec.amazon.replenish3.engine.SeasonFactorEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Calendar;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

/** 季节系数引擎单测：验证「填写的淡旺季权重 → 到货窗口需求系数」换算正确。 */
public class SeasonFactorEngineTest {

    private final SeasonFactorEngine engine = new SeasonFactorEngine();

    private Date date(int y, int m, int d) {
        Calendar c = Calendar.getInstance(); c.clear(); c.set(y, m - 1, d); return c.getTime();
    }

    private int[] weights(int w1, int wOthers) {
        int[] a = new int[12];
        a[0] = w1;
        for (int i = 1; i < 12; i++) a[i] = wOthers;
        return a;
    }

    @Test
    public void peak_month_amplifies_demand() {
        // 1月权重100、其余50：到货窗口全在1月 → 应放大
        SeasonFactorEngine.SeasonFactor f = engine.seasonFactor(
                weights(100, 50), date(2026, 1, 1), date(2026, 1, 1), 31, 0.8, false);
        // mean=54.17, f1=1.846, S=1.846, eff=1+0.846*0.8=1.677
        assertTrue(f.effFactor.doubleValue() > 1.6 && f.effFactor.doubleValue() < 1.7,
                "旺季应放大,实际 " + f.effFactor);
    }

    @Test
    public void low_month_shrinks_demand() {
        // 1月权重20、其余80：到货窗口在1月淡季 → 收缩
        SeasonFactorEngine.SeasonFactor f = engine.seasonFactor(
                weights(20, 80), date(2026, 1, 1), date(2026, 1, 1), 31, 0.8, false);
        // mean=75, f1=clamp(0.267,0.5,2)=0.5, S=0.5, eff=1-0.5*0.8=0.6
        assertEquals(0, new BigDecimal("0.6").compareTo(f.effFactor), "淡季应收缩,实际 " + f.effFactor);
    }

    @Test
    public void neutral_weights_no_change() {
        // 全年全100 → 中性不放大不缩小
        SeasonFactorEngine.SeasonFactor f = engine.seasonFactor(
                weights(100, 100), date(2026, 1, 1), date(2026, 1, 1), 31, 0.8, false);
        assertEquals(0, BigDecimal.ONE.compareTo(f.effFactor), "中性权重系数应为1,实际 " + f.effFactor);
    }

    @Test
    public void no_weights_no_change() {
        // 无权重（全0）→ 系数=1 退化
        SeasonFactorEngine.SeasonFactor f = engine.seasonFactor(
                weights(0, 0), date(2026, 1, 1), date(2026, 1, 1), 31, 0.8, false);
        assertEquals(0, BigDecimal.ONE.compareTo(f.effFactor));
    }

    @Test
    public void low_base_halves_intensity() {
        // 低基数：λ 折半 → 放大力度减半
        SeasonFactorEngine.SeasonFactor normal = engine.seasonFactor(
                weights(100, 50), date(2026, 1, 1), date(2026, 1, 1), 31, 0.8, false);
        SeasonFactorEngine.SeasonFactor lowBase = engine.seasonFactor(
                weights(100, 50), date(2026, 1, 1), date(2026, 1, 1), 31, 0.8, true);
        assertTrue(lowBase.effFactor.doubleValue() < normal.effFactor.doubleValue(),
                "低基数应减小放大力度");
        assertEquals(0, new BigDecimal("0.4").compareTo(lowBase.effectiveIntensity),
                "低基数强度应折半为0.4,实际 " + lowBase.effectiveIntensity);
    }

    @Test
    public void intensity_zero_no_change() {
        // 强度=0（季节关闭）→ 系数=1
        SeasonFactorEngine.SeasonFactor f = engine.seasonFactor(
                weights(100, 50), date(2026, 1, 1), date(2026, 1, 1), 31, 0.0, false);
        assertEquals(0, BigDecimal.ONE.compareTo(f.effFactor));
    }

    @Test
    public void window_spanning_two_months_weighted_by_days() {
        // 1月权重100、2月权重50：窗口跨1月后半月+2月前半月 → 窗口均值介于两者之间
        SeasonFactorEngine.SeasonFactor f = engine.seasonFactor(
                weights(100, 50), date(2026, 1, 20), date(2026, 1, 20), 30, 0.8, false);
        // S 应在 f2(0.923) 与 f1(1.846) 之间；eff 在 1.0~1.677 之间
        assertTrue(f.windowS.doubleValue() > 0.9 && f.windowS.doubleValue() < 1.85,
                "跨月窗口系数应在两月系数之间,实际 " + f.windowS);
    }
}
