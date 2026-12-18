package com.aec.amazon.adv.batch.service;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import com.aec.amazon.adv.batch.pojo.AutoKeywordRule;
import com.aec.common.user.UserInfo;

/** 自动加词（搜索词转精准加投）服务 */
public interface IAutoKeywordService {

    /** 规则 CRUD */
    List<AutoKeywordRule> listRules(String profileid, String ruleState);
    AutoKeywordRule getRule(Long id);
    AutoKeywordRule saveRule(AutoKeywordRule rule, UserInfo user);
    void deleteRule(Long id);

    /** 手动/定时触发：执行单条规则扫描并加词。operator=null 时用系统身份 */
    Map<String, Object> executeRule(Long ruleId, UserInfo operator);

    /** 定时真实写入入口：realWrite=true 时忽略全局 dryRun，直接写 Amazon */
    Map<String, Object> executeRule(Long ruleId, UserInfo operator, boolean realWrite);

    /** 只读扫描：返回全部候选词及状态，供前端候选清单展示 */
    Map<String, Object> previewRule(Long ruleId, UserInfo operator);

    /** 手动执行候选清单中选中的词；仍受全局 dryRun 开关约束 */
    Map<String, Object> executeCandidates(Long ruleId, List<String> candidateKeys, UserInfo operator);

    /** 手动再次执行选中的失败日志（真实写入 Amazon，逐条更新审计结果） */
    Map<String, Object> retryFailed(List<Long> logIds, UserInfo operator);

    /** 定时入口：扫描所有 ENABLED 规则 */
    Map<String, Object> executeAll();

    /** 查询执行日志 */
    List<Map<String, Object>> queryLogs(Long ruleId, String profileid, String action, Integer limit);

    /** 确保规则对应的 Quartz 定时任务已注册（新增规则时调用） */
    void ensureScheduler();
}
