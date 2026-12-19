package com.aec.amazon.inventory.pojo.vo;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

/**
 * 补货建议结果VO：与 t_replenish_result 字段一一对应，承载完整计算过程供详情追溯。
 *
 * @author aec team
 * @since 2026-12-06
 */
@Data
@ApiModel(value = "ReplenishResultVo", description = "补货建议计算结果(可追溯)")
public class ReplenishResultVo {

    private Long id;
    private String shopid;
    private String groupid;
    private String msku;
    private String sku;
    private String asin;
    private String marketplaceid;
    /** 展示用：站点国别缩写(US/CA/MX/BR)，查询时由 t_marketplace 带出，不落库 */
    private String market;
    /** 展示用：店铺名(如 Aecob)，查询时由 t_amazon_group 带出，不落库 */
    private String shopName;
    private String image;
    private String pname;
    private String owner;
    private String productStatus;

    private Integer salesToday;
    private Integer salesSeven;
    private Integer salesFifteen;
    private Integer salesMonth;
    private Integer shippedT7;
    private Integer shippedT30;
    private Integer shippedT60;
    private Integer shippedT90;
    private Boolean dataEnough;

    private BigDecimal avgSales;
    private String formula;
    private Date dataCutoff;

    /** 淡旺季：基准月销量(近30天销量) */
    private BigDecimal baseMonthSales;
    /** 淡旺季：当前月档位 */
    private Integer currentMonthTier;
    /** 淡旺季：到货月档位 */
    private Integer targetMonthTier;
    /** 淡旺季：本次应用强度快照 */
    private BigDecimal seasonIntensity;
    /** 淡旺季：权重比 R=到货月权重÷当前月权重（系数1~10倍，低于1按1、高于10按10；开关关闭/无权重→1） */
    private BigDecimal seasonFactor;
    /** 淡旺季：预估月销量=近30天销量×R */
    private BigDecimal forecastMonthSales;

    private Integer fbaAvailable;
    private Integer fbaReserved;
    private Integer fbaInboundWorking;
    private Integer fbaInboundShipped;
    private Integer fbaInboundReceived;
    private Integer overseaQty;
    private Integer overseaToFbaQty;
    private Integer domesticQty;
    private Integer domesticLockedQty;
    private Integer purchaseOnway;
    private Integer purchaseUndelivered;

    private Integer availableForSale;
    private Integer inventoryPosition;
    private BigDecimal coverDays;
    private Integer leadDays;
    private String leadDetail;
    private Integer routeType;
    private Date stockoutDate;
    private Date arriveDate;

    private Integer targetStock;
    private Integer suggestQty;
    private Integer moq;
    private Integer packSize;
    private Integer finalQty;
    private Date suggestPurchaseDate;
    private Date suggestShipDate;
    private Date suggestArriveDate;
    private String suggestChannel;
    private String stockoutStatus;
    private String priority;
    private String reason;

    private Long ruleId;
    private Long ruleVersionId;
    private String planStatus;
    private Date calcTime;
    private Date createdate;
    private Date opttime;

    // ---- 历史同期销量叠加层（P2，v2.0）----
    private BigDecimal histCoef;          // 历史叠加系数=clamp(1+(histIndex−sysIndex)×α,0.7,1.3)
    private BigDecimal histIndex;         // 历史季节指数=去年目标窗口日均÷去年全年日均
    private BigDecimal sysIndex;          // 系统季节指数=窗口加权权重÷全年加权权重(§4.3)
    private String historyDataStatus;     // 历史数据质量状态
    private String historyDetail;         // 历史系数溯源JSON
    private String calcVersion;           // 计算引擎版本

    // ---- 父SKU聚合（仅 groupBy=parentsku 列表返回，不落库）----
    /** 父ASIN：亚马逊Catalog API回填的t_product_info.parentAsin（父行与子行都带，供前端展示父ASIN与展开） */
    private String parentAsin;
    /** 父SKU键=父ASIN对应的父商品本地SKU（无父商品行时回退父ASIN） */
    private String parentMsku;
    /** 聚合行包含的子SKU数量（仅父行有值；子行/独立行为 null） */
    private Integer childCount;
    /** 聚合行包含的子行 id 列表（详情/加入计划用） */
    private List<Long> childIds;
    /** 父行下挂的子SKU明细（点击父行展开；子行/独立行为 null） */
    private List<ReplenishResultVo> children;
    /** 表格行唯一键（row-key）：父行 P|shop|marketplace|parentAsin，子行/独立行 C|id */
    private String rowKey;
}
