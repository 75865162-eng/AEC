package com.aec.amazon.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.aec.amazon.inventory.pojo.vo.ReplenishResultVo;
import com.aec.amazon.inventory.service.ReplenishParentAggregator;

/**
 * 父SKU聚合单元测试：可加指标求和、率值重算、状态取最严、计划状态全量口径。
 */
class ReplenishParentAggregatorTest {

    private ReplenishResultVo row(long id, String parent, String msku, int sales30, String avg,
                                  int fba, int inbound, int finalQty, String priority, String plan) {
        ReplenishResultVo r = new ReplenishResultVo();
        r.setId(id);
        r.setShopid("S1");
        r.setMarketplaceid("US");
        r.setParentAsin(parent);
        r.setParentMsku(parent);
        r.setMsku(msku);
        r.setSku(msku);
        r.setSalesMonth(sales30);
        r.setSalesSeven(sales30 / 4);
        r.setSalesFifteen(sales30 / 2);
        r.setAvgSales(new BigDecimal(avg));
        r.setSeasonFactor(new BigDecimal("1.2"));
        r.setHistCoef(new BigDecimal("1.1"));
        r.setFbaAvailable(fba);
        r.setFbaInboundWorking(inbound);
        r.setFbaReserved(0);
        r.setInventoryPosition(fba + inbound);
        r.setFinalQty(finalQty);
        r.setSuggestQty(finalQty);
        r.setPriority(priority);
        r.setPlanStatus(plan);
        r.setDataEnough(Boolean.TRUE);
        return r;
    }

    @Test
    void aggregatesAdditiveAndRecomputesRate() {
        ReplenishParentAggregator agg = new ReplenishParentAggregator();
        List<ReplenishResultVo> rows = new ArrayList<>(Arrays.asList(
                row(1, "P1", "C1", 60, "2.0", 30, 10, 40, "中", "已加入计划"),
                row(2, "P1", "C2", 30, "1.0", 20, 5, 0, "紧急", "待处理"),
                row(3, "P2", "C3", 10, "0.5", 5, 0, 0, "无需补货", "待处理")
        ));
        List<ReplenishResultVo> out = agg.aggregate(rows);
        assertEquals(2, out.size());

        ReplenishResultVo p1 = out.get(0);
        assertEquals("P1", p1.getParentMsku());
        assertEquals("P1", p1.getParentAsin());
        assertEquals("P1", p1.getAsin());
        assertEquals(2, p1.getChildCount());
        assertEquals(2, p1.getChildren().size());
        assertEquals("C|1", p1.getChildren().get(0).getRowKey());
        assertNull(p1.getChildren().get(0).getChildren());
        assertEquals(Arrays.asList(1L, 2L), p1.getChildIds());
        assertEquals(90, p1.getSalesMonth());
        assertEquals(0, new BigDecimal("3.0").compareTo(p1.getAvgSales()));
        assertEquals(50, p1.getFbaAvailable());
        assertEquals(15, p1.getFbaInboundWorking());
        assertEquals(65, p1.getInventoryPosition());
        assertEquals(40, p1.getFinalQty());
        // 覆盖天数 = 库存位置 ÷ 加权日均 = 65 / 3.0 ≈ 21.7
        assertEquals(0, new BigDecimal("21.7").compareTo(p1.getCoverDays()));
        // 最严格优先级（紧急） + 计划状态非全部已加入 → 待处理
        assertEquals("紧急", p1.getPriority());
        assertEquals("待处理", p1.getPlanStatus());
        assertTrue(p1.getReason().startsWith("父SKU聚合（2 个子SKU）"));
        // 默认回退自身 msku 作为父SKU
        ReplenishResultVo p2 = out.get(1);
        assertEquals("P2", p2.getParentMsku());
        assertEquals(1, p2.getChildCount());
    }

    @Test
    void nullsStayNullAndMissingParentFallsBackToMsku() {
        ReplenishParentAggregator agg = new ReplenishParentAggregator();
        ReplenishResultVo a = row(10, null, "ONLY", 0, "0", 0, 0, 0, null, "待处理");
        a.setAvgSales(BigDecimal.ZERO);
        List<ReplenishResultVo> out = agg.aggregate(Arrays.asList(a));
        assertEquals(1, out.size());
        assertEquals("ONLY", out.get(0).getMsku());
        assertNull(out.get(0).getCoverDays());
        assertNull(out.get(0).getStockoutDate());
    }
}
