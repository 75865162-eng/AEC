package com.aec.amazon.strategy.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.annotations.ApiModel;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;

/**
 * P1 需求预测（P0 加权日均唯一基数 + 权重比 1~10 倍 + 置信度三级 + 低基数风险）。
 * 缺失输出 NEEDS_DATA，窗口预测留 NULL，不补零。
 * 总需求 = 自然需求预测 + 广告增量预测，绝不把历史广告归因计入总需求重复计算。
 */
@Data
@TableName("product_demand_forecasts")
@ApiModel(value = "ProductDemandForecast", description = "商品需求预测")
public class ProductDemandForecast implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long sellerAccountId;
    private String sku;
    private String asin;
    private String marketplaceid;

    // 多窗口输入
    private Integer salesToday;
    private Integer salesSeven;
    private Integer salesFifteen;
    private Integer salesMonth;

    // 唯一基数：P0 加权日均 avg_sales（店铺日销公式），以及 P0 数据充足标记
    private BigDecimal avgSales;
    private Boolean dataEnough;

    // 预测输出
    private BigDecimal forecast30;
    private BigDecimal forecast60;
    private BigDecimal forecast90;

    // 自然/广告增量分离
    private BigDecimal naturalForecast;
    private BigDecimal adIncremental;

    // 模式与置信度
    private String mode;             // 单一口径 P0_AVG_DAILY
    private String confidence;       // HIGH/MEDIUM/LOW/NEEDS_DATA(无有效P0基数,不生成预测)
    private Boolean lowBaseRisk;     // 低基数风险：须人工确认
    private String trend;            // UP/FLAT/DOWN
    private BigDecimal baseWeight;
    private BigDecimal targetWeight;
    private String formulaVersion;

    // ===== 历史同窗口(去年目标月+后2月)销量：置信度诊断展示 + 降级判定，不参与预测公式 =====
    private String histRefMonths;    // 参考月份列表,如 "11,12,1"
    private String histMonthQty;     // 三月销量JSON,如 {"11":120,"12":95,"1":88}
    private String histDataStatus;   // VALID/PARTIAL_HISTORY/NO_HISTORY_SALES/NO_HISTORY
    private Boolean histComplete;    // 三月齐全(缺任一月或为0=false) → 置信度最多 MEDIUM

    private String reason;
    private Date calcTime;
    private Date createdAt;
    private Date updatedAt;

    // ===== 展示字段（非表列，查询后按SKU从商品主档补齐，不参与计算/落库）=====
    @TableField(exist = false)
    private String image;
    @TableField(exist = false)
    private String groupname;
    @TableField(exist = false)
    private String marketplacename;
}
