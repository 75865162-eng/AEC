package com.aec.amazon.strategy.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.annotations.ApiModel;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * P1 12月季节权重（每 ASIN 独立；父级继承子级覆盖；带版本）。
 * 权重取值 10~100；NULL=该月无权重(NEEDS_DATA，不伪造)。
 *
 * <p>数据源说明：生产 t_product_in_presale 为空表，故不伪造预销量；
 * 权重走运营配置(MANUAL)或系统默认中性(SYSTEM)，默认中性=100(不放大)。</p>
 */
@Data
@TableName("product_seasonality_weights")
@ApiModel(value = "ProductSeasonalityWeights", description = "商品12月季节权重")
public class ProductSeasonalityWeights implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long sellerAccountId;
    private String sku;
    private String asin;
    private String marketplaceid;

    private Integer w1;  private Integer w2;  private Integer w3;
    private Integer w4;  private Integer w5;  private Integer w6;
    private Integer w7;  private Integer w8;  private Integer w9;
    private Integer w10; private Integer w11; private Integer w12;

    private String inheritFrom;   // 父级SKU
    private Boolean isParent;     // 是否父级权重源
    private String source;        // MANUAL/SYSTEM/AGENT_PROPOSAL
    private String version;
    private String confidence;    // HIGH/MEDIUM/LOW
    private String reason;
    private Date calcTime;
    private Date createdAt;
    private Date updatedAt;
}
