package com.aec.amazon.strategy;

import com.aec.amazon.strategy.engine.FbaInventorySplitEngine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** D12 FBA即时/模拟分列引擎单测。 */
class FbaInventorySplitEngineTest {

    private final FbaInventorySplitEngine engine = new FbaInventorySplitEngine();

    @Test
    void immediateAvailableExcludesReservedAndInbound() {
        FbaInventorySplitEngine.Input in = new FbaInventorySplitEngine.Input();
        in.fulfillable = 100;
        in.reservedFcTransfer = 5;
        in.reservedFcProcessing = 3;
        in.reservedCustomerOrder = 7;
        in.inboundShipped = 20;
        in.inboundReceiving = 10;
        in.unfulfillable = 4;
        in.researching = 2;
        in.inboundConfirmedArrived = false;

        FbaInventorySplitEngine.Result r = engine.evaluate(in);
        assertEquals(FbaInventorySplitEngine.STATUS_OK, r.status);
        assertEquals(100, r.immediateAvailable);           // 即时可售仅 fulfillable
        assertEquals(15, r.reservedTotal);                 // 5+3+7 独立列示
        assertEquals(30, r.inboundTotal);                  // 20+10 在途独立列示
        assertEquals(4, r.unfulfillableTotal);
        assertEquals(2, r.researchingTotal);
        assertEquals(100, r.replenishAvailable);           // 未确认到货 -> 在途不进模拟
    }

    @Test
    void replenishIncludesConfirmedArrivedInboundOnly() {
        FbaInventorySplitEngine.Input in = new FbaInventorySplitEngine.Input();
        in.fulfillable = 100;
        in.inboundShipped = 20;
        in.inboundReceiving = 10;
        in.inboundConfirmedArrived = true;

        FbaInventorySplitEngine.Result r = engine.evaluate(in);
        assertEquals(130, r.replenishAvailable);           // 100 + 30 已确认到货在途
        assertEquals(100, r.immediateAvailable);           // 即时可售不变，二者分列
    }

    @Test
    void missingFulfillableIsNeedsData() {
        FbaInventorySplitEngine.Input in = new FbaInventorySplitEngine.Input();
        in.fulfillable = null;
        in.inboundShipped = 50;

        FbaInventorySplitEngine.Result r = engine.evaluate(in);
        assertEquals(FbaInventorySplitEngine.STATUS_NEEDS_DATA, r.status);
        assertTrue(r.missingItems.contains("fulfillable"));
        assertNull(r.immediateAvailable);
    }

    @Test
    void coverMonthsShowsBothAngles() {
        FbaInventorySplitEngine.Input in = new FbaInventorySplitEngine.Input();
        in.fulfillable = 100;
        in.inboundShipped = 50;
        in.inboundConfirmedArrived = true;
        FbaInventorySplitEngine.Result r = engine.evaluate(in);

        String cov = engine.coverMonths(r, 50);
        assertTrue(cov.contains("immediate=2"));            // 100/50=2
        assertTrue(cov.contains("replenish=3"));            // 150/50=3
        assertEquals(FbaInventorySplitEngine.STATUS_NEEDS_DATA, engine.coverMonths(r, 0));
    }
}
