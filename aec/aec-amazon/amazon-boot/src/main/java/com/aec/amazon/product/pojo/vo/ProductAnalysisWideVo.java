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

    // ===== 利润（复用 t_product_in_profit 生产口径）=====
    @ApiModelProperty("毛利润(复用AEC profit_week=单件毛利×7日销量,未扣广告费)")
    BigDecimal grossProfit;
    @ApiModelProperty("毛利率(复用AEC margin_week)")
    BigDecimal grossMargin;
    @ApiModelProperty("平均毛利润(复用AEC 单件毛利 deatail.profit,即 profit_week/7日销量)")
    BigDecimal avgGrossProfit;
    @ApiModelProperty("毛利诊断:" +
            "ok=已算出真实毛利; missing_cost=缺本地采购成本; missing_fba_fee=缺亚马逊FBA费用报表(无法自动算FBA费/佣金); " +
            "missing_sale=近30天无销量(不进入毛利计算); other=其他原因。前端据此展示缺口并引导补录。")
    String profitDiagnosis;
    @ApiModelProperty("本地采购成本(ERP物料 price,缺失为null)")
    BigDecimal localCost;
    @ApiModelProperty("是否有亚马逊FBA费用报表数据")
    Boolean fbaFeeReady;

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
