package com.aec.amazon.p4agent.pojo.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * P4 Agent 决策记录：每条影子决策一行，按 decision_id 幂等。
 *
 * <p>唯一键 uk_decision_id(decision_id)，不含可空 seller_account_id，避免 NULL 导致唯一键失效重算累加。
 * 人工否决后写 feedback（不改规则），Agent 不据否决自行改经营规则。</p>
 */
@Data
@TableName("agent_decision_records")
public class AgentDecisionRecord {
    private Long id;
    private String decisionId;
    private Long sellerAccountId;
    private Long groupid;
    private Long shopid;
    private String marketplaceid;
    private String sku;
    private String asin;
    private String decisionPeriod;

    /** 影子标记，恒 1 */
    private Boolean shadow;
    /** 三态：EXECUTABLE_DRAFT / NEEDS_REVIEW / BLOCKED */
    private String decisionState;
    /** 最高优先级 P0~P4 */
    private String priority;
    private String priorityReason;
    /** 经营动作建议 */
    private String action;
    private String adGoal;
    private String replenishGoal;
    /** 冲突 JSON 数组 */
    private String conflictsJson;
    private String blockedReason;
    private String analysisNote;
    /** 草稿动作 JSON（DraftAction 列表） */
    private String draftActionsJson;
    private String ruleVersion;
    private String calcVersion;
    private Date calcTime;

    /** 人工审核状态：PENDING / APPROVED / REJECTED（影子模式默认 PENDING） */
    private String reviewStatus;
    /** 人工否决原因（E07/A7）：库存不准/预测不准/广告不合理/即将下架/供应商无法供货/特殊安排 */
    private String rejectReason;
    private Date reviewedAt;

    private Date createdAt;
    private Date updatedAt;
}
