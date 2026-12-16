package com.aec.amazon.strategy.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * P1 商品经营标签（组合式，三来源，可人工锁定）。
 * 维度：A生命周期 / B库存健康 / C经营策略 / D季节属性 / F经营目标。
 */
@Data
@TableName("product_strategy_tags")
@ApiModel(value = "ProductStrategyTag", description = "商品经营标签")
public class ProductStrategyTag implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long sellerAccountId;
    private String sku;
    private String asin;
    private String marketplaceid;

    @ApiModelProperty("维度 A/B/C/F（季节 D 维已下线）")
    private String dimension;
    @ApiModelProperty("标签代码")
    private String tagCode;
    @ApiModelProperty("来源 MANUAL/SYSTEM/AGENT_PROPOSAL")
    private String source;
    private Boolean locked;
    private Date effectiveFrom;
    private Date effectiveTo;
    private String reason;
    private String ruleVersion;
    private Date calcTime;
    private Long operator;
    private Date createdAt;
    private Date updatedAt;
}
