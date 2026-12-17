package com.aec.amazon.inventory.pojo.vo;

import java.math.BigDecimal;
import java.util.Date;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

/**
 * 补货计算取数VO：一次SQL批量取出的原始字段，Java层据此计算加权日均与各补货指标。
 *
 * @author aec team
 * @since 2026-12-06
 */
@Data
@ApiModel(value = "ReplenishCalcSourceVo", description = "补货计算原始取数")
public class ReplenishCalcSourceVo {

    @ApiModelProperty("本地SKU")
    private String msku;
    @ApiModelProperty("平台SKU")
    private String sku;
    @ApiModelProperty("ASIN")
    private String asin;
    @ApiModelProperty("店铺分组ID")
    private String groupid;
    @ApiModelProperty("站点")
    private String marketplaceid;
    @ApiModelProperty("商品图片")
    private String image;
    @ApiModelProperty("商品名称")
    private String pname;
    @ApiModelProperty("负责人")
    private String owner;
    @ApiModelProperty("产品状态")
    private String productStatus;
    @ApiModelProperty("上架日期(新品判定)")
    private Date openDate;

    @ApiModelProperty("当日销量(订单口径)")
    private Integer salesToday;
    @ApiModelProperty("近7日销量(订单口径)")
    private Integer salesSeven;
    @ApiModelProperty("近15日销量(订单口径)")
    private Integer salesFifteen;
    @ApiModelProperty("近30日销量(订单口径)")
    private Integer salesMonth;
    @ApiModelProperty("近7日发货量")
    private Integer shippedT7;
    @ApiModelProperty("近30日发货量")
    private Integer shippedT30;
    @ApiModelProperty("近60日发货量")
    private Integer shippedT60;
    @ApiModelProperty("近90日发货量")
    private Integer shippedT90;
    @ApiModelProperty("销量数据统计截止")
    private Date dataCutoff;

    @ApiModelProperty("FBA可售库存")
    private Integer fbaAvailable;
    @ApiModelProperty("FBA预留库存")
    private Integer fbaReserved;
    @ApiModelProperty("FBA在途-发货中")
    private Integer fbaInboundWorking;
    @ApiModelProperty("FBA在途-已发货")
    private Integer fbaInboundShipped;
    @ApiModelProperty("FBA在途-接收中")
    private Integer fbaInboundReceived;
    @ApiModelProperty("库存快照日期")
    private Date snapshotDate;

    @ApiModelProperty("海外仓可用库存")
    private Integer overseaQty;
    @ApiModelProperty("海外仓到FBA在途")
    private Integer overseaToFbaQty;
    @ApiModelProperty("国内仓可用库存")
    private Integer domesticQty;
    @ApiModelProperty("国内仓锁定库存")
    private Integer domesticLockedQty;
    @ApiModelProperty("采购在途(已审核未入库)")
    private Integer purchaseOnway;
    @ApiModelProperty("采购未交货")
    private Integer purchaseUndelivered;
    @ApiModelProperty("商品详情工作簿JSON(含旺季12月档位peakSeasonWeights)")
    private String workbookDetail;
}
