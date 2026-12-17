package com.aec.amazon.profit.engine.sales;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 销售利润统一引擎（任务书 P2：唯一 SalesProfitEngine，战略级核心页面）。
 *
 * <p>本引擎是销售利润三层口径的<b>唯一权威实现</b>，页面/导出/统计卡/其他调用方必须消费其输出，
 * 禁止各自实现公式（任务书 2 / 六）。与既有 {@code UniformProfitEngine}（利润中心 v2、单层毛利）业务域不同，
 * 本引擎承载"销售利润"订单经营口径的三层定义，互不影响。</p>
 *
 * <p>严格实现任务书 3.3 三层利润 + 赛狐 Q1 全费用项：</p>
 * <pre>
 * 净销售收入   = 销售额 + 买家运费 + 礼品包装费 + 税费 + 赔偿 − 商品折扣 − 运费折扣 − 商城征税
 * 商品毛利     = 净销售收入 − 采购成本 − 头程成本
 * 运营贡献利润 = 商品毛利 − 平台交易费 − 退款 − 广告推广 − 秒杀/优惠券/Vine − 仓储服务 − 测评 − ASIN自定义 − 其他运营
 * 店铺经营利润 = 运营贡献利润 − (订阅费 + 店铺服务费 + 调整费 + 店铺自定义费)
 * 各利润率     = 对应利润 / 净销售收入 × 100；净销售收入 &lt;= 0 时为 null（展示 --）
 * </pre>
 *
 * <p><b>核心纪律（对齐任务书 2 / 3.3 / 六，并复用 UniformProfitEngine 已验证口径）：</b></p>
 * <ul>
 *   <li>收入侧与已确认落库的平台交易/退款项 null 按 0；核心成本项（采购/头程/广告/仓储）缺失 → 对应层 NEEDS_DATA，禁止补零；</li>
 *   <li>分层依赖：商品毛利不因广告缺失而失效；运营层依赖商品层 + 广告/仓储；店铺层依赖运营层；</li>
 *   <li>毛利润与利润率一次计算同时产出、同源，杜绝"毛利 0 / 率 68%"双链路；</li>
 *   <li>成本来源为估算 或 FORECAST 模式 → estimated=true 并列出估算项；</li>
 *   <li>同一输入 + 同一规则版本 → 输出完全一致（纯函数），并提供 SHA-256 幂等键；</li>
 *   <li>金额 BigDecimal 原始精度，利润率 8 位 HALF_UP，展示精度由前端控制。</li>
 * </ul>
 *
 * <p>无状态、纯计算，可安全单例。</p>
 */
@Component
public class SalesProfitEngine {

    /** 引擎计算版本（写入结果用于追溯与新旧对比） */
    public static final String CALC_VERSION = "sales-profit-v1.0-layered";
    /** 公式版本（任务书 P2：保存公式版本） */
    public static final String FORMULA_VERSION = "formula-v1.0-task3.3-sellfox-q1";

