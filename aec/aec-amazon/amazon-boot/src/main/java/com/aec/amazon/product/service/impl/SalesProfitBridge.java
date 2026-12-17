package com.aec.amazon.product.service.impl;

import com.aec.amazon.product.pojo.vo.ProductAnalysisWideVo;
import com.aec.amazon.profit.engine.sales.CostSource;
import com.aec.amazon.profit.engine.sales.ProfitMode;
import com.aec.amazon.profit.engine.sales.SalesProfitEngine;
import com.aec.amazon.profit.engine.sales.SalesProfitInput;
import com.aec.amazon.profit.engine.sales.SalesProfitResult;
import com.alibaba.fastjson.JSON;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 销售利润页面 —— 结算分项到统一引擎的适配桥（P2 战略级核心页面）。
 *
 * <p>页面不再自行实现公式，也不再直接展示结算表预算好的 profit，而是把结算表已落库的
 * 分项费用映射为 {@link SalesProfitInput}，交给唯一权威 {@link SalesProfitEngine} 计算，
 * 取「运营贡献利润」作为页面<b>唯一展示的最终利润</b>（赛狐"毛利润"口径）。</p>
 *
 * <p><b>口径与防重复扣费（关键）：</b>结算表 settleIncome = principal+commission+fbafee+promotion
 * +refund+shipping+tax+otherfee（带符号求和），已内含佣金、FBA 配送费、促销、退款、销售税，
 * 因此这些项作为 netRevenue 的基数带入，引擎运营层<b>不再重复扣减</b>；运营层仅扣结算口径下
 * 尚未进入 setincome 的全部可分摊费用：采购、头程、广告、优惠券、仓储、清算/预留、其他本地费、VAT。</p>
 *
 * <p><b>缺失纪律：</b>结算表内费用项为 null 表示结算报告无此项（按 0）；采购成本为 ERP 本地
 * 硬成本，FIFO 缺失时用<b>本地产品价格(local_price=物料参考价×销量)</b>兜底（P0-05 用户裁决 2026-12-17），
 * 两者皆无才 NEEDS_DATA（引擎置最终利润 null，页面显示缺口标签，不补零）；
 * 头程优先取真实货件/批次（FIXED），其次为亚马逊官方尺寸重量×配置海运单价算出的计算实值
 * （CALCULATED_REAL，接近真实、非估算），全缺才按 0 标 ESTIMATED。赔偿作为收入加回净收入。</p>
 *
 * <p><b>广告费口径（P0-02 用户裁决 2026-12-17）：</b>广告费采用广告报表按 SKU 拆分后的同月真实花费
 * rptAdvSpendLive（sellerid+marketplaceid+sku+结算月 聚合），不再采用结算跑批时点快照 rptAdvSpendFee
 * ——后者在跑批后广告继续增长时被系统性低估（实测快照 959.19 / 真实 1595.91）。</p>
 *
 * <p>无状态、可安全单例；单测可直接 {@code new SalesProfitBridge(new SalesProfitEngine())}。</p>
 */
@Component
public class SalesProfitBridge {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final SalesProfitEngine engine;

    public SalesProfitBridge(SalesProfitEngine engine) {
        this.engine = engine;
    }

    /** 引擎计算版本常量，回填 VO 供追溯 */
    public static final String CALC_VERSION = SalesProfitEngine.CALC_VERSION + "-settle-bridge-v1";

