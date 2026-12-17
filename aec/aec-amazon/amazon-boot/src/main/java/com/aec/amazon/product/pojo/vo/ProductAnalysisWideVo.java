package com.aec.amazon.product.pojo.vo;

import java.math.BigDecimal;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

/**
 * 产品分析（宽表）VO —— 对标赛狐产品分析页。
 *
 * <p>字段口径全部对应 AEC 已落库的真实列，复用生产商品详情页
 * {@code selectDetialByAuth} / {@code selectParentDetialByAuth} 的既有算法，
 * 不新增采集、不臆造数值。销售/流量/广告为 7 日窗口，库存/评分为最新快照。</p>
 *
 * <p>本 VO 为独立新增，不改动现有 AmzProductListVo，零回归。</p>
 */
@Data
@ApiModel(value = "ProductAnalysisWideVo", description = "产品分析宽表")
public class ProductAnalysisWideVo {

    // ===== 基础信息 =====
    @ApiModelProperty("产品ID")
    String id;
    @ApiModelProperty("图片")
    String image;
    @ApiModelProperty("商品名称")
    String name;
    @ApiModelProperty("平台ASIN")
    String asin;
    @ApiModelProperty("父ASIN")
    String parentAsin;
    @ApiModelProperty("平台SKU")
    String sku;
    @ApiModelProperty("本地SKU")
    String msku;
    @ApiModelProperty("SPU(父ASIN)")
    String spu;
    @ApiModelProperty("店铺ID")
    String groupid;
    @ApiModelProperty("店铺名称")
    String groupname;
    @ApiModelProperty("站点")
    String marketplaceid;
    @ApiModelProperty("站点名称")
    String marketplacename;
    @ApiModelProperty("国家")
    String country;
    @ApiModelProperty("上架日期")
    String opendate;
    @ApiModelProperty("品牌")
    String brand;
    @ApiModelProperty("售价")
    BigDecimal price;

    // ===== 销售（7日/30日窗口）=====
    @ApiModelProperty("7日销量")
    Integer sales7;
    @ApiModelProperty("15日销量")
    Integer sales15;
    @ApiModelProperty("30日销量")
    Integer sales30;
    @ApiModelProperty("7日订单量")
    Integer order7;
    @ApiModelProperty("30日订单量")
    Integer order30;
    @ApiModelProperty("日均销量")
    BigDecimal avgSalesDay;
    @ApiModelProperty("销售额(7日)")
    BigDecimal salesAmount7;

    // ===== 流量 =====
    @ApiModelProperty("Sessions(7日)")
    Integer sessions;
    @ApiModelProperty("页面浏览量PV(7日,来自亚马逊按ASIN销售和流量报表 t_amz_product_pageviews_download.Page_Views)")
    Long pv;
    @ApiModelProperty("转化率")
    BigDecimal conversionRate;
    @ApiModelProperty("BuyBox占比")
    BigDecimal buybox;
    @ApiModelProperty("7日订单商品数(units ordered)")
    Integer unitsOrdered;

    // ===== 广告 =====
    @ApiModelProperty("广告曝光量")
    BigDecimal adImpressions;
    @ApiModelProperty("广告点击量")
    BigDecimal adClicks;
    @ApiModelProperty("广告点击率")
    BigDecimal adCtr;
    @ApiModelProperty("广告花费")
    BigDecimal adSpend;
    @ApiModelProperty("广告CPC")
    BigDecimal adCpc;
    @ApiModelProperty("广告销售额")
    BigDecimal adSales;
    @ApiModelProperty("广告ACoS")
    BigDecimal adAcos;

    // ===== 利润（统一引擎：结算真实财务利润 t_amz_settlement_summary_sku_month，最近结算月）=====
    @ApiModelProperty("毛利润(结算真实财务利润=收入-费用-成本,已含广告/仓储/头程等)")
    BigDecimal grossProfit;
    @ApiModelProperty("毛利率(毛利润/销售收入×100%,收入为0显示--)")
    BigDecimal grossMargin;
    @ApiModelProperty("平均毛利润(结算毛利/结算销量,单件口径)")
    BigDecimal avgGrossProfit;
    @ApiModelProperty("毛利诊断(对齐结算真实财务口径): " +
            "ok=该SKU有结算真实毛利; missing_settlement=无结算数据(拉不到则显示'-',禁止补零估算)。" +
            "localCost/fbaFeeReady 为选品成本/FBA报表参考信息,不再作为诊断结论依据。")
    String profitDiagnosis;
    @ApiModelProperty("本地采购成本(ERP物料 price,缺失为null)")
    BigDecimal localCost;
    @ApiModelProperty("是否有亚马逊FBA费用报表数据")
    Boolean fbaFeeReady;

