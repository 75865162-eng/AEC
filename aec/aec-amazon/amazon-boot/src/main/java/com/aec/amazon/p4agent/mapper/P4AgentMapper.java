package com.aec.amazon.p4agent.mapper;

import com.aec.amazon.p4agent.pojo.entity.AgentDecisionEvidence;
import com.aec.amazon.p4agent.pojo.entity.AgentDecisionRecord;
import com.aec.amazon.p4agent.pojo.entity.StrategyExecutionFeedback;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * P4 Agent Mapper：读 P0~P3 真实结果表装配决策上下文，幂等写决策记录/证据/反馈。
 */
@Mapper
public interface P4AgentMapper extends BaseMapper<AgentDecisionRecord> {

    /** 读决策源：profit_v2 + tags + health + forecast + replenish_scenarios + adv 漏斗，LEFT JOIN 聚合到 SKU */
    List<Map<String, Object>> selectDecisionSource(@Param("limit") Integer limit);

    /** 读广告漏斗（t_product_in_adv，db_amazon） */
    List<Map<String, Object>> selectAdvFunnel();

    /** 读 P0 利润 v2 结果 */
    List<Map<String, Object>> selectProfitSource();

    /** 读 P1 库存健康 */
    List<Map<String, Object>> selectHealthSource();

    /** 读 P1 需求预测 */
    List<Map<String, Object>> selectForecastSource();

    /** 读 P1 经营标签（A/B/C/D/F 维） */
    List<Map<String, Object>> selectTags();

    /** 幂等写决策记录：唯一键 uk_decision_id */
    int upsertRecord(@Param("r") AgentDecisionRecord r);

    /** 幂等写证据快照：唯一键 uk_decision */
    int upsertEvidence(@Param("e") AgentDecisionEvidence e);

    /** 幂等写效果反馈：唯一键 uk_decision_period */
    int upsertFeedback(@Param("f") StrategyExecutionFeedback f);

    /** 查询决策记录（按状态/优先级/周期过滤） */
    List<AgentDecisionRecord> selectRecords(@Param("state") String state,
                                            @Param("priority") String priority,
                                            @Param("period") String period,
                                            @Param("limit") Integer limit);

    /** KPI 统计：三态分布/优先级分布/影子数/人工否决数 */
    List<Map<String, Object>> kpiByState(@Param("period") String period);
    List<Map<String, Object>> kpiByPriority(@Param("period") String period);

    /** 人工否决：仅改状态与原因，反馈用于优化但不改规则 */
    int rejectDecision(@Param("decisionId") String decisionId, @Param("reason") String reason);

    /** 效果学习样本：读反馈表真实样本 */
    List<Map<String, Object>> selectFeedbackSamples(@Param("limit") Integer limit);
}
