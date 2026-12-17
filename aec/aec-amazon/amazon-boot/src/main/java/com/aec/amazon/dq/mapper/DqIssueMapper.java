package com.aec.amazon.dq.mapper;

import com.aec.amazon.dq.pojo.entity.DqIssue;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 数据质量问题 Mapper：问题主表读写 + 证据明细。
 * 所有金额为字符串语义，缺失保持 NULL 不补 0。
 */
@Mapper
public interface DqIssueMapper extends BaseMapper<DqIssue> {

    /** 幂等写入问题：按 issue_key 存在则更新检测时间/次数/状态，不存在则插入。 */
    int upsertIssue(@Param("i") DqIssue issue);

    /** 多条件筛选问题（店铺/站点/域/类型/严重度/状态/时间/责任人）。 */
    List<DqIssue> queryIssues(@Param("q") Map<String, Object> q);

    /** 多条件筛选问题总数（服务端分页用，与 queryIssues 同一 where 条件）。 */
    long countIssues(@Param("q") Map<String, Object> q);

    /**
     * Phase0 自动闭环结算：仅对本轮扫描成功的规则，关闭本轮未再命中的未闭环问题。
     * 失败规则绝不调用本方法，避免"规则报错把问题误关为已解决"。
     */
    int settleIssues(@Param("ruleCodes") List<String> ruleCodes,
                     @Param("runId") Long runId,
                     @Param("resolvedBy") String resolvedBy,
                     @Param("closeReason") String closeReason);

    /** 按规则关闭全部未闭环问题（看门狗恢复时用于关闭 SCAN_STALE）。 */
    int resolveRuleIssues(@Param("ruleCode") String ruleCode,
                          @Param("resolvedBy") String resolvedBy,
                          @Param("closeReason") String closeReason);

    /** 统计某次扫描新建的问题数（first_detected_at 晚于本轮开始且 last_seen_run_id=runId）。 */
    long countOpenedByRun(@Param("runId") Long runId,
                          @Param("startedAt") java.util.Date startedAt);

    /** 全站健康总览：按严重度聚合。 */
    List<Map<String, Object>> overviewBySeverity();

    /** 全站健康总览：按业务域聚合。 */
    List<Map<String, Object>> overviewByDomain();

    /** 写入证据明细。 */
    int insertEvidence(@Param("issueKey") String issueKey,
                       @Param("refObjectType") String refObjectType,
                       @Param("refObjectId") String refObjectId,
                       @Param("rawSource") String rawSource,
                       @Param("rawValue") String rawValue,
                       @Param("note") String note);

    /** 查询某问题的证据明细（可追溯到源头）。 */
    List<Map<String, Object>> queryEvidence(@Param("issueKey") String issueKey);

    /** 更新问题状态（修复任务流转，保留前后值由调用层记录到证据表）。 */
    int updateStatus(@Param("issueKey") String issueKey,
                     @Param("status") String status,
                     @Param("assignedUserId") String assignedUserId);

    /** 修复补录后的闭环：写 resolved_at/resolved_by/close_reason/last_verified_at。 */
    int resolveIssueWithReason(@Param("issueKey") String issueKey,
                               @Param("resolvedBy") String resolvedBy,
                               @Param("closeReason") String closeReason);

    /**
     * P0-6 Agent 闸门：一次性加载所有未闭环（OPEN/IN_PROGRESS）问题，按对象关联决策。
     * 只读取必要列，供按 sku+marketplace 聚合，避免逐 SKU 查询（N+1）。
     */
    List<Map<String, Object>> queryOpenIssuesForGate();
}
