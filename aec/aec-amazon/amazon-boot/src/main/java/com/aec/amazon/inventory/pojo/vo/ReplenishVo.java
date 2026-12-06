package com.aec.amazon.inventory.pojo.vo;

import java.math.BigDecimal;
import java.util.Date;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * <p>
 * 补货建议视图对象
 * </p>
 *
 * @author aec team
 * @since 2026-12-06
 */
@Data
@EqualsAndHashCode(callSuper = false)
@ApiModel(value = "ReplenishVo对象", description = "补货建议")
public class ReplenishVo {

    @ApiModelProperty("本地SKU")
    private String msku;

    @ApiModelProperty("平台SKU")
    private String sku;

    @ApiModelProperty("ASIN")
    private String asin;

    @ApiModelProperty("商品图片")
    private String image;

    @ApiModelProperty("商品名称")
    private String pname;

    @ApiModelProperty("店铺")
    private String gname;

    @ApiModelProperty("站点")
    private String market;

    @ApiModelProperty("负责人")
    private String owner;

    @ApiModelProperty("FBA可用库存")
    private Integer available;

    @ApiModelProperty("FBA在途(工作中+已发货)")
    private Integer instock;

    @ApiModelProperty("近7日销量")
    private Integer salesSeven;

    @ApiModelProperty("日均销量(近7日/7)")
    private BigDecimal avgSales;

    @ApiModelProperty("可售天数(FBA可用/日均销量)")
    private BigDecimal sellableDays;

    @ApiModelProperty("备货周期(头程+安全天数)")
    private Integer leadDays;

    @ApiModelProperty("建议补货量")
    private Integer suggestQty;

    @ApiModelProperty("预计断货日期(今日+可售天数)")
    private Date stockoutDate;

    @ApiModelProperty("是否断货预警(可售天数<预警天数)")
    private Integer warning;

    @ApiModelProperty("库存快照更新时间")
    private Date snapshotDate;
}
