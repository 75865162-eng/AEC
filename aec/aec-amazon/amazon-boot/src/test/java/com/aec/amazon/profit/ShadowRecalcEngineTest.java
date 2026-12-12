package com.aec.amazon.profit;

import com.aec.amazon.profit.engine.ShadowRecalcEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/** D7 影子重算差异引擎单测。 */
class ShadowRecalcEngineTest {

    private final ShadowRecalcEngine engine = new ShadowRecalcEngine();

    @Test
    void oldFakeProfitBecomesNeedsData() {
        ShadowRecalcEngine.Input in = new ShadowRecalcEngine.Input();
        in.sku = "X1";
        in.marketplace = "US";
        in.oldGrossProfit = new BigDecimal("8.76");       // 旧口径虚假利润
        in.newGrossProfit = null;                          // 新口径 NULL
        in.missingItems = Arrays.asList("ad_fee", "purchase_cost");

        ShadowRecalcEngine.DiffRow r = engine.compare(in);
        assertEquals(ShadowRecalcEngine.VERDICT_NEEDS_DATA, r.verdict);
        assertEquals(0, new BigDecimal("8.76").compareTo(r.gap));
    }

    @Test
    void bothNullIsSame() {
        ShadowRecalcEngine.Input in = new ShadowRecalcEngine.Input();
        in.oldGrossProfit = null;
        in.newGrossProfit = null;
        in.missingItems = Collections.emptyList();
        assertEquals(ShadowRecalcEngine.VERDICT_SAME, engine.compare(in).verdict);
    }

    @Test
    void numericDifferenceIsDiff() {
        ShadowRecalcEngine.Input in = new ShadowRecalcEngine.Input();
        in.oldGrossProfit = new BigDecimal("10");
        in.newGrossProfit = new BigDecimal("8");
        in.missingItems = Collections.emptyList();
        ShadowRecalcEngine.DiffRow r = engine.compare(in);
        assertEquals(ShadowRecalcEngine.VERDICT_DIFF, r.verdict);
        assertEquals(0, new BigDecimal("2").compareTo(r.gap));
    }

    @Test
    void summaryCounts() {
        ShadowRecalcEngine.Input a = new ShadowRecalcEngine.Input();
        a.oldGrossProfit = new BigDecimal("5"); a.newGrossProfit = null;
        a.missingItems = Arrays.asList("ad_fee");
        ShadowRecalcEngine.Input b = new ShadowRecalcEngine.Input();
        b.oldGrossProfit = new BigDecimal("3"); b.newGrossProfit = new BigDecimal("3");
        b.missingItems = Collections.emptyList();

        String s = engine.summarize(Arrays.asList(engine.compare(a), engine.compare(b)));
        assertTrue(s.contains("newNeedsData=1"));
        assertTrue(s.contains("same=1"));
        assertTrue(s.contains("absGapSum=5"));
    }
}