    /* ===== P2 销售利润引擎：结算分项承载字段（供统一引擎重算"最终利润"）=====
     * 结算表 t_amz_settlement_summary_sku_month 的最近结算月分项,仅用于 Java 侧调用
     * SalesProfitEngine 重算,不直接展示。setincome=8项带符号求和,已含佣金/FBA/退款/促销/税,
     * 作为引擎净收入基数,避免与分项重复扣费。 */
    @ApiModelProperty("结算净收入setincome(8项带符号求和,引擎净收入基数)")
    BigDecimal settleIncome;
    @ApiModelProperty("结算销量")
    BigDecimal settleSales;
    @ApiModelProperty("分摊广告费(结算分摊口径优先)")
    BigDecimal shareAdvSpendFee;
    @ApiModelProperty("广告报表花费(结算跑批时点快照,可能落后于广告后台实时数据)")
    BigDecimal rptAdvSpendFee;
    @ApiModelProperty("广告费对账基准月(最终利润所依据的结算月,如 2026-12)")
    String settlePeriod;
    @ApiModelProperty("广告报表按SKU拆分的同月真实花费:t_amz_advert_report_summary_month按店铺+站点+SKU+结算月汇总的spend;P0-02用户裁决后作为利润采用的广告费(优先于结算快照rptAdvSpendFee)")
    BigDecimal rptAdvSpendLive;
    @ApiModelProperty("分摊优惠券兑换费")
    BigDecimal shareCouponRedemptionFee;
    @ApiModelProperty("分摊月仓储费")
    BigDecimal shareStorageFee;
    @ApiModelProperty("分摊长期仓储费")
    BigDecimal shareLongStorageFee;
    @ApiModelProperty("仓储报表费")
    BigDecimal rptStorageFee;
    @ApiModelProperty("长期仓储报表费")
    BigDecimal rptLongStorageFee;
    @ApiModelProperty("分摊清算/移除费")
    BigDecimal shareDisposalFee;
    @ApiModelProperty("清算报表费")
    BigDecimal rptDisposalFee;
    @ApiModelProperty("分摊预留金")
    BigDecimal shareReserveFee;
    @ApiModelProperty("分摊店铺其他费")
    BigDecimal shareShopOtherFee;
    @ApiModelProperty("分摊赔偿")
    BigDecimal shareReimbursementFee;
    @ApiModelProperty("赔偿报表")
    BigDecimal rptReimbursementsFee;
    @ApiModelProperty("本地其他成本")
    BigDecimal localOtherCost;
    @ApiModelProperty("VAT")
    BigDecimal profitVat;
    @ApiModelProperty("其他本地费用")
    BigDecimal profitOtherfee;
    @ApiModelProperty("商城/市场费")
    BigDecimal profitMarketfee;
    @ApiModelProperty("关税")
    BigDecimal profitCustomstax;
    @ApiModelProperty("公司税")
    BigDecimal profitCompanytax;
    @ApiModelProperty("汇损")
    BigDecimal profitExchangelost;
    @ApiModelProperty("结算表采购成本金额(物料参考价×销量)")
    BigDecimal localPrice;
    @ApiModelProperty("FIFO实际采购成本金额")
    BigDecimal localFifoCost;
    @ApiModelProperty("头程运费(profit_local_shipmentfee)")
    BigDecimal profitLocalShipmentfee;
    @ApiModelProperty("FIFO头程")
    BigDecimal localFifoShipmentFee;
    @ApiModelProperty("货件头程item费")
    BigDecimal localShipmentItemFee;

    /* ===== P2 引擎输出：页面唯一展示的"最终利润"（运营贡献利润口径）===== */
    @ApiModelProperty("最终利润(统一引擎运营贡献利润=净收入−所有可分摊成本费用;缺失不补零)")
    BigDecimal finalProfit;
    @ApiModelProperty("最终利润率(最终利润/净销售收入×100,净收入<=0显示--)")
    BigDecimal finalMargin;
    @ApiModelProperty("引擎净销售收入(供父SKU聚合重算利润率)")
    BigDecimal netRevenue;
    @ApiModelProperty("最终利润是否含估算成本")
    Boolean profitEstimated;
    @ApiModelProperty("导致最终利润缺失的成本项(逗号分隔)")
    String profitMissingItems;
    @ApiModelProperty("数据完整率0-100")
    BigDecimal profitDataCompleteness;
    @ApiModelProperty("引擎计算版本(追溯)")
    String profitCalcVersion;

