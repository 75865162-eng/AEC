package com.aec.amazon.strategy.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;

/**
 * P1 库存健康度结果（复用补货结果，叠加五档风险优先分档）。
 */
@Data
@TableName("product_inventory_health")
@ApiModel(value = "ProductInventoryHealth", description = "库存健康度-五档风险优先")
public class ProductInventoryHealth implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long sellerAccountId;
    private Long shopid;
    private Long groupid;
    private String sku;
    private String asin;
    private String marketplaceid;

    private Integer fbaAvailable;
    private Integer inboundConfirmed;
    private Integer salesMonth;
    private BigDecimal coverDays;
    private BigDecimal coverMonths;
    private BigDecimal supplyMonths;

    @ApiModelProperty("马上断货/库存不足/库存合适/库存冗余/严重积压/NEEDS_DATA")
    private String healthStatus;
    private Integer riskLevel;
    private Boolean overstockFlag;
    private Date stockoutDate;
    private Date arriveDate;
    private Integer gapDays;

    private Boolean dataEnough;
    private BigDecimal sourceCoverDays;
    private String sourceStatus;
    private String calcVersion;
    private Date calcTime;
    private Date createdAt;
    private Date updatedAt;
}
