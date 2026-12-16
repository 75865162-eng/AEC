package com.aec.amazon.profit.sales;

import com.aec.amazon.profit.engine.sales.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 销售利润统一引擎单测（任务书 P2 战略级核心页面）。
 *
 * <p>覆盖：三层利润（商品毛利/运营贡献/店铺经营）计算正确性、三层利润率同源、
 * 净销售收入<=0 显示 --、各层 NEEDS_DATA 隔离、估算标记、幂等性、null 输入 INVALID。</p>
 */
public class SalesProfitEngineTest {

    private final SalesProfitEngine engine = new SalesProfitEngine();

    private static BigDecimal bd(String v) { return new BigDecimal(v); }

    /**
     * 完整样本——三层利润都能确定性算出。
     *
     * 净销售收入 = 销售额1000 + 买家运费20 + 礼品包装5 + 税80 + 赔偿10 − 商品折扣50 − 运费折扣5 − 商城征税15
     *            = 1045
     * 商品毛利   = 1045 − 采购300 − 头程80 = 665
     * 运营贡献   = 665 − 平台交易(佣金100+FBA40+运费扣除20+包装扣除5+积分0+COD0+其他10=175)
     *                  − 退款30 − 广告120 − 推广(秒杀10+券5+Vine0=15) − 仓储(月20+长期5=25)
     *                  − 测评0 − ASIN自定义0 − 其他运营0
     *            = 665 − 175 − 30 − 120 − 15 − 25 = 300
     * 店铺经营   = 300 − 店铺级(订阅20+店铺服务10+调整0+店铺自定义5=35) = 265
     * 利润率     = 665/1045=63.63636364 ; 300/1045=28.70813397 ; 265/1045=25.35885167
     */
    private SalesProfitInput full() {
        return SalesProfitInput.builder()
                .shopId(1L).sellerAccountId(100L).groupId(10L)
                .marketplace("US").currency("USD").scopeType("SKU")
                .sku("SKU-1").asin("B0TEST").period("2026-12")
                .profitMode(ProfitMode.CONFIRMED)
                .salesAmount(bd("1000")).buyerShippingIncome(bd("20"))
                .giftWrapIncome(bd("5")).taxIncome(bd("80")).reimbursement(bd("10"))
                .itemDiscount(bd("50")).shippingDiscount(bd("5")).marketplaceTax(bd("15"))
                .referralFee(bd("100")).fulfillmentFee(bd("40"))
                .buyerShippingDeduction(bd("20")).giftWrapDeduction(bd("5")).orderOtherFee(bd("10"))
                .refundAmount(bd("30"))
                .adSpend(bd("120")).dealFee(bd("10")).couponFee(bd("5"))
                .monthlyStorageFee(bd("20")).longTermStorageFee(bd("5"))
                .purchaseCost(bd("300")).purchaseSource(CostSource.ACTUAL_BATCH)
                .inboundCost(bd("80")).inboundSource(CostSource.ACTUAL_BATCH)
                .subscriptionFee(bd("20")).shopServiceFee(bd("10")).shopCustomFee(bd("5"))
                .ruleVersion("rule-v1").rawDataVersion("settlement-202612")
                .build();
    }

    @Test
    public void fullInput_threeLayersCorrect() {
        SalesProfitResult r = engine.calculate(full());
        assertEquals(0, bd("1045").compareTo(r.getNetSalesRevenue()), "净销售收入");
        assertEquals(0, bd("665").compareTo(r.getProductGrossProfit()), "商品毛利");
        assertEquals(0, bd("300").compareTo(r.getOperatingContributionProfit()), "运营贡献利润");
        assertEquals(0, bd("265").compareTo(r.getShopOperatingProfit()), "店铺经营利润");
        assertEquals(0, bd("63.63636364").compareTo(r.getProductGrossMargin()), "商品毛利率");
        assertEquals(0, bd("28.70813397").compareTo(r.getOperatingContributionMargin()), "运营贡献利润率");
        assertEquals(0, bd("25.35885167").compareTo(r.getShopOperatingMargin()), "店铺经营利润率");
        assertEquals(SalesProfitResult.STATUS_COMPLETE, r.getProductStatus());
        assertEquals(SalesProfitResult.STATUS_COMPLETE, r.getOperatingStatus());
        assertEquals(SalesProfitResult.STATUS_COMPLETE, r.getShopStatus());
        assertFalse(r.isEstimated());
        assertTrue(r.getMissingItems().isEmpty());
        assertEquals(0, new BigDecimal("100.00").compareTo(r.getDataCompleteness()));
        assertEquals(ProfitMode.CONFIRMED, r.getProfitMode());
        assertNotNull(r.getIdempotencyKey());
    }

