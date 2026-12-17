package com.aec.amazon.profit.engine.sales;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 销售利润引擎统一输入模型（任务书 P2：各项收入、成本和费用形成独立明细；P1：统一币种/金额方向/时间口径）。
 *
 * <p><b>金额方向约定（关键，杜绝正负号混乱与重复扣费）：</b></p>
 * <ul>
 *   <li>所有金额字段为"金额绝对值"：正数表示该经济量的大小，与类别无关；</li>
 *   <li>增加收入的字段（如 salesAmount/buyerShippingIncome）引擎做加法；</li>
 *   <li>费用字段（如 referralFee/adSpend/purchaseCost）引擎做减法，字段填"要扣多少"的正数；</li>
 *   <li>适配层若从带符号的结算/报表源取数，须先取绝对值再填入（同 ProfitV2ServiceImpl.absOrNull）。</li>
 * </ul>
 *
 * <p><b>缺失语义：</b>null 表示"未采集"。收入侧与已确认落库的平台交易/退款项 null 按 0；
 * 核心成本项（采购/头程/广告/仓储）为 null 或来源=NEEDS_DATA 时，对应利润层置 null（NEEDS_DATA），
 * 禁止补零伪装完整。可选费用 null 按 0。</p>
 *
 * <p>字段分类严格对照赛狐 Q1 毛利润公式全费用项，并按 {@link FeeCategory} 七类归口。</p>
 */
@Data
@Builder
public class SalesProfitInput {

    // ========== 维度与追溯（任务书：多店铺/站点隔离、版本、时间口径）==========
    private Long sellerAccountId;
    private Long shopId;
    private Long groupId;
    private String marketplace;
    private String currency;
    private String scopeType;      // SKU / ASIN / PARENT / SHOP / DAY / MONTH
    private String sku;
    private String asin;
    private String parentAsin;
    private String msku;
    private String period;         // yyyy-MM 或 yyyy-MM-dd（统一为发货确认口径）
    private ProfitMode profitMode; // CONFIRMED / FORECAST
    private String rawDataVersion;
    private String costVersion;
    private String ruleVersion;

    // ========== 收入类 INCOME（净销售收入构成，赛狐口径）==========
    /** 销售额：Pending/Unshipped/Shipped 订单产品金额之和 */
    private BigDecimal salesAmount;
    /** 买家运费收入：FBA 买家运费 + FBM 买家运费（客户支付，属收入） */
    private BigDecimal buyerShippingIncome;
    /** 礼品包装费收入：客户支付给卖家的礼品包装费 */
    private BigDecimal giftWrapIncome;
    /** 税费：商品价格税/运费税/礼品包装税，买家支付的正项税 */
    private BigDecimal taxIncome;
    /** 赔偿：亚马逊对自身过失的补偿（损坏/丢失等） */
    private BigDecimal reimbursement;

    // ========== 营销类 MARKETING（折扣，减净销售收入）==========
    /** 商品折扣：促销中的商品折扣（含税站点注意价内税不重复扣） */
    private BigDecimal itemDiscount;
    /** 运费折扣：促销中的运费折扣 */
    private BigDecimal shippingDiscount;

    // ========== 平台交易类 TRADE（运营贡献利润扣减，跟订单）==========
    /** 销售佣金 */
    private BigDecimal referralFee;
    /** 物流配送费：FBA 运费 + FBM 运费 + 多渠道运费 */
    private BigDecimal fulfillmentFee;
    /** 买家运费扣除：亚马逊代配送后收回的买家运费 */
    private BigDecimal buyerShippingDeduction;
    /** 礼品包装费扣除：亚马逊代包装后收回的礼品包装费 */
    private BigDecimal giftWrapDeduction;
    /** 积分：日本站独有 */
    private BigDecimal pointsFee;
    /** COD：货到付款费用（含 COD 费与 COD 税） */
    private BigDecimal codFee;
    /** 订单其他费：固定费/媒体成交费/数字服务费等 */
    private BigDecimal orderOtherFee;
    /** 商城征税：亚马逊依法代收代缴的税费 */
    private BigDecimal marketplaceTax;

    // ========== 退款类 REFUND（运营贡献利润扣减，跟订单）==========
    /** 退款金额：按退款时间筛选的退款总额 */
    private BigDecimal refundAmount;
    /** 信用卡拒付退款 */
    private BigDecimal chargebackRefund;
    /** A-Z 索赔退款 */
    private BigDecimal azClaimRefund;

    // ========== 营销类 MARKETING（推广，运营贡献利润扣减，跟活动）==========
    /** 广告花费：SP/SB/SD/ST/FFC/创作者计划 */
    private BigDecimal adSpend;
    /** 秒杀费 */
    private BigDecimal dealFee;
    /** 优惠券服务费 */
    private BigDecimal couponFee;
    /** Vine 计划费用 */
    private BigDecimal vineFee;

    // ========== 库存/仓储服务类 STORAGE_SERVICE（运营贡献利润扣减，跟计费周期）==========
    /** 月仓储费 */
    private BigDecimal monthlyStorageFee;
    /** 长期仓储费 */
    private BigDecimal longTermStorageFee;
    /** 超量仓储费 */
    private BigDecimal overloadStorageFee;
    /** 卫星仓月仓储费 */
    private BigDecimal satelliteStorageFee;
    /** 服务费：退货入仓费/库存配置费/合作承运费等 */
    private BigDecimal serviceFee;
    /** 清算费：清算费/清算税/清算调整 */
    private BigDecimal clearanceFee;

    // ========== 商品成本类 COST（商品毛利扣减，跟采购批次/发货）==========
    /** 采购成本金额 */
    private BigDecimal purchaseCost;
    /** 采购成本来源优先级（决定 NEEDS_DATA / ESTIMATED） */
    private CostSource purchaseSource;
    /** 头程费用金额 */
    private BigDecimal inboundCost;
    /** 头程费用来源优先级 */
    private CostSource inboundSource;
    /** 测评费用：测评订单费用（默认记账时间） */
    private BigDecimal measurementFee;

    // ========== 自定义费用（赛狐：ASIN 自定义属运营级；店铺自定义属店铺级）==========
    /** ASIN 自定义费用：运营贡献利润扣减 */
    private BigDecimal asinCustomFee;
    /** 店铺自定义费用：店铺经营利润扣减 */
    private BigDecimal shopCustomFee;

    // ========== 店铺级费用 SHOP_LEVEL（店铺经营利润扣减）==========
    /** 订阅费 */
    private BigDecimal subscriptionFee;
    /** 店铺服务费 */
    private BigDecimal shopServiceFee;
    /** 调整费 */
    private BigDecimal adjustmentFee;
    /** 其他费：图片服务/SAFE-T 索赔等 */
    private BigDecimal otherFee;

    /** null -> ZERO */
    public static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
