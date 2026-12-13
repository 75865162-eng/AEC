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

    /**
     * P0-6 Agent 闸门：一次性加载所有未闭环（OPEN/IN_PROGRESS）问题，按对象关联决策。
     * 只读取必要列，供按 sku+marketplace 聚合，避免逐 SKU 查询（N+1）。
     */
    List<Map<String, Object>> queryOpenIssuesForGate();
}
