package com.aec.amazon.dq.service;

import com.aec.amazon.dq.pojo.entity.DqIssue;
import com.aec.amazon.dq.pojo.entity.DqRule;

import java.util.List;
import java.util.Map;

/** 数据质量监测服务（第一阶段只读扫描 + 问题工作台）。 */
public interface IDqService {

    /** 全站健康总览（按严重度/业务域聚合 + 汇总数）。 */
    Map<String, Object> overview();

    /** 多条件筛选问题工作台。 */
    List<DqIssue> queryIssues(Map<String, Object> query);

    /** 服务端分页问题列表（total 与列表同 where 口径）。 */
    Map<String, Object> queryIssuesPage(Map<String, Object> query);

    /** 某问题的证据明细（可追溯到源头）。 */
    List<Map<String, Object>> queryEvidence(String issueKey);

    /** 检测规则清单。 */
    List<DqRule> queryRules(String domainCode, Integer enabled);

    /** 触发检测（人工检测）：scanType=ALL 全量, INCREMENTAL 增量；返回本次扫描统计。 */
    Map<String, Object> runScan(String scanType, String ruleCode);

    /** Phase0 看门狗：最近一次成功扫描超过 26h 则生成/更新 SCAN_STALE P0 问题，恢复则自动闭环。 */
    Map<String, Object> runWatchdog();

    /** 公式与指标字典（区分实际代码公式 vs 业务期望公式）。 */
    List<Map<String, Object>> queryFormulas(String domainCode);

    /** API→DB 链路记录。 */
    List<Map<String, Object>> querySyncChain(String taskName, Integer limit);

    /**
     * P0-7b：从真实报表请求记录（t_report_requestrecord）派生同步链路快照写入 t_dq_sync_chain。
     * 只映射可确认的真实字段（请求时间/处理状态/最近成功/错误日志）；无法确认的分段计数一律 NULL，
     * 不反推、不补 0。按 sync_key 幂等。返回本次派生/更新条数。
     */
    int refreshSyncChain(Integer limit);

    /** 更新问题状态（修复任务流转）；第一阶段仅状态流转，不改业务数据。 */
    int updateIssueStatus(String issueKey, String status, String assignedUserId);
}
