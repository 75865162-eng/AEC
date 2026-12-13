package com.aec.amazon.p4agent.pojo.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * P4 影子决策输入上下文：聚合 P0~P3 的真实计算结果。
 *
 * <p>本 DTO 不依赖任何 ORM 实体，仅承载决策所需字段。所有字段来自真实计算结果表；
 * 缺失字段保持 null，由引擎按数据真实性红线降级为 BLOCKED / NEEDS_DATA，严禁补零。</p>
 */
@Data
public class DecisionContext {
    private Long sellerAccountId;
    private Long shopid;
    private String marketplaceid;
    private String sku;
    private String asin;

    // ===== P0 利润底线 =====
    /** 毛利率（小数，如 0.25）；null=利润数据缺失 */
    private BigDecimal grossMargin;
    /** 单位贡献利润；null=缺失 */
    private BigDecimal unitContributionProfit;
    /** 利润口径完整率 0~1 */
    private BigDecimal profitCompleteness;

    // ===== P1 标签/健康/预测 =====
    /** 生命周期标签 A_NEW/A_GROWTH/A_MATURE/A_DECLINE/NEEDS_DATA */
    private String lifecycleTag;       // A 维
    /** 库存健康标签 B_HEALTHY/B_LOW/B_OUT_OF_STOCK/B_OVERSTOCK/NEEDS_DATA */
    private String healthTag;          // B 维
    /** 经营策略标签 C：C_CLEAR_STOCK 等 */
    private String strategyTag;        // C 维
    /** 库存健康状态（引擎口径：S_OUT/S_LOW/S_OK/S_HIGH/NEEDS_DATA） */
    private String healthStatus;
    /** 需求预测置信度 HIGH/MEDIUM/LOW */
    private String forecastConfidence;
    /** 低基数风险 */
    private Boolean lowBaseRisk;
    /** 30 天需求预测 */
    private BigDecimal forecast30;

    // ===== P2 广告漏斗 =====
    private BigDecimal acos7;
    private BigDecimal ctr7;
    private BigDecimal cvr7;
    private BigDecimal adSpend7;
    private Long adImpressions7;
    private Long adOrders7;
    /** 广告报表是否已更新（数据门禁 E07） */
    private Boolean adReportFresh;

    // ===== P3 补货场景 =====
    /** 补货预警 STOCKOUT/OVERSTOCK/NONE/NEEDS_DATA */
    private String replenishAlert;
    /** 首次断货距今天数 */
    private Integer firstStockoutDay;
    /** 最晚发货日是否紧迫（已过期或临近） */
    private Boolean shipUrgent;
    /** 旺季阶段 PRE_SEASON/IN_SEASON/POST_SEASON/NORMAL/NEEDS_DATA */
    private String seasonPhase;

    // ===== 人工/门禁 =====
    /** 运营人工锁定：AI 不得自动覆盖（E12） */
    private Boolean manuallyLocked;
    /** 数据是否异常/过期（P0 门禁，最高优先级 E07） */
    private Boolean dataStale;

    // ===== P0-6 数据质量中心（DHC）闸门 =====
    /** 该对象未闭环 P0 问题数；null=未接入检测(不触发门禁)，>0=BLOCKED。按 SKU 关联，不扩大到全站。 */
    private Integer dqOpenP0Count;
    /** 该对象未闭环 P1 问题数；null=未接入检测，>0=降为 NEEDS_REVIEW。 */
    private Integer dqOpenP1Count;
    /** DQ 闸门证据摘要（规则码/站点/问题键），可追溯到监测中心源头；null=无 */
    private String dqGateEvidence;

    /** 决策周期（如 2026-12-11），配合 decisionId 防重复（E14） */
    private String decisionPeriod;
}