    private static final int SCALE = 8;
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    /**
     * 执行销售利润三层计算，返回独立结果对象（不修改输入，纯函数）。
     *
     * @param in 统一输入
     * @return 三层利润结果；输入为 null 时返回 dataStatus=INVALID 的结果
     */
    public SalesProfitResult calculate(SalesProfitInput in) {
        SalesProfitResult r = new SalesProfitResult();
        r.setCalcVersion(CALC_VERSION);
        r.setFormulaVersion(FORMULA_VERSION);

        if (in == null) {
            r.setProductStatus(SalesProfitResult.STATUS_INVALID);
            r.setOperatingStatus(SalesProfitResult.STATUS_INVALID);
            r.setShopStatus(SalesProfitResult.STATUS_INVALID);
            r.setMissingItems(new java.util.ArrayList<>());
            r.setEstimatedItems(new java.util.ArrayList<>());
            r.setBreakdown(new LinkedHashMap<>());
            return r;
        }

        // ===== 维度回显 =====
        echoDimensions(in, r);
        ProfitMode mode = in.getProfitMode() == null ? ProfitMode.CONFIRMED : in.getProfitMode();
        r.setProfitMode(mode);

        // ===== 费用明细归集（金额均取正数；收入加、费用减）=====
        BigDecimal netRevenue = calcNetRevenue(in, r);
        r.setNetSalesRevenue(netRevenue);

        BigDecimal tradeFees = sum(in.getReferralFee(), in.getFulfillmentFee(),
                in.getBuyerShippingDeduction(), in.getGiftWrapDeduction(),
                in.getPointsFee(), in.getCodFee(), in.getOrderOtherFee());
        BigDecimal refundFees = sum(in.getRefundAmount(), in.getChargebackRefund(), in.getAzClaimRefund());
        BigDecimal promotionFees = sum(in.getDealFee(), in.getCouponFee(), in.getVineFee());
        BigDecimal adSpend = SalesProfitInput.nz(in.getAdSpend());
        BigDecimal storageFees = sum(in.getMonthlyStorageFee(), in.getLongTermStorageFee(),
                in.getOverloadStorageFee(), in.getSatelliteStorageFee(),
                in.getServiceFee(), in.getClearanceFee());
        BigDecimal measurementFee = SalesProfitInput.nz(in.getMeasurementFee());
        BigDecimal asinCustomFee = SalesProfitInput.nz(in.getAsinCustomFee());
        BigDecimal otherOperating = SalesProfitInput.nz(in.getOtherFee());
        BigDecimal shopLevelFees = sum(in.getSubscriptionFee(), in.getShopServiceFee(),
                in.getAdjustmentFee(), in.getShopCustomFee());

        putBreakdown(r, "净销售收入", netRevenue);
        putBreakdown(r, "平台交易费", tradeFees);
        putBreakdown(r, "退款及相关", refundFees);
        putBreakdown(r, "广告推广费", adSpend);
        putBreakdown(r, "秒杀优惠券Vine", promotionFees);
        putBreakdown(r, "仓储及服务费", storageFees);
        putBreakdown(r, "测评费用", measurementFee);
        putBreakdown(r, "ASIN自定义费", asinCustomFee);
        putBreakdown(r, "其他运营费", otherOperating);
        putBreakdown(r, "店铺级费用", shopLevelFees);
        // 采购/头程成本也纳入明细，供 SKU 详情逐项复算三层利润（仅回显，不参与二次计算）
        putBreakdown(r, SalesProfitResult.ITEM_PURCHASE_COST, SalesProfitInput.nz(in.getPurchaseCost()));
        putBreakdown(r, SalesProfitResult.ITEM_INBOUND_COST, SalesProfitInput.nz(in.getInboundCost()));

        // ===== 核心成本缺失 / 估算判定 =====
        boolean purchaseMissing = isCostMissing(in.getPurchaseCost(), in.getPurchaseSource());
        boolean inboundMissing = isCostMissing(in.getInboundCost(), in.getInboundSource());
        boolean adMissing = in.getAdSpend() == null;
        boolean storageMissing = isStorageMissing(in);

        if (purchaseMissing) r.addMissing(SalesProfitResult.ITEM_PURCHASE_COST);
        if (inboundMissing) r.addMissing(SalesProfitResult.ITEM_INBOUND_COST);
        if (adMissing) r.addMissing(SalesProfitResult.ITEM_AD_SPEND);
        if (storageMissing) r.addMissing(SalesProfitResult.ITEM_STORAGE);

        // 估算判定：成本来源估算 / 预测模式
        boolean purchaseEstimated = isEstimatedSource(in.getPurchaseSource());
        boolean inboundEstimated = isEstimatedSource(in.getInboundSource());
        boolean forecast = mode == ProfitMode.FORECAST;
        if (purchaseEstimated) r.addEstimated(SalesProfitResult.ITEM_PURCHASE_COST + "(估算来源)");
        if (inboundEstimated) r.addEstimated(SalesProfitResult.ITEM_INBOUND_COST + "(估算来源)");
        if (forecast) r.addEstimated("预测模式(未发货订单)");
        r.setEstimated(forecast || purchaseEstimated || inboundEstimated);

        // 成本来源追溯回显
        r.setPurchaseSource(in.getPurchaseSource() == null ? null : in.getPurchaseSource().getLabel());
        r.setInboundSource(in.getInboundSource() == null ? null : in.getInboundSource().getLabel());

        // 数据完整率 = 已采集核心成本项 / 4
        int collected = 4 - countTrue(purchaseMissing, inboundMissing, adMissing, storageMissing);
        r.setDataCompleteness(new BigDecimal(collected)
                .multiply(new BigDecimal("100"))
                .divide(new BigDecimal(SalesProfitResult.REQUIRED_COST_ITEM_COUNT), 2, RoundingMode.HALF_UP));

        BigDecimal purchaseCost = SalesProfitInput.nz(in.getPurchaseCost());
        BigDecimal inboundCost = SalesProfitInput.nz(in.getInboundCost());

        // ===== 第一层：商品毛利 = 净销售收入 − 采购 − 头程 =====
        BigDecimal productProfit;
        String productStatus;
        if (purchaseMissing || inboundMissing) {
            productProfit = null;
            productStatus = SalesProfitResult.STATUS_NEEDS_DATA;
        } else {
            productProfit = netRevenue.subtract(purchaseCost).subtract(inboundCost);
            productStatus = marginApplicable(netRevenue)
                    ? SalesProfitResult.STATUS_COMPLETE
                    : SalesProfitResult.STATUS_NOT_APPLICABLE;
        }
        r.setProductGrossProfit(productProfit);
        r.setProductStatus(productStatus);
        r.setProductGrossMargin(margin(productProfit, netRevenue, !purchaseMissing && !inboundMissing));

        // ===== 第二层：运营贡献利润 = 商品毛利 − 平台交易 − 退款 − 营销 − 广告 − 仓储 − 测评 − ASIN自定义 − 其他 =====
        BigDecimal operatingProfit;
        String operatingStatus;
        if (SalesProfitResult.STATUS_NEEDS_DATA.equals(productStatus) || adMissing || storageMissing) {
            operatingProfit = null;
            operatingStatus = SalesProfitResult.STATUS_NEEDS_DATA;
            // 商品层缺失已记过，这里只补记运营层自身新增的缺失
        } else {
            operatingProfit = productProfit
                    .subtract(tradeFees).subtract(refundFees).subtract(adSpend)
                    .subtract(promotionFees).subtract(storageFees).subtract(measurementFee)
                    .subtract(asinCustomFee).subtract(otherOperating);
            operatingStatus = marginApplicable(netRevenue)
                    ? SalesProfitResult.STATUS_COMPLETE
                    : SalesProfitResult.STATUS_NOT_APPLICABLE;
        }
        r.setOperatingContributionProfit(operatingProfit);
        r.setOperatingStatus(operatingStatus);
        r.setOperatingContributionMargin(margin(operatingProfit, netRevenue,
                !SalesProfitResult.STATUS_NEEDS_DATA.equals(operatingStatus)));

        // ===== 第三层：店铺经营利润 = 运营贡献利润 − 店铺级费用 =====
        BigDecimal shopProfit;
        String shopStatus;
        if (SalesProfitResult.STATUS_NEEDS_DATA.equals(operatingStatus)) {
            shopProfit = null;
            shopStatus = SalesProfitResult.STATUS_NEEDS_DATA;
        } else {
            shopProfit = operatingProfit.subtract(shopLevelFees);
            shopStatus = marginApplicable(netRevenue)
                    ? SalesProfitResult.STATUS_COMPLETE
                    : SalesProfitResult.STATUS_NOT_APPLICABLE;
        }
        r.setShopOperatingProfit(shopProfit);
        r.setShopStatus(shopStatus);
        r.setShopOperatingMargin(margin(shopProfit, netRevenue,
                !SalesProfitResult.STATUS_NEEDS_DATA.equals(shopStatus)));

        // ===== 追溯：版本 + 幂等键 =====
        r.setRuleVersion(in.getRuleVersion());
        r.setRawDataVersion(in.getRawDataVersion());
        r.setCostVersion(in.getCostVersion());
        r.setIdempotencyKey(buildIdempotencyKey(in, r));

        return r;
    }

