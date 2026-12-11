package com.aec.amazon.profit.pojo.entity;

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
 * 统一利润引擎结果 v2（P0 可信数据底座）。
 *
 * <p>对应表 t_profit_result_v2。毛利润与毛利率由 UniformProfitEngine 一次计算同源产出，
 * 缺失成本项保留 null 并通过 dataCompleteness / missingItems 标注，不补零。</p>
 *
 * @see com.aec.amazon.profit.engine.UniformProfitEngine
 */
@Data
@TableName("t_profit_result_v2")
@ApiModel(value = "ProfitResultV2", description = "统一利润引擎结果v2")
public class ProfitResultV2 implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    @ApiModelProperty("粒度 SKU/ASIN/PARENT/DAY/MONTH")
    private String scopeType;
    private String sku;
    private String asin;
    private String parentasin;
    private Long shopId;
    private Long sellerAccountId;
    private Long groupid;
    private String marketplace;

    @ApiModelProperty("统计周期(月/日)")
    private Date period;
    private String currency;

    // ===== 收入项 =====
    private BigDecimal salesIncome;
    private BigDecimal salesAdjust;
    private BigDecimal otherIncome;

    // ===== 扣减项（null = 未采集，不补零）=====
    private BigDecimal platformFee;
    private BigDecimal refundFee;
    private BigDecimal adFee;
    private BigDecimal storageFee;
    private BigDecimal purchaseCost;
    private BigDecimal inboundCost;
    private BigDecimal customFee;

    // ===== 同源产出 =====
    private BigDecimal grossProfit;
    private BigDecimal grossMargin;

    // ===== 可追溯与质量 =====
    private BigDecimal dataCompleteness;
    private String missingItems;
    private String calcVersion;
    private String rawDataVersion;
    private String costVersion;
    private Date calcTime;
    private String calcScope;
    private String recalcReason;
    private Date createdAt;
    private Date updatedAt;
}
