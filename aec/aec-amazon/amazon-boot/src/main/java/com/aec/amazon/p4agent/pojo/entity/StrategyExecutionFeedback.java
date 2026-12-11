package com.aec.amazon.p4agent.pojo.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * P4 效果学习反馈表：记录决策执行前后的真实效果，供偏差分析与权重校准（不改规则）。
 *
 * <p>唯一键 uk_decision_period(decision_id, period)，不含可空 seller_account_id。
 * 调价前后 ACOS/曝光/订单变化均为真实值；缺失保留 null，不补零。</p>
 */
@Data
@TableName("strategy_execution_feedback")
public class StrategyExecutionFeedback {
    private Long id;
    private String decisionId;
    private String sku;
    private String marketplaceid;
    private String period;

    /** 调价/决策前真实值 */
    private BigDecimal acosBefore;
    private BigDecimal exposureBefore;
    private BigDecimal ordersBefore;
    private BigDecimal profitBefore;
    /** 决策后真实值 */
    private BigDecimal acosAfter;
    private BigDecimal exposureAfter;
    private BigDecimal ordersAfter;
    private BigDecimal profitAfter;
    /** 预测 vs 实际（偏差分析） */
    private BigDecimal forecastValue;
    private BigDecimal actualValue;
    /** 是否有效样本（低基数/断货期不计入学习） */
    private Boolean validSample;
    private String ruleVersion;
    private Date createdAt;
}
