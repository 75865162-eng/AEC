package com.aec.amazon.p4agent.service;

import com.aec.amazon.p4agent.pojo.entity.AgentDecisionRecord;
import com.aec.amazon.p4agent.pojo.dto.ShadowDecision;

import java.util.List;
import java.util.Map;

/**
 * P4 Agent 影子决策服务。
 *
 * <p>安全底线：只产出 SHADOW 草稿与决策留痕，永不写亚马逊、不下采购单、不改经营规则。
 * 全面启用须另行授权并通过影子运行门禁。</p>
 */
public interface IP4AgentService {

    /** 单 SKU 影子决策（可指定周期，不写库） */
    ShadowDecision decide(String sku, String marketplaceid, String period);

    /**
     * 每日影子决策编排（dryRun=true 只算不写库）。
     * 读取 P0~P3 真实结果表 → 五级优先级冲突判定 → 产出 SHADOW 草稿。
     */
    Map<String, Object> runDaily(boolean dryRun, String period, Integer limit);

    /** 查询决策记录 */
    List<AgentDecisionRecord> queryRecords(String state, String priority, String period, Integer limit);

    /** KPI：三态/优先级分布 + 今日提醒 */
    Map<String, Object> kpi(String period);

    /** 人工否决（反馈用于优化，不改规则） */
    Map<String, Object> reject(String decisionId, String reason);

    /** 效果学习：预测偏差 + 权重校准建议（只出建议不改库） */
    Map<String, Object> learning(Integer limit);
}