    /** 净销售收入 = 收入类 − 折扣 − 商城征税（收入侧 null 按 0） */
    private BigDecimal calcNetRevenue(SalesProfitInput in, SalesProfitResult r) {
        BigDecimal income = sum(in.getSalesAmount(), in.getBuyerShippingIncome(),
                in.getGiftWrapIncome(), in.getTaxIncome(), in.getReimbursement());
        BigDecimal deductions = sum(in.getItemDiscount(), in.getShippingDiscount(), in.getMarketplaceTax());
        putBreakdown(r, "销售额", SalesProfitInput.nz(in.getSalesAmount()));
        putBreakdown(r, "买家运费收入", SalesProfitInput.nz(in.getBuyerShippingIncome()));
        putBreakdown(r, "礼品包装费收入", SalesProfitInput.nz(in.getGiftWrapIncome()));
        putBreakdown(r, "税费收入", SalesProfitInput.nz(in.getTaxIncome()));
        putBreakdown(r, "赔偿收入", SalesProfitInput.nz(in.getReimbursement()));
        putBreakdown(r, "商品及运费折扣", deductions);
        return income.subtract(deductions);
    }

    private void echoDimensions(SalesProfitInput in, SalesProfitResult r) {
        r.setSellerAccountId(in.getSellerAccountId());
        r.setShopId(in.getShopId());
        r.setGroupId(in.getGroupId());
        r.setMarketplace(in.getMarketplace());
        r.setCurrency(in.getCurrency());
        r.setScopeType(in.getScopeType());
        r.setSku(in.getSku());
        r.setAsin(in.getAsin());
        r.setParentAsin(in.getParentAsin());
        r.setMsku(in.getMsku());
        r.setPeriod(in.getPeriod());
    }

