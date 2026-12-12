package com.aec.amazon.profit;

import com.aec.amazon.profit.engine.ProfitEngineResult;
import com.aec.amazon.profit.engine.UniformProfitEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 统一利润引擎 NEEDS_DATA 口径单测（用户2026-12-12确认）。
 *
 * <p>核心口径：任一必需成本项（广告/仓储/采购/头程/财务费用）缺失时，
 * 毛利润与毛利率本身必须为 null（展示 --/NEEDS_DATA），绝不用 0 代入算出看似完整的毛利率。</p>
 */
public class UniformProfitEngineNeedsDataTest {

    private final UniformProfitEngine engine = new UniformProfitEngine();

    /** 全部成本项齐备的完整样本 */
    private ProfitEngineResult full() {
        ProfitEngineResult r = new ProfitEngineResult();
        r.setSalesIncome(new BigDecimal("100"));
        r.setPlatformFee(new BigDecimal("10"));
        r.setRefundFee(new BigDecimal("2"));
        r.setAdFee(new BigDecimal("8"));
        r.setStorageFee(new BigDecimal("5"));
        r.setPurchaseCost(new BigDecimal("30"));
        r.setInboundCost(new BigDecimal("10"));
        r.setCustomFee(new BigDecimal("3"));
        return r;
    }

    @Test
    public void allCostsCollected_producesRealMargin() {
        ProfitEngineResult r = engine.calculate(full());
        // 毛利润 = 100 - (10+2+8+5+30+10+3) = 32
        assertEquals(0, new BigDecimal("32").compareTo(r.getGrossProfit()));
        // 毛利率 = 32/100*100 = 32
        assertEquals(0, new BigDecimal("32.00000000").compareTo(r.getGrossMargin()));
        assertEquals(0, new BigDecimal("100.00").compareTo(r.getDataCompleteness()));
        assertTrue(r.getMissingItems().isEmpty());
        assertFalse(r.isEstimated());
        assertEquals(UniformProfitEngine.CALC_VERSION, r.getCalcVersion());
        assertEquals(ProfitEngineResult.STATUS_COMPLETE, r.getDataStatus());
    }

    @Test
    public void missingPurchaseCost_grossProfitIsNeedsData() {
        ProfitEngineResult r = full();
        r.setPurchaseCost(null); // 采购成本缺失
        engine.calculate(r);
        assertNull(r.getGrossProfit(), "采购成本缺失时毛利润必须为 NEEDS_DATA(null)");
        assertNull(r.getGrossMargin(), "采购成本缺失时毛利率必须为 NEEDS_DATA(null)");
        assertTrue(r.isEstimated());
        assertEquals(1, r.getMissingItems().size());
        assertTrue(r.getMissingItems().contains(ProfitEngineResult.ITEM_PURCHASE_COST));
        // 完整率 = 4/5 = 80
        assertEquals(0, new BigDecimal("80.00").compareTo(r.getDataCompleteness()));
        assertEquals(ProfitEngineResult.STATUS_NEEDS_DATA, r.getDataStatus());
    }

    @Test
    public void allCostsMissing_grossProfitIsNeedsData() {
        ProfitEngineResult r = full();
        r.setAdFee(null); r.setStorageFee(null); r.setPurchaseCost(null);
        r.setInboundCost(null); r.setCustomFee(null);
        engine.calculate(r);
        assertNull(r.getGrossProfit());
        assertNull(r.getGrossMargin());
        assertEquals(5, r.getMissingItems().size());
        assertEquals(0, new BigDecimal("0.00").compareTo(r.getDataCompleteness()));
    }

    @Test
    public void zeroSalesIncome_marginIsNull_evenWhenCostsComplete() {
        ProfitEngineResult r = full();
        r.setSalesIncome(BigDecimal.ZERO);
        engine.calculate(r);
        // 成本齐备但收入为0：毛利率 null（展示 --），毛利本身仍按公式算出（可能为负）
        assertNull(r.getGrossMargin());
        assertEquals(ProfitEngineResult.STATUS_NOT_APPLICABLE, r.getDataStatus());
    }

    @Test
    public void nullInput_returnsNull_noStatus() {
        assertNull(engine.calculate(null), "null 输入应安全返回 null（INVALID 语境，由调用方标注）");
    }

    @Test
    public void calcVersionReflectsNeedsDataCaliber() {
        assertTrue(UniformProfitEngine.CALC_VERSION.contains("needsdata"),
                "引擎版本应体现 NEEDS_DATA 口径，便于新旧结果区分");
    }
}