    /**
     * 把一行宽表 VO（含结算分项）映射为引擎输入并计算最终利润。
     * 无结算数据（settleIncome 为 null）时返回 null，调用方据此展示缺口，不臆造。
     */
    public SalesProfitResult calculate(ProductAnalysisWideVo v) {
        if (v == null || v.getSettleIncome() == null) {
            return null;
        }

        Object[] purchase = pickPurchaseCost(v);
        BigDecimal purchaseAmount = (BigDecimal) purchase[0];
        CostSource purchaseSource = purchase[1] == null ? CostSource.NEEDS_DATA : (CostSource) purchase[1];
        Object[] inboundPick = pickInboundCost(v);
        BigDecimal inbound = (BigDecimal) inboundPick[0];
        CostSource inboundSource = (CostSource) inboundPick[1];

        SalesProfitInput in = SalesProfitInput.builder()
                .shopId(null)
                .sellerAccountId(null)
                .marketplace(v.getMarketplacename())
                .currency(null)
                .scopeType("SKU")
                .sku(v.getSku())
                .asin(v.getAsin())
                .parentAsin(v.getParentAsin())
                .period(null)
                .profitMode(ProfitMode.CONFIRMED)
                .ruleVersion(CALC_VERSION)
                .rawDataVersion("src=t_amz_settlement_summary_sku_month")
                .costVersion(purchaseSource == CostSource.NEEDS_DATA ? "purchase=NEEDS_DATA" : "purchase=" + purchaseSource.name())
                // ===== 净收入基数：setincome 已含佣金/FBA/退款/促销/税，避免运营层重复扣 =====
                .salesAmount(v.getSettleIncome())
                .reimbursement(firstNonZeroAbs(v.getShareReimbursementFee(), v.getRptReimbursementsFee()))
                .marketplaceTax(abs(v.getProfitVat()))
                // ===== 商品成本 =====
                .purchaseCost(purchaseAmount)
                .purchaseSource(purchaseSource)
                .inboundCost(inbound)
                .inboundSource(inboundSource)
                // ===== 运营层可分摊费用（setincome 未含部分）=====
                // P0-02 用户裁决(2026-12-17)：广告费改用广告报表按SKU拆分后的真实花费 rptAdvSpendLive，
                // 不再用结算跑批时点的旧快照 rptAdvSpendFee（快照系统性低估跑批后新增花费，实测 959.19 vs 真实 1595.91）。
                // 优先级：广告后台同月真实花费(按店铺+站点+SKU+月拆分) → 结算分摊 → 结算快照兜底。
                .adSpend(firstNonZeroAbs(v.getRptAdvSpendLive(), v.getShareAdvSpendFee(), v.getRptAdvSpendFee()))
                .couponFee(abs(v.getShareCouponRedemptionFee()))
                .monthlyStorageFee(firstNonZeroAbs(v.getShareStorageFee(), v.getRptStorageFee()))
                .longTermStorageFee(firstNonZeroAbs(v.getShareLongStorageFee(), v.getRptLongStorageFee()))
                .serviceFee(abs(v.getShareReserveFee()).add(abs(v.getLocalOtherCost())))
                .clearanceFee(firstNonZeroAbs(v.getShareDisposalFee(), v.getRptDisposalFee()))
                .otherFee(abs(v.getProfitOtherfee()).add(abs(v.getProfitMarketfee()))
                        .add(abs(v.getProfitCustomstax())).add(abs(v.getProfitCompanytax()))
                        .add(abs(v.getProfitExchangelost())).add(abs(v.getShareShopOtherFee())))
                // 佣金/FBA/退款/促销已在 setincome 内，显式置 0，杜绝双扣
                .referralFee(ZERO).fulfillmentFee(ZERO).refundAmount(ZERO)
                .build();

        return engine.calculate(in);
    }

