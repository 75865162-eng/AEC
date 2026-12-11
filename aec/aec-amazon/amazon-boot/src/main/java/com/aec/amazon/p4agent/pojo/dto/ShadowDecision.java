package com.aec.amazon.p4agent.pojo.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * P4 影子决策输出。
 *
 * <p>安全底线：本对象只承载"建议草稿"，永不写亚马逊、永不自动下采购单、永不自动改经营规则。
 * 每条决策带 SHADOW 标记与决策 ID，与真实决策严格区分；confirm 须走人工审核闭环。</p>
 */
@Data
public class ShadowDecision {
    /** 决策 ID：sku|market|period|ruleVersion 的稳定哈希，防重复执行（E14） */
    private String decisionId;
    private String sku;
    private String asin;
    private String marketplaceid;
    private String decisionPeriod;

    /** 影子标记，恒为 true（不与真实决策混淆） */
    private Boolean shadow = true;
    /** 三层状态：EXECUTABLE_DRAFT / NEEDS_REVIEW / BLOCKED */
    private String decisionState;
    /** 命中的最高优先级：P0~P4 */
    private String priority;
    /** 优先级说明 */
    private String priorityReason;
    /** 经营动作建议：CONTROL_SALES/PROTECT_PROFIT/BALANCE/ACCELERATE_TURNOVER/CLEAR_STOCK/HOLD/NEEDS_DATA */
    private String action;
    /** 广告策略方向（草稿文案，不执行） */
    private String adGoal;
    /** 补货策略方向（草稿文案，不下单） */
    private String replenishGoal;

    /** 冲突列表（8 类冲突库命中项） */
    private List<String> conflicts = new ArrayList<>();
    /** 关键数据缺失原因（BLOCKED 时必填） */
    private String blockedReason;

    /** 带利润预期目标的分析报告（草稿） */
    private String analysisNote;
    /** 证据快照：数据范围/权重版本/库存快照/预测版本/规则版本/置信度 */
    private Map<String, Object> evidence = new LinkedHashMap<>();

    /** 草稿动作行（state/bid 互斥，P 列备注保留规则/原价/库存原因） */
    private List<DraftAction> draftActions = new ArrayList<>();

    private String ruleVersion;
    private java.util.Date calcTime;

    @Data
    public static class DraftAction {
        private String sku;
        private String keyword;
        /** state=PAUSE/ENABLE 或 bid=具体出价，二者互斥 */
        private String state;
        private BigDecimal bid;
        /** P 列备注：规则/原价/库存原因 */
        private String note;
    }
}
