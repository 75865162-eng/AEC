package com.aec.amazon.adv.strategy.pojo.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * P2 广告策略决策输入：聚合 P1 标签/预测/库存 + 广告漏斗 + P0 利润口径。
 * 纯 DTO，不依赖任何 ORM 实体，保持 aec-amazon-adv 模块独立。
 */
@Data
public class StrategyInput {
    private String sku;
    private String asin;
    private String marketplaceid;

    // ===== P1 标签（来自 aec-amazon strategy）=====
    private String lifecycleTag;     // A维：A_NEW/A_GROWTH/A_MATURE/A_DECLINE
    private String healthTag;        // B维：B_OUT_OF_STOCK/B_LOW/B_HEALTHY/B_OVERSTOCK
    private String healthStatus;     // 库存健康原文：马上断货/库存不足/库存合适/库存冗余
    private String seasonTag;        // D维：D_PEAK/D_NORMAL/D_LOW
    private String goalTag;          // F维：F_GROWTH/F_PROFIT/F_CLEARANCE/F_HOLD
    private String strategyTag;      // C维：经营策略（覆盖规则）

    // ===== P1 需求/库存预测 =====
    private BigDecimal forecast30;   // 未来30天预测销量
    private BigDecimal coverMonths;  // FBA覆盖月数
    private BigDecimal supplyMonths; // 总供给月数
    private Integer gapDays;         // 断货缺口天数(>0=断货)

    // ===== 广告漏斗（来自 t_product_in_adv 7天）=====
    private String funnelStatus;     // 由 FunnelDiagnosisService 判定
    private Integer impressions7;
    private Integer clicks7;
    private BigDecimal ctr7;
    private BigDecimal sales7;
    private BigDecimal spend7;
    private BigDecimal acos7;
    private BigDecimal cpc7;

    // ===== P0 利润口径 =====
    private BigDecimal breakEvenAcos;  // 盈亏平衡ACoS(超过=亏损)
    private BigDecimal unitProfit;     // 单位利润

    // ===== 清库存特殊策略参数（goal=CLEARANCE 时）=====
    private BigDecimal clearanceMinProfit;  // 最低可接受利润(负数允许亏损清仓)
    private String clearanceDeadline;
    private Boolean clearanceAuthLoss;      // 是否授权亏损清仓

    // ===== 数据充分性 =====
    private Boolean dataEnough;
    private String needsDataReason;

    /** 批量场景：多条一起决策 */
    private List<StrategyInput> children;
}
