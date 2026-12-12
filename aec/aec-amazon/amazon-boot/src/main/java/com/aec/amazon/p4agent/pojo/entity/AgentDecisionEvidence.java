package com.aec.amazon.p4agent.pojo.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * P4 决策证据快照（规划 9.6 可追溯必备）：保存所用数据范围/权重版本/库存快照/预测版本/公式版本/置信度。
 *
 * <p>目的：能解释"为什么昨天库存合适今天就冗余"，支撑 Agent 回顾与审计。
 * 唯一键 uk_decision(decision_id)，一个决策一条证据快照。</p>
 */
@Data
@TableName("agent_decision_evidence")
public class AgentDecisionEvidence {
    private Long id;
    private String decisionId;
    private String sku;
    private String marketplaceid;
    /** 数据范围：db_amazon P0~P3 真实结果表 */
    private String dataScope;
    private String dataDate;
    /** 12月权重版本 */
    private String weightVersion;
    /** 库存快照（JSON） */
    private String inventorySnapshot;
    /** 在途批次（JSON） */
    private String arrivalBatches;
    /** 预测公式版本 */
    private String forecastVersion;
    /** 预测置信度 */
    private String forecastConfidence;
    /** 规则版本 */
    private String ruleVersion;
    /** 计算版本 */
    private String calcVersion;
    /** 完整证据 JSON */
    private String evidenceJson;
    private Boolean shadow;
    private Date createdAt;
}