    /* ===== P4 明细溯源：逐项金额/费用构成/来源/版本，供 SKU 利润详情抽屉展示（任务书最终验收：可解释任意SKU、每笔费用可追溯）===== */
    @ApiModelProperty("利润逐项明细JSON:{名称:金额}，含净收入构成与各项费用(正数为收入/负数为扣减)，可复算最终利润")
    String profitBreakdown;
    @ApiModelProperty("估算项清单(逗号分隔)")
    String profitEstimatedItems;
    @ApiModelProperty("采购成本来源(如 实际批次/FBA库存均价/物料参考价估算)")
    String profitPurchaseSource;
    @ApiModelProperty("头程成本来源")
    String profitInboundSource;
    @ApiModelProperty("公式版本")
    String profitFormulaVersion;
    @ApiModelProperty("规则版本")
    String profitRuleVersion;
    @ApiModelProperty("原始数据版本")
    String profitRawDataVersion;
    @ApiModelProperty("成本版本")
    String profitCostVersion;
    @ApiModelProperty("幂等键(SHA-256,同一输入+规则重复计算一致)")
    String profitIdempotencyKey;
    @ApiModelProperty("商品毛利(详情展示,主表不展示)")
    BigDecimal profitProductGross;
    @ApiModelProperty("店铺经营利润(详情展示,主表不展示)")
    BigDecimal profitShopOperating;

    /* ===== 手册口径（2026-12-18）：下单日 stat_date 区间聚合，28 项公式 ===== */
    @ApiModelProperty("亚马逊授权ID(与fact事实表关联键)")
    String amazonAuthId;
    @ApiModelProperty("区间销量(下单口径,含Pending数量)")
    BigDecimal saleNum;
    @ApiModelProperty("区间订单量(COUNT DISTINCT order_id)")
    BigDecimal orderNum;
    @ApiModelProperty("销售额 salePrice(订单行 item_price×quantity,排除取消/多渠道/Pending不计金额)")
    BigDecimal salePrice;
    @ApiModelProperty("退款 refundPrice(9类退款金额之和,按退款日)")
    BigDecimal refundPrice;
    @ApiModelProperty("原单退款 purchaseRefundPrice(按原下单日,与refundPrice互斥)")
    BigDecimal purchaseRefundPrice;
    @ApiModelProperty("退款量 refundNum(退货报表去重quantity)")
    BigDecimal refundNum;
    @ApiModelProperty("促销折扣 promotionPrice")
    BigDecimal promotionPrice;
    @ApiModelProperty("礼品包装费 giftWrapAmount")
    BigDecimal giftWrapAmount;
    @ApiModelProperty("买家运费 shippingChargeAmount")
    BigDecimal shippingChargeAmount;
    @ApiModelProperty("税费 taxPrice")
    BigDecimal taxPrice;
    @ApiModelProperty("商城代扣税 withheldTaxAmount")
    BigDecimal withheldTaxAmount;
    @ApiModelProperty("物流配送费 shippingPrice(FBA PickAndPackFee)")
    BigDecimal shippingPrice;
    @ApiModelProperty("销售佣金 amazonCommissionPrice")
    BigDecimal amazonCommissionPrice;
    @ApiModelProperty("买家运费扣除 shippingChargebackAmount")
    BigDecimal shippingChargebackAmount;
    @ApiModelProperty("礼品包装费扣除 giftwrapChargebackAmount")
    BigDecimal giftwrapChargebackAmount;
    @ApiModelProperty("订单其他费 orderOtherPriceAmount")
    BigDecimal orderOtherPriceAmount;
    @ApiModelProperty("赔偿 compensationAmount")
    BigDecimal compensationAmount;
    @ApiModelProperty("广告花费 adTotalCost(Ads API SKU级日表,按ad_date)")
    BigDecimal adTotalCost;
    @ApiModelProperty("推广费 promotionTotalAmount")
    BigDecimal promotionTotalAmount;
    @ApiModelProperty("仓储费 storageFeeAmount(月仓储按天摊)")
    BigDecimal storageFeeAmount;
    @ApiModelProperty("服务费 serviceFeeAmount")
    BigDecimal serviceFeeAmount;
    @ApiModelProperty("清算 revenueAmount")
    BigDecimal revenueAmount;
    @ApiModelProperty("其他费 otherPriceAmount")
    BigDecimal otherPriceAmount;
    @ApiModelProperty("采购成本 purchaseCost")
    BigDecimal purchaseCost;
    @ApiModelProperty("头程费用 headTripPrice")
    BigDecimal headTripPrice;
    @ApiModelProperty("测评费用 evaluationFee")
    BigDecimal evaluationFee;
    @ApiModelProperty("ASIN自定义费 customAsinFee")
    BigDecimal customAsinFee;
    @ApiModelProperty("店铺自定义费 customShopFee(仅店铺行)")
    BigDecimal customShopFee;
    @ApiModelProperty("毛利润 profit(手册28项公式求和,下单口径)")
    BigDecimal profit;
    @ApiModelProperty("毛利率 profitRate=profit/salePrice×100")
    BigDecimal profitRate;
    @ApiModelProperty("手册口径数据周期说明")
    String profitPeriod;
    @ApiModelProperty("手册公式版本")
    String profitFormulaVer;
    @ApiModelProperty("区间是否含结算费用数据(1是/0否)")
    Integer settlementFlag;

