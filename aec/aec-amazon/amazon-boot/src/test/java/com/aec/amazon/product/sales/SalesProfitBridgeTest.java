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
        // 无广告报表真实花费时：广告分摊100 优先于结算快照90：已由 full() 的 561 结果证明（若用90则利润为571）
        SalesProfitResult r = bridge.calculate(full());
        assertEquals(0, bd("561").compareTo(r.getOperatingContributionProfit()));
    }

    /** P0-02 用户裁决：广告费改用广告报表按SKU拆分的同月真实花费 rptAdvSpendLive，
     *  优先于结算分摊与结算快照（快照跑批后低估，实测 959.19 vs 真实 1595.91）。 */
    @Test
    public void adSpend_liveReportBeforeShareAndSnapshot() {
        ProductAnalysisWideVo v = full();
        v.setRptAdvSpendLive(bd("120"));   // 广告报表真实花费（按SKU拆分）
        // full(): 分摊100、快照90；采用真实120后，广告费=120（原100），最终利润=561-20=541
        SalesProfitResult r = bridge.calculate(v);
        assertEquals(0, bd("120").compareTo(r.getBreakdown().get("广告推广费")),
                "广告费应采用广告报表真实花费120，而非分摊100/快照90");
        assertEquals(0, bd("541").compareTo(r.getOperatingContributionProfit()),
                "采用真实广告费后最终利润=原561−(120−100)=541");
    }

    @Test
    public void sameInput_idempotent() {
        SalesProfitResult a = bridge.calculate(full());
        SalesProfitResult b = bridge.calculate(full());
        assertEquals(a.getIdempotencyKey(), b.getIdempotencyKey());
        assertEquals(0, a.getOperatingContributionProfit().compareTo(b.getOperatingContributionProfit()));
    }

    @Test
    public void applyTo_fillsTraceabilityDetailFields() {
        ProductAnalysisWideVo v = full();
        bridge.applyTo(v, bridge.calculate(v));
        // 明细溯源字段全部回填（任务书最终验收：可解释任意SKU、每笔费用可追溯）
        assertNotNull(v.getProfitBreakdown(), "breakdown JSON 应回填");
        assertTrue(v.getProfitBreakdown().contains("净销售收入"));
        assertTrue(v.getProfitBreakdown().contains("广告推广费"));
        assertNotNull(v.getProfitFormulaVersion());
        assertNotNull(v.getProfitRuleVersion());
        assertNotNull(v.getProfitRawDataVersion());
        assertNotNull(v.getProfitIdempotencyKey());
        assertTrue(v.getProfitIdempotencyKey().length() == 64, "幂等键为 SHA-256 十六进制64位");
        assertEquals(0, bd("747").compareTo(v.getProfitProductGross()), "商品毛利回填");
        assertEquals(0, bd("561").compareTo(v.getProfitShopOperating()), "店铺经营利润回填(本例无店铺级费用=运营贡献利润)");
        assertTrue(v.getProfitPurchaseSource().contains("批次") || v.getProfitPurchaseSource().contains("实际"), "采购来源可追溯");
    }

    @Test
    public void breakdown_reconcilesToFinalProfit() {
        // 逐项明细可复算出最终利润：净收入 − 采购 − 头程 − 广告 − 券 − 仓储 − 其他 = 561
        ProductAnalysisWideVo v = full();
        SalesProfitResult r = bridge.calculate(v);
        java.util.Map<String, BigDecimal> b = r.getBreakdown();
        assertEquals(0, bd("997").compareTo(b.get("净销售收入")));
        assertEquals(0, bd("100").compareTo(b.get("广告推广费")));
        assertEquals(0, bd("63").compareTo(b.get("仓储及服务费")), "月仓储30+长仓储10+预留15+清算8");
        // 三层瀑布复算
        BigDecimal gross = b.get("净销售收入").subtract(bd("200")).subtract(bd("50"));
        BigDecimal operating = gross.subtract(b.get("平台交易费")).subtract(b.get("退款及相关"))
                .subtract(b.get("广告推广费")).subtract(b.get("秒杀优惠券Vine"))
                .subtract(b.get("仓储及服务费")).subtract(b.get("测评费用"))
                .subtract(b.get("ASIN自定义费")).subtract(b.get("其他运营费"));
        assertEquals(0, bd("561").compareTo(operating), "逐项明细可复算最终利润");
    }

    /** 店铺月租分摊（迁移029）：share_shop_other_fee 归入"其他运营费"，在最终利润(运营贡献层)按同额扣除。
     *  注意：引擎的"店铺级费用"属第四层(店铺经营利润)，不进页面展示的最终利润；故月租必须放在运营层(otherFee)才能真正扣减最终利润。 */
    @Test
    public void shopRentAllocation_deductedInFinalProfit() {
        ProductAnalysisWideVo v = full();
        v.setShareShopOtherFee(bd("30"));
        SalesProfitResult r = bridge.calculate(v);
        java.util.Map<String, BigDecimal> b = r.getBreakdown();
        assertEquals(0, bd("33").compareTo(b.get("其他运营费")), "其他运营费=市场费3+店铺月租30");
        // 最终利润 = 原561 − 30（店铺月租在运营层扣除）= 531
        assertEquals(0, bd("531").compareTo(r.getOperatingContributionProfit()));
    }

    /** 头程来源标注：真实货件→FIXED；亚马逊尺寸×海运单价计算兜底(迁移027/028)→CALCULATED_REAL(计算实值,非估算)；全缺→ESTIMATED。 */
    @Test
    public void inboundSourceLabeling() {
        // 1) 真实货件头程（profit_local_shipmentfee）→ FIXED
        ProductAnalysisWideVo real = full();
        real.setProfitLocalShipmentfee(bd("50"));
        real.setLocalShipmentItemFee(null);
        assertEquals("商品固定成本", bridge.calculate(real).getInboundSource(), "真实货件头程标 FIXED(商品固定成本)");

        // 2) 计算实值兜底头程（local_shipment_item_fee，亚马逊尺寸重量×海运单价）→ CALCULATED_REAL（接近真实，不标估算）
        //    full() 采购为 FIFO 真实成本，故整体不应标 estimated——这正是用户「海运兜底是接近真实值」的诉求
        ProductAnalysisWideVo fallback = full();
        fallback.setProfitLocalShipmentfee(null);
        fallback.setLocalFifoShipmentFee(null);
        fallback.setLocalShipmentItemFee(bd("9.8388"));
        SalesProfitResult rf = bridge.calculate(fallback);
        assertEquals("计算实值", rf.getInboundSource(), "亚马逊尺寸×海运单价兜底头程标 CALCULATED_REAL(计算实值)");
        assertFalse(rf.isEstimated(), "计算实值为接近真实成本，不应标 estimated");

        // 3) 头程全缺 → ESTIMATED（按 0，标估算）
        ProductAnalysisWideVo none = full();
        none.setProfitLocalShipmentfee(null);
        none.setLocalFifoShipmentFee(null);
        none.setLocalShipmentItemFee(null);
        assertEquals("估算值", bridge.calculate(none).getInboundSource(), "头程全缺按 0 标估算");
    }
}
