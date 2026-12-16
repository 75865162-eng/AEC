package com.aec.amazon.strategy;

import com.aec.amazon.strategy.engine.HistorySeasonEngine;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 历史同期销量叠加层引擎单测（v2.0 §4 口径，用户2026-12-17定稿）。 */
class HistorySeasonEngineTest {

    private final HistorySeasonEngine engine = new HistorySeasonEngine();

    /** 真实整十权重样本 B0FKSYV6W8。 */
    private int[] weights() {
        return new int[]{70, 80, 80, 90, 100, 100, 100, 90, 80, 80, 70, 70};
    }

    /** 构造去年12个月月销；指定月可覆盖。 */
    private List<HistorySeasonEngine.MonthSale> yearSales(int overrideMonth, int overrideQty) {
        List<HistorySeasonEngine.MonthSale> list = new ArrayList<>();
        int[] base = {80,70,90,100,100,110,120,110,90,85,75,70}; // 全年合计1000
        int yearDays = 365;
        for (int m = 1; m <= 12; m++) {
            int q = (m == overrideMonth) ? overrideQty : base[m-1];
            list.add(new HistorySeasonEngine.MonthSale(m, q, java.time.YearMonth.of(2026, m).lengthOfMonth()));
        }
        return list;
    }

    @Test
    void fullHistory_producesValidCoefNearOneForNormalWindow() {
        // 目标月5月，窗口5/6/7；历史与季节表接近 → 系数≈1
        HistorySeasonEngine.Result r = engine.compute(yearSales(5,100), weights(), 5, 3, 0.20, true, true, true);
        assertEquals(HistorySeasonEngine.S_VALID, r.status);
        assertNotNull(r.histIndex);
        assertNotNull(r.sysIndex);
        assertTrue(r.histCoef >= 0.70 && r.histCoef <= 1.30);
    }

    @Test
    void promoMonth_ups_weightCoef() {
        // 7月促销暴涨：历史指数高于系统指数 → 系数>1
        HistorySeasonEngine.Result normal = engine.compute(yearSales(7,120), weights(), 7, 3, 0.20, true, true, true);
        HistorySeasonEngine.Result promo  = engine.compute(yearSales(7,600), weights(), 7, 3, 0.20, true, true, true);
        assertTrue(promo.histIndex > normal.histIndex, "促销年历史指数应上升");
        assertTrue(promo.histCoef > normal.histCoef, "促销年叠加系数应上修");
        assertTrue(promo.histCoef <= 1.30, "系数不得越过上限");
    }

    @Test
    void clampBounds_areRespected() {
        HistorySeasonEngine.Result high = engine.compute(yearSales(5,5000), weights(), 5, 3, 0.20, true, true, true);
        assertEquals(1.30, high.histCoef, 0.0001, "极端高历史应钳制到1.30");
    }

    @Test
    void noHistory_fallsBackToOne() {
        HistorySeasonEngine.Result r = engine.compute(new ArrayList<>(), weights(), 5, 3, 0.20, true, true, true);
        assertEquals(1.0, r.histCoef, 0.0001);
        assertEquals(HistorySeasonEngine.S_NO_YEAR, r.status);
    }

    @Test
    void zeroYearSales_fallsBackToOne() {
        List<HistorySeasonEngine.MonthSale> zero = new ArrayList<>();
        for (int m=1;m<=12;m++) zero.add(new HistorySeasonEngine.MonthSale(m,0,30));
        HistorySeasonEngine.Result r = engine.compute(zero, weights(), 5, 3, 0.20, true, true, true);
        assertEquals(1.0, r.histCoef, 0.0001);
        assertEquals(HistorySeasonEngine.S_NO_YEAR, r.status);
    }

    @Test
    void zeroWindow_fallsBackToOne() {
        // 窗口月份全部0，但全年有销量 → ZERO_HISTORY_UNVERIFIED
        List<HistorySeasonEngine.MonthSale> sales = yearSales(5,100);
        for (HistorySeasonEngine.MonthSale ms : sales) if (ms.month==5||ms.month==6||ms.month==7) {}
        // 重新构造：把5/6/7设为0
        List<HistorySeasonEngine.MonthSale> zeroWin = new ArrayList<>();
        int[] base={80,70,90,100,0,0,0,110,90,85,75,70};
        for(int m=1;m<=12;m++) zeroWin.add(new HistorySeasonEngine.MonthSale(m,base[m-1],30));
        HistorySeasonEngine.Result r = engine.compute(zeroWin, weights(), 5, 3, 0.20, true, true, true);
        assertEquals(1.0, r.histCoef, 0.0001);
        assertEquals(HistorySeasonEngine.S_ZERO_WIN, r.status);
    }

    @Test
    void partialHistory_fallsBackToOne() {
        List<HistorySeasonEngine.MonthSale> partial = new ArrayList<>();
        for (int m=1;m<=12;m++) if (m!=7) partial.add(new HistorySeasonEngine.MonthSale(m,100,30)); // 缺7月
        HistorySeasonEngine.Result r = engine.compute(partial, weights(), 5, 3, 0.20, true, true, true);
        assertEquals(1.0, r.histCoef, 0.0001);
        assertEquals(HistorySeasonEngine.S_PARTIAL, r.status);
    }

    @Test
    void mismatchAndCrossShop_alwaysOne() {
        assertEquals(1.0, engine.compute(yearSales(5,100), weights(), 5,3,0.20,false,true,true).histCoef,0.0001);
        assertEquals(HistorySeasonEngine.S_SKU_MISMATCH, engine.compute(yearSales(5,100), weights(), 5,3,0.20,false,true,true).status);
        assertEquals(1.0, engine.compute(yearSales(5,100), weights(), 5,3,0.20,true,false,true).histCoef,0.0001);
        assertEquals(HistorySeasonEngine.S_CROSS_SHOP, engine.compute(yearSales(5,100), weights(), 5,3,0.20,true,false,true).status);
        assertEquals(1.0, engine.compute(yearSales(5,100), weights(), 5,3,0.20,true,true,false).histCoef,0.0001);
    }

    @Test
    void crossYearWindow_wrapsToNextYearMonths() {
        // 当前12月补次年1/2月货：窗口应为12,1,2
        List<Integer> ref = HistorySeasonEngine.refMonthsOf(12, 3);
        assertEquals(3, ref.size());
        assertEquals(12, (int) ref.get(0));
        assertEquals(1, (int) ref.get(1));
        assertEquals(2, (int) ref.get(2));
    }

    @Test
    void zeroAlpha_keepsCoefAtOne() {
        // α=0 → 系数恒为1（关闭历史影响的数学等价）
        HistorySeasonEngine.Result r = engine.compute(yearSales(7,600), weights(), 7, 3, 0.0, true, true, true);
        assertEquals(1.0, r.histCoef, 0.0001);
    }
}