    /** 利润率 = 利润 / 净销售收入 × 100；净销售收入<=0 或该层 NEEDS_DATA 时为 null */
    private BigDecimal margin(BigDecimal profit, BigDecimal netRevenue, boolean layerValid) {
        if (!layerValid || profit == null || !marginApplicable(netRevenue)) {
            return null;
        }
        return profit.multiply(new BigDecimal("100")).divide(netRevenue, SCALE, RoundingMode.HALF_UP);
    }

    private boolean marginApplicable(BigDecimal netRevenue) {
        return netRevenue != null && netRevenue.compareTo(ZERO) > 0;
    }

    /** 核心成本项是否缺失：金额 null 或来源=NEEDS_DATA */
    private boolean isCostMissing(BigDecimal amount, CostSource source) {
        return amount == null || source == null || source == CostSource.NEEDS_DATA;
    }

    private boolean isEstimatedSource(CostSource source) {
        return source != null && source.isEstimated();
    }

    /** 仓储是否缺失：所有仓储/服务费字段均为 null */
    private boolean isStorageMissing(SalesProfitInput in) {
        return in.getMonthlyStorageFee() == null && in.getLongTermStorageFee() == null
                && in.getOverloadStorageFee() == null && in.getSatelliteStorageFee() == null
                && in.getServiceFee() == null && in.getClearanceFee() == null;
    }

    private int countTrue(boolean... flags) {
        int n = 0;
        for (boolean f : flags) if (f) n++;
        return n;
    }

    private BigDecimal sum(BigDecimal... vals) {
        BigDecimal t = ZERO;
        for (BigDecimal v : vals) if (v != null) t = t.add(v);
        return t;
    }

    private void putBreakdown(SalesProfitResult r, String key, BigDecimal value) {
        r.getBreakdown().put(key, value);
    }

    /** 幂等键 = 维度 + 周期 + 模式 + 规则版本 + 公式版本 + 各明细金额的确定性 SHA-256 */
    private String buildIdempotencyKey(SalesProfitInput in, SalesProfitResult r) {
        StringBuilder sb = new StringBuilder();
        sb.append(in.getShopId()).append('|').append(in.getSellerAccountId()).append('|')
          .append(in.getMarketplace()).append('|').append(in.getCurrency()).append('|')
          .append(in.getScopeType()).append('|').append(in.getSku()).append('|')
          .append(in.getAsin()).append('|').append(in.getPeriod()).append('|')
          .append(r.getProfitMode()).append('|')
          .append(in.getRuleVersion()).append('|').append(FORMULA_VERSION).append('|');
        // breakdown 为 LinkedHashMap，顺序稳定 → 序列化确定
        for (Map.Entry<String, BigDecimal> e : r.getBreakdown().entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue().toPlainString()).append(';');
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 为 JDK 必备算法，理论上不会走到；退化为稳定字符串
            return sb.toString();
        }
    }
}