    /** 把引擎结果回填到 VO 的唯一最终利润字段 */
    public void applyTo(ProductAnalysisWideVo v, SalesProfitResult r) {
        if (v == null) return;
        if (r == null) {
            v.setFinalProfit(null);
            v.setFinalMargin(null);
            v.setNetRevenue(null);
            v.setProfitEstimated(false);
            v.setProfitMissingItems("结算数据未拉取");
            v.setProfitDataCompleteness(ZERO);
            v.setProfitCalcVersion(CALC_VERSION);
            v.setProfitBreakdown(null);
            v.setProfitEstimatedItems("");
            v.setProfitPurchaseSource(null);
            v.setProfitInboundSource(null);
            v.setProfitFormulaVersion(null);
            v.setProfitRuleVersion(null);
            v.setProfitRawDataVersion(null);
            v.setProfitCostVersion(null);
            v.setProfitIdempotencyKey(null);
            v.setProfitProductGross(null);
            v.setProfitShopOperating(null);
            return;
        }
        v.setFinalProfit(r.getOperatingContributionProfit());
        v.setFinalMargin(r.getOperatingContributionMargin());
        v.setNetRevenue(r.getNetSalesRevenue());
        v.setProfitEstimated(r.isEstimated());
        v.setProfitMissingItems(r.getMissingItems() == null ? "" :
                String.join(",", r.getMissingItems()));
        v.setProfitDataCompleteness(r.getDataCompleteness());
        v.setProfitCalcVersion(r.getCalcVersion());
        // ===== P4 明细溯源回填（任务书最终验收：可解释任意SKU利润、每笔费用可追溯）=====
        v.setProfitBreakdown(r.getBreakdown() == null ? null : JSON.toJSONString(r.getBreakdown()));
        v.setProfitEstimatedItems(r.getEstimatedItems() == null || r.getEstimatedItems().isEmpty()
                ? "" : String.join(",", r.getEstimatedItems()));
        v.setProfitPurchaseSource(r.getPurchaseSource());
        v.setProfitInboundSource(r.getInboundSource());
        v.setProfitFormulaVersion(r.getFormulaVersion());
        v.setProfitRuleVersion(r.getRuleVersion());
        v.setProfitRawDataVersion(r.getRawDataVersion());
        v.setProfitCostVersion(r.getCostVersion());
        v.setProfitIdempotencyKey(r.getIdempotencyKey());
        v.setProfitProductGross(r.getProductGrossProfit());
        v.setProfitShopOperating(r.getShopOperatingProfit());
    }

    /** 采购成本优先级：FIFO 实际成本(ACTUAL_BATCH) → 结算物料价(MATERIAL_REFERENCE,估算) → 缺失。
     * 返回 {金额(BigDecimal), 来源(CostSource)}。 */
    private Object[] pickPurchaseCost(ProductAnalysisWideVo v) {
        BigDecimal fifo = nonZero(v.getLocalFifoCost());
        if (fifo != null) return new Object[]{fifo.abs(), CostSource.ACTUAL_BATCH};
        BigDecimal local = nonZero(v.getLocalPrice());
        if (local != null) return new Object[]{local.abs(), CostSource.MATERIAL_REFERENCE};
        return new Object[]{null, null};
    }

    /** 头程成本优先级与来源：
     *  profit_local_shipmentfee（真实货件分摊）→ FIXED；
     *  local_fifo_shipment_fee（实际批次头程）→ FIXED；
     *  local_shipment_item_fee（亚马逊官方尺寸重量×配置海运单价计算，见迁移027/029；
     *      基于亚马逊官方尺寸重量与真实海运单价，属"接近真实"的计算实值，非估算）→ CALCULATED_REAL；
     *  全缺 → ZERO + ESTIMATED（不臆造，仅标估算）。
     * 返回 {金额(BigDecimal), 来源(CostSource)}。 */
    private Object[] pickInboundCost(ProductAnalysisWideVo v) {
        BigDecimal real = nonZero(v.getProfitLocalShipmentfee());
        if (real != null) return new Object[]{real.abs(), CostSource.FIXED};
        BigDecimal fifo = nonZero(v.getLocalFifoShipmentFee());
        if (fifo != null) return new Object[]{fifo.abs(), CostSource.FIXED};
        BigDecimal fallback = nonZero(v.getLocalShipmentItemFee());
        if (fallback != null) return new Object[]{fallback.abs(), CostSource.CALCULATED_REAL};
        return new Object[]{ZERO, CostSource.ESTIMATED};
    }

    /** 取第一个非 0 值的绝对值；全空/全 0 返回 ZERO（结算内费用项缺失按 0） */
    private BigDecimal firstNonZeroAbs(BigDecimal... vals) {
        for (BigDecimal b : vals) {
            BigDecimal n = nonZero(b);
            if (n != null) return n.abs();
        }
        return ZERO;
    }

    private BigDecimal nonZero(BigDecimal v) {
        return (v == null || v.compareTo(ZERO) == 0) ? null : v;
    }

    private BigDecimal abs(BigDecimal v) {
        return v == null ? ZERO : v.abs();
    }
}
