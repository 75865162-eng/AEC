package com.aec.amazon.product.sales;

import com.aec.amazon.product.pojo.vo.ProductAnalysisWideVo;
import com.aec.amazon.product.service.impl.SalesProfitBridge;
import com.aec.amazon.profit.engine.sales.SalesProfitEngine;
import com.aec.amazon.profit.engine.sales.SalesProfitResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 销售利润适配桥单测：验证结算分项→统一引擎的映射口径、防重复扣费、采购优先级、缺失不补零、幂等。
 * 全部离线可跑，不依赖 Spring/Nacos/DB。
 */
public class SalesProfitBridgeTest {

    private final SalesProfitBridge bridge = new SalesProfitBridge(new SalesProfitEngine());

    private static BigDecimal bd(String v) { return new BigDecimal(v); }

    /**
     * 典型结算行：
     * setincome=1000（已含佣金/FBA/退款/促销/税，运营层不得再扣）
     * 采购(FIFO)=200，头程=50，广告(分摊)=100，优惠券=20，仓储(分摊月30+长10=40)，
     * 预留=10，本地其他=5，清算=8，VAT=15，赔偿=12，市场费=3。
     *
     * 净销售收入 = setincome1000 + 赔偿12 − VAT15 = 997
     * 商品毛利   = 997 − 采购200 − 头程50 = 747
     * 运营贡献(最终利润) = 747 − 广告100 − 券20 − 仓储40 − (预留10+本地5=15) − 清算8
     *                    − (市场费3 + 其他0) = 747 − 100 − 20 − 40 − 15 − 8 − 3 = 561
     * 最终利润率 = 561/997*100 = 56.26880642
     */
    private ProductAnalysisWideVo full() {
        ProductAnalysisWideVo v = new ProductAnalysisWideVo();
        v.setSku("SKU-1"); v.setAsin("B0TEST"); v.setMarketplacename("Amazon.com");
        v.setSettleIncome(bd("1000"));
        v.setLocalFifoCost(bd("200"));           // FIFO 采购优先
        v.setLocalPrice(bd("180"));              // 物料价（应被 FIFO 覆盖）
        v.setProfitLocalShipmentfee(bd("50"));   // 头程
        v.setShareAdvSpendFee(bd("100"));        // 广告分摊优先
        v.setRptAdvSpendFee(bd("90"));           // 广告报表（应被分摊覆盖）
        v.setShareCouponRedemptionFee(bd("20"));
        v.setShareStorageFee(bd("30"));
        v.setShareLongStorageFee(bd("10"));
        v.setShareReserveFee(bd("10"));
        v.setLocalOtherCost(bd("5"));
        v.setShareDisposalFee(bd("8"));
        v.setProfitVat(bd("15"));
        v.setShareReimbursementFee(bd("12"));    // 赔偿收入加回
        v.setProfitMarketfee(bd("3"));
        return v;
    }

    @Test
    public void finalProfit_operatingContributionCorrect() {
        SalesProfitResult r = bridge.calculate(full());
        assertNotNull(r);
        assertEquals(0, bd("997").compareTo(r.getNetSalesRevenue()), "净收入=setincome+赔偿−VAT");
        assertEquals(0, bd("747").compareTo(r.getProductGrossProfit()), "商品毛利");
        assertEquals(0, bd("561").compareTo(r.getOperatingContributionProfit()), "最终利润=运营贡献利润");
        assertEquals(0, bd("56.26880642").compareTo(r.getOperatingContributionMargin()), "最终利润率");
        assertEquals(SalesProfitResult.STATUS_COMPLETE, r.getOperatingStatus());
    }

    @Test
    public void noDoubleDeduct_commissionFbaRefundPromotionAlreadyInSetincome() {
        // setincome 已含佣金/FBA/退款/促销；即便这些字段无独立传值，也不得二次扣减
        ProductAnalysisWideVo v = full();
        SalesProfitResult r = bridge.calculate(v);
        // 若双扣，最终利润会显著低于 561；此处断言精确值即证明无双扣
        assertEquals(0, bd("561").compareTo(r.getOperatingContributionProfit()));
        // 平台交易费/退款在 breakdown 中应为 0
        assertEquals(0, bd("0").compareTo(r.getBreakdown().get("平台交易费")));
        assertEquals(0, bd("0").compareTo(r.getBreakdown().get("退款及相关")));
    }

    @Test
    public void purchasePriority_fifoBeforeMaterial() {
        // FIFO=200 优先于物料价180：商品毛利应基于 200
        SalesProfitResult r = bridge.calculate(full());
        assertEquals(0, bd("747").compareTo(r.getProductGrossProfit()));
        assertFalse(r.isEstimated(), "FIFO为真实成本，不应标估算");
    }

    @Test
    public void purchaseFallback_materialReferenceMarksEstimated() {
        ProductAnalysisWideVo v = full();
        v.setLocalFifoCost(null); // 无 FIFO，回落物料价180（估算）
        SalesProfitResult r = bridge.calculate(v);
        assertEquals(0, bd("767").compareTo(r.getProductGrossProfit()), "997−180−50=767");
        assertTrue(r.isEstimated(), "物料参考价应标估算");
        assertTrue(r.getEstimatedItems().stream().anyMatch(s -> s.contains("采购")));
    }

    @Test
    public void purchaseMissing_finalProfitNullNotZeroFilled() {
        ProductAnalysisWideVo v = full();
        v.setLocalFifoCost(null);
        v.setLocalPrice(null); // 采购完全缺失
        SalesProfitResult r = bridge.calculate(v);
        assertNull(r.getOperatingContributionProfit(), "采购缺失→最终利润 NEEDS_DATA（null），不补零");
        assertEquals(SalesProfitResult.STATUS_NEEDS_DATA, r.getOperatingStatus());
        assertTrue(r.getMissingItems().contains(SalesProfitResult.ITEM_PURCHASE_COST));
    }

    @Test
    public void noSettlementData_returnsNull() {
        ProductAnalysisWideVo v = new ProductAnalysisWideVo();
        v.setSettleIncome(null);
        assertNull(bridge.calculate(v), "无结算数据返回 null，页面显示缺口");
        assertNull(bridge.calculate(null));
    }

    @Test
    public void applyTo_fillsSingleFinalProfitFields() {
        ProductAnalysisWideVo v = full();
        bridge.applyTo(v, bridge.calculate(v));
        assertEquals(0, bd("561").compareTo(v.getFinalProfit()));
        assertEquals(0, bd("56.26880642").compareTo(v.getFinalMargin()));
        assertNotNull(v.getProfitCalcVersion());
        assertNotNull(v.getNetRevenue());
    }

    @Test
    public void adSpend_shareBeforeRpt() {
        // 广告分摊100 优先于报表90：已由 full() 的 561 结果证明（若用90则利润为571）
        SalesProfitResult r = bridge.calculate(full());
        assertEquals(0, bd("561").compareTo(r.getOperatingContributionProfit()));
    }

    @Test
    public void sameInput_idempotent() {
        SalesProfitResult a = bridge.calculate(full());
        SalesProfitResult b = bridge.calculate(full());
        assertEquals(a.getIdempotencyKey(), b.getIdempotencyKey());
        assertEquals(0, a.getOperatingContributionProfit().compareTo(b.getOperatingContributionProfit()));
    }
}