    // ===== 库存（最新快照）=====
    @ApiModelProperty("FBA可售(afn_fulfillable_quantity)")
    Integer fbaFulfillable;
    @ApiModelProperty("FBA可用(可售+预留转运+预留处理)")
    Integer fbaAvailable;
    @ApiModelProperty("FBA在途(入库处理+发货+接收)")
    Integer fbaInbound;
    @ApiModelProperty("预留转运")
    Integer reservedTransfers;
    @ApiModelProperty("预留处理中")
    Integer reservedProcessing;
    @ApiModelProperty("预留订单(customerorders)")
    Integer reservedCustomerOrders;
    @ApiModelProperty("入库处理中")
    Integer inboundWorking;
    @ApiModelProperty("入库已发货")
    Integer inboundShipped;
    @ApiModelProperty("入库正在接收")
    Integer inboundReceiving;
    @ApiModelProperty("FBA不可售")
    Integer fbaUnsellable;
    @ApiModelProperty("调查中(异常库存)")
    Integer researching;
    @ApiModelProperty("FBA可售天数")
    BigDecimal daysOfSupplyFba;
    @ApiModelProperty("建议补货量(healthy_inventory_level)")
    Integer suggestedReplenish;
    @ApiModelProperty("库龄0-90天")
    Integer age0to90;
    @ApiModelProperty("库龄91-180天")
    Integer age91to180;
    @ApiModelProperty("库龄181-270天")
    Integer age181to270;
    @ApiModelProperty("库龄271-365天")
    Integer age271to365;
    @ApiModelProperty("库龄365天以上")
    Integer age365plus;

    /* ===== 对比（时间段接口 wideListByPeriod 使用；无数据时为 null，前端显示 '-'） =====
     * xxxCmp = 对比区间的值；xxxDelta = (本期-对比期)/对比期*100，单位%。
     * 仅销售类有按天历史表(t_orders_summary)支撑，其余指标为 null。 */
    @ApiModelProperty("对比期-销量")
    Integer salesCmp;
    @ApiModelProperty("销量对比变化率(%)")
    BigDecimal salesDelta;
    @ApiModelProperty("对比期-订单量")
    Integer orderCmp;
    @ApiModelProperty("订单量对比变化率(%)")
    BigDecimal orderDelta;
    @ApiModelProperty("对比期-销售额")
    BigDecimal salesAmountCmp;
    @ApiModelProperty("销售额对比变化率(%)")
    BigDecimal salesAmountDelta;
    @ApiModelProperty("主区间实际天数(不足自定义区间时按数据覆盖天数)")
    Integer periodDays;
    @ApiModelProperty("对比模式回显: yoy/mom/custom/none")
    String compareMode;

    // ===== 评论洞察/退货（官方 Customer Feedback API 话题级数据，非商品星级/评论总数）=====
    @ApiModelProperty("主要负面话题(负面话题中starRatingImpact最高者)")
    String majorNegativeTopic;
    @ApiModelProperty("负面话题提及人数(话题级,非评论总数)")
    Integer negativeMentions;
    @ApiModelProperty("负面话题星级影响分(话题级,非商品星级)")
    BigDecimal negativeStarImpact;
    @ApiModelProperty("30日退货数")
    Integer returnCount;
}