    @Test
    public void purchaseCostMissing_productLayerNeedsDataAndCascades() {
        SalesProfitInput in = full();
        in.setPurchaseCost(null);
        in.setPurchaseSource(CostSource.NEEDS_DATA);
        SalesProfitResult r = engine.calculate(in);
        assertNull(r.getProductGrossProfit(), "采购缺失→商品毛利 NEEDS_DATA");
        assertNull(r.getProductGrossMargin());
        assertEquals(SalesProfitResult.STATUS_NEEDS_DATA, r.getProductStatus());
        // 级联：上层全部 NEEDS_DATA
        assertNull(r.getOperatingContributionProfit());
        assertNull(r.getShopOperatingProfit());
        assertEquals(SalesProfitResult.STATUS_NEEDS_DATA, r.getOperatingStatus());
        assertEquals(SalesProfitResult.STATUS_NEEDS_DATA, r.getShopStatus());
        assertTrue(r.getMissingItems().contains(SalesProfitResult.ITEM_PURCHASE_COST));
        assertEquals(0, bd("75.00").compareTo(r.getDataCompleteness()), "4项缺1=75%");
    }

    @Test
    public void adSpendMissing_productLayerSurvivesButOperatingNeedsData() {
        SalesProfitInput in = full();
        in.setAdSpend(null); // 广告费未采集
        SalesProfitResult r = engine.calculate(in);
        // 商品毛利不受影响
        assertEquals(0, bd("665").compareTo(r.getProductGrossProfit()), "商品毛利不因广告缺失而失效");
        assertEquals(SalesProfitResult.STATUS_COMPLETE, r.getProductStatus());
        // 运营层 NEEDS_DATA，店铺层级联
        assertNull(r.getOperatingContributionProfit());
        assertEquals(SalesProfitResult.STATUS_NEEDS_DATA, r.getOperatingStatus());
        assertNull(r.getShopOperatingProfit());
        assertEquals(SalesProfitResult.STATUS_NEEDS_DATA, r.getShopStatus());
        assertTrue(r.getMissingItems().contains(SalesProfitResult.ITEM_AD_SPEND));
    }

    @Test
    public void zeroNetRevenue_allMarginsNullNotApplicable() {
        SalesProfitInput in = full();
        in.setSalesAmount(bd("0"));
        // 让净销售收入=0: 收入侧仅剩其它项,把它们清0,折扣也清0
        in.setBuyerShippingIncome(null); in.setGiftWrapIncome(null);
        in.setTaxIncome(null); in.setReimbursement(null);
        in.setItemDiscount(null); in.setShippingDiscount(null); in.setMarketplaceTax(null);
        SalesProfitResult r = engine.calculate(in);
        assertEquals(0, bd("0").compareTo(r.getNetSalesRevenue()));
        assertNull(r.getProductGrossMargin(), "净销售收入0→商品毛利率 --");
        assertNull(r.getOperatingContributionMargin());
        assertNull(r.getShopOperatingMargin());
        assertEquals(SalesProfitResult.STATUS_NOT_APPLICABLE, r.getProductStatus());
        // 利润本身仍按公式算出（可能为负），不是 null
        assertNotNull(r.getProductGrossProfit());
    }

    @Test
    public void estimatedSource_marksEstimated() {
        SalesProfitInput in = full();
        in.setPurchaseSource(CostSource.MATERIAL_REFERENCE); // 物料表参考单价=估算
        SalesProfitResult r = engine.calculate(in);
        assertTrue(r.isEstimated(), "物料参考价来源应标估算");
        assertTrue(r.getEstimatedItems().stream().anyMatch(s -> s.contains("采购")));
        // 利润仍可算出（估算不等于缺失）
        assertNotNull(r.getProductGrossProfit());
    }

    @Test
    public void forecastMode_marksEstimated() {
        SalesProfitInput in = full();
        in.setProfitMode(ProfitMode.FORECAST);
        SalesProfitResult r = engine.calculate(in);
        assertEquals(ProfitMode.FORECAST, r.getProfitMode());
        assertTrue(r.isEstimated(), "预测模式应标估算");
        assertTrue(r.getEstimatedItems().stream().anyMatch(s -> s.contains("预测")));
    }

    @Test
    public void sameInputSameRule_isIdempotent() {
        SalesProfitResult r1 = engine.calculate(full());
        SalesProfitResult r2 = engine.calculate(full());
        assertEquals(r1.getIdempotencyKey(), r2.getIdempotencyKey(), "同一输入幂等键一致");
        assertEquals(0, r1.getProductGrossProfit().compareTo(r2.getProductGrossProfit()));
        assertEquals(0, r1.getShopOperatingProfit().compareTo(r2.getShopOperatingProfit()));
    }

    @Test
    public void differentRuleVersion_differentIdempotencyKey() {
        SalesProfitInput in = full();
        in.setRuleVersion("rule-v1");
        String k1 = engine.calculate(in).getIdempotencyKey();
        in.setRuleVersion("rule-v2");
        String k2 = engine.calculate(in).getIdempotencyKey();
        assertNotEquals(k1, k2, "规则版本变化→幂等键变化，支持历史重算差异对比");
    }

    @Test
    public void nullInput_returnsInvalid() {
        SalesProfitResult r = engine.calculate(null);
        assertEquals(SalesProfitResult.STATUS_INVALID, r.getProductStatus());
        assertEquals(SalesProfitResult.STATUS_INVALID, r.getOperatingStatus());
        assertEquals(SalesProfitResult.STATUS_INVALID, r.getShopStatus());
    }

    @Test
    public void versionStringsCarryDiscipline() {
        assertTrue(SalesProfitEngine.CALC_VERSION.contains("layered"));
        assertTrue(SalesProfitEngine.FORMULA_VERSION.contains("sellfox"));
    }
}
