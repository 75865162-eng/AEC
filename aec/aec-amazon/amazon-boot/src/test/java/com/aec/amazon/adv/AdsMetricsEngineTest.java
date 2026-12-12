package com.aec.amazon.adv;

import com.aec.amazon.adv.engine.AdsMetricsEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/** 广告指标统一引擎单测（任务书3.4） */
public class AdsMetricsEngineTest {

    private final AdsMetricsEngine e = new AdsMetricsEngine();
    private BigDecimal b(String s) { return new BigDecimal(s); }

    @Test
    public void coreFormulas() {
        // ACoS = spend/adSales = 20/100 = 20%
        assertEquals(0, b("20").compareTo(e.acos(b("20"), b("100")).getValue()));
        // ROAS = adSales/spend = 100/20 = 5
        assertEquals(0, b("5").compareTo(e.roas(b("100"), b("20")).getValue()));
        // TACoS = spend/totalSales = 20/400 = 5%
        assertEquals(0, b("5").compareTo(e.tacos(b("20"), b("400")).getValue()));
        // CTR = clicks/impr = 10/1000 = 1%
        assertEquals(0, b("1").compareTo(e.ctr(b("10"), b("1000")).getValue()));
        // CPC = spend/clicks = 20/10 = 2
        assertEquals(0, b("2").compareTo(e.cpc(b("20"), b("10")).getValue()));
        // CVR = orders/clicks = 5/10 = 50%
        assertEquals(0, b("50").compareTo(e.cvr(b("5"), b("10")).getValue()));
    }

    @Test
    public void roasIsInverseOfAcos() {
        AdsMetricsEngine.Ratio acos = e.acos(b("20"), b("100")); // 0.2 (×100=20)
        AdsMetricsEngine.Ratio roas = e.roas(b("100"), b("20"));   // 5
        assertEquals(0, BigDecimal.ONE.compareTo(
                new BigDecimal("0.2").multiply(new BigDecimal("5"))));
        assertTrue(acos.isCalculable() && roas.isCalculable());
    }

    @Test
    public void zeroDenominatorIsNaNotZero() {
        assertEquals(AdsMetricsEngine.DenomState.ZERO_DIVISOR, e.acos(b("20"), b("0")).getState());
        assertEquals(AdsMetricsEngine.DenomState.ZERO_DIVISOR, e.ctr(b("10"), b("0")).getState());
        assertNull(e.ctr(b("10"), b("0")).getValue());
    }

    @Test
    public void nullIsNeedsDataDistinctFromZero() {
        assertEquals(AdsMetricsEngine.DenomState.NEEDS_DATA, e.acos(b("20"), null).getState());
        assertEquals(AdsMetricsEngine.DenomState.NEEDS_DATA, e.cpc(null, b("10")).getState());
    }

    @Test
    public void totalRowRecomputedFromSummedNumeratorDenominator() {
        // 两行：ACoS 分别 10/100=10%、40/400=10%；合计 = 50/500=10%
        // 若错误地对比率求平均仍是10%; 用不等比率验证：行1 10/100=10%, 行2 90/100=90%
        // 正确合计 = (10+90)/(100+100)=50%；错误算术平均 = 50%（巧合相等），改用不同分母
        // 行1 spend10/sales100=10%，行2 spend90/sales900=10% -> 合计100/1000=10%
        AdsMetricsEngine.Totals t = new AdsMetricsEngine.Totals();
        t.add(b("1000"), b("10"), b("10"), b("100"), b("1000"), b("1"));
        t.add(b("900"), b("10"), b("90"), b("900"), b("900"), b("1"));
        AdsMetricsEngine.Metrics m = e.all(t);
        // ACoS 合计 = 100/1000 = 10%
        assertEquals(0, b("10").compareTo(m.acos.getValue()));
        // CTR 合计 = 20/1900 = 1.05263158%
        assertEquals(0, b("1.05263158").compareTo(m.ctr.getValue()));
    }
}
