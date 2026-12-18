package com.aec.amazon.adv.batch.service.impl;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import jakarta.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.aec.amazon.adv.batch.dao.AutoKeywordLogMapper;
import com.aec.amazon.adv.batch.dao.AutoKeywordRuleMapper;
import com.aec.amazon.adv.batch.pojo.AutoKeywordLog;
import com.aec.amazon.adv.batch.pojo.AutoKeywordRule;
import com.aec.amazon.adv.batch.dq.ConditionEvaluator;
import com.aec.amazon.adv.batch.action.AutoKeywordAction;
import com.aec.amazon.adv.batch.service.IAutoKeywordService;
import com.aec.amazon.adv.common.pojo.BaseException;
import com.aec.amazon.adv.sp.pojo.AmzAdvKeywords;
import com.aec.amazon.adv.sp.service.IAmzAdvKeywordsService;
import com.aec.common.user.UserInfo;
import com.github.miemiedev.mybatis.paginator.domain.PageBounds;
import com.github.miemiedev.mybatis.paginator.domain.PageList;

import tk.mybatis.mapper.entity.Example;

/**
 * 自动加词（搜索词转精准加投）实现。
 *
 * 数据链：搜索词报表(近N天) JOIN 文本表 JOIN 归因表 → 按 queryid 聚合
 *        → 条件组精筛(DSL) → 双重去重(已有关键词 + 已加日志)
 *        → 复用 amzCreateKeywords 按规则匹配方式写词(EXACT/PHRASE/BROAD) → 写执行日志。
 *
 * 安全护栏：
 *  - 每规则每次最多 maxAddPerRun 个词（默认20）
 *  - 双重去重，绝不重复加词
 *  - 全限定库名跨库读报表，不依赖Interceptor
 *  - 系统身份 user 仅用于审计，授权来自 profile
 */
@Service
public class AutoKeywordServiceImpl implements IAutoKeywordService {
    private static final Logger log = LoggerFactory.getLogger(AutoKeywordServiceImpl.class);

    @Resource private AutoKeywordRuleMapper ruleMapper;
    @Resource private AutoKeywordLogMapper logMapper;
    @Resource private IAmzAdvKeywordsService amzAdvKeywordsService;
    @Resource private AutoKeywordAuditWriter auditWriter;

    /**
     * 写 Amazon 总开关：默认 true（dryRun=只预演不写）。
     * 冻结口径：不写 Amazon、不开自动决策；任何执行入口默认只扫描+预览，
     * 绝不调用 amzCreateKeywords。仅当显式配置 aec.auto-keyword.dry-run=false
     * 且由负责人授权时才放行真实写库行为。
     */
    @Value("${aec.auto-keyword.dry-run:true}")
    private boolean dryRun;


    /**
     * 失败/跳过原因短句字典（P0 表达层）：面向运营的中文短句，不回显异常对象/JSON/技术堆栈。
     * 写入失败等技术异常统一收敛为短句，明细仍由 writeError 返回并落服务端日志。
     */
    private static final class Reason {
        static final String INVALID = "信息不全，无法加词";
        static final String ADDED = "已加过";
        static final String DUP = "广告组已存在该关键词";
        static final String DUP_AMAZON = "亚马逊已存在该关键词";
        static final String ADGROUP_FULL = "广告组关键词数量已达上限（1000）";
        static final String AUTO_CAMPAIGN = "自动广告活动不支持手动加词";
        static final String KEYWORD_INVALID = "关键词格式不符合亚马逊要求";
        static final String BATCH = "本批重复";
        static final String WRITE_FAILED = "写入失败，请稍后重试";
        static final String OK = "符合条件";
        private Reason() {}
    }

    /** 亚马逊 SP 手动关键词每广告组上限 */
    private static final int SP_MAX_KEYWORDS_PER_ADGROUP = 1000;

    @Override
    public List<AutoKeywordRule> listRules(String profileid, String ruleState) {
        Example e = new Example(AutoKeywordRule.class);
        Example.Criteria c = e.createCriteria();
        if (profileid != null && !profileid.trim().isEmpty()) {
            c.andEqualTo("profileid", new BigInteger(profileid));
        }
        if (ruleState != null && !ruleState.trim().isEmpty()) {
            c.andEqualTo("ruleState", ruleState);
        }
        e.setOrderByClause("updated_date desc");
        return ruleMapper.selectByExample(e);
    }

    @Override
    public AutoKeywordRule getRule(Long id) {
        return ruleMapper.selectByPrimaryKey(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AutoKeywordRule saveRule(AutoKeywordRule rule, UserInfo user) {
        Date now = new Date();
        rule.setMatchType(normalizeMatchType(rule.getMatchType(), true));
        if (rule.getBidMode() == null || rule.getBidMode().trim().isEmpty()) rule.setBidMode("FIXED");
        if (rule.getScheduleType() != null && !rule.getScheduleType().trim().isEmpty()) {
            String cron = buildCronFromSchedule(rule);
            if (cron != null) rule.setCron(cron);
        }
        if (rule.getId() == null) {
            rule.setCreatedDate(now);
            rule.setUpdatedDate(now);
            if (rule.getRuleState() == null) rule.setRuleState("ENABLED");
            ruleMapper.insertSelective(rule);
        } else {
            rule.setUpdatedDate(now);
            ruleMapper.updateByPrimaryKeySelective(rule);
        }
        return rule;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRule(Long id) {
        ruleMapper.deleteByPrimaryKey(id);
    }

    /** 系统身份：定时任务无登录态，授权来自 profile，user 仅用于审计日志 */
    private UserInfo systemUser() {
        UserInfo u = new UserInfo();
        u.setId("1");
        return u;
    }

    @Override
    public Map<String, Object> executeAll() {
        Map<String, Object> summary = new HashMap<String, Object>();
        List<AutoKeywordRule> rules = listRules(null, "ENABLED");
        int totalAdded = 0, totalSkipped = 0, totalFailed = 0, ruleRun = 0, notDue = 0;
        List<Map<String, Object>> perRule = new ArrayList<Map<String, Object>>();
        Date checkNow = new Date();
        for (AutoKeywordRule rule : rules) {
            // 每 5 分钟总入口会调用一次 executeAll：按各规则自己的定时计划判断是否到点，
            // 未到点的跳过（不扫描、不写 Amazon），到点的才执行。
            if (!isRuleDue(rule, checkNow)) { notDue++; continue; }
            try {
                // 定时入口按用户要求真实写入 Amazon（realWrite=true 忽略全局 dryRun）
                Map<String, Object> r = executeRule(rule.getId(), null, true);
                Object a = r.get("added");
                Object s = r.get("skipped");
                if (a instanceof Number) totalAdded += ((Number) a).intValue();
                if (s instanceof Number) totalSkipped += ((Number) s).intValue();
                ruleRun++;
                Object ruleErr = r.get("error");
                if (ruleErr != null && !String.valueOf(ruleErr).trim().isEmpty()) {
                    totalFailed++;
                    log.error("[auto-keyword] 规则{}定时写入返回错误: {}", rule.getId(), ruleErr);
                }
                perRule.add(r);
            } catch (Exception ex) {
                totalFailed++;
                log.error("[auto-keyword] 规则{}执行异常: {}", rule.getId(), ex.getMessage(), ex);
                Map<String, Object> err = new HashMap<String, Object>();
                err.put("ruleId", rule.getId());
                err.put("error", String.valueOf(ex.getMessage()));
                perRule.add(err);
            }
        }
        summary.put("ok", true);
        summary.put("rulesRun", ruleRun);
        summary.put("rulesNotDue", notDue);
        summary.put("totalAdded", totalAdded);
        summary.put("totalSkipped", totalSkipped);
        summary.put("totalFailedRules", totalFailed);
        summary.put("details", perRule);
        return summary;
    }

    @Override
    public Map<String, Object> executeRule(Long ruleId, UserInfo operator) {
        // 手动入口（/execute）保持原语义：受全局 dryRun 开关约束
        return executeRule(ruleId, operator, false);
    }

    @Override
    public Map<String, Object> executeRule(Long ruleId, UserInfo operator, boolean realWrite) {
        // 不包裹 @Transactional：远程亚马逊 API 调用不应与本地审计日志同处一个事务，
        // 否则 amzCreateKeywords 内部异常会把事务标记为 rollback-only，导致 FAILED 审计被回滚吞掉。
        // 定时入口 realWrite=true 忽略全局 dryRun，直接写 Amazon；手动入口仍受开关约束
        boolean write = realWrite || !dryRun;
        AutoKeywordRule rule = ruleMapper.selectByPrimaryKey(ruleId);
        if (rule == null) throw new BaseException("规则不存在");
        if (!"ENABLED".equalsIgnoreCase(String.valueOf(rule.getRuleState()))) {
            throw new BaseException("规则未启用");
        }
        UserInfo user = (operator != null) ? operator : systemUser();

        int maxAdd = rule.getMaxAddPerRun() == null ? 20 : rule.getMaxAddPerRun();
        String matchType = normalizeMatchType(rule.getMatchType(), true);

        // 1. 扫描候选（全量扫描窗口内全部搜索词，不走 LIMIT 截断；统一走条件组 DSL 精筛）
        ScanResult scan = scanCandidates(rule);
        List<Map<String, Object>> candidates = scan.matched;

        int added = 0, skipped = 0, failed = 0;
        String writeError = null;
        Date execTime = new Date();
        JSONArray toCreate = new JSONArray();
        List<AutoKeywordLog> pendingLogs = new ArrayList<AutoKeywordLog>();
        // 本批次内部去重（同一 queryid 聚合后唯一，但防御）
        java.util.Set<String> batchSeen = new java.util.HashSet<String>();
        Map<BigInteger, Integer> adgroupCountCache = new HashMap<BigInteger, Integer>();

        for (Map<String, Object> row : candidates) {
            if (added + toCreate.size() >= maxAdd) break;
            BigInteger queryid = toBigInt(row.get("queryid"));
            String queryText = str(row.get("queryText"));
            BigInteger campaignid = toBigInt(row.get("campaignid"));
            BigInteger adgroupid = toBigInt(row.get("adgroupid"));
            if (queryText == null || queryText.trim().isEmpty() || campaignid == null || adgroupid == null) {
                continue;
            }
            queryText = queryText.trim();
            // 自动投放活动没有手动关键词位；关键词文本不符合亚马逊规则的一律跳过，避免整批失败
            if (isAutoCampaignRow(row)) {
                writeSkipLog(rule, queryid, queryText, campaignid, adgroupid, row, calcAcos(row),
                        "SKIP_INVALID", Reason.AUTO_CAMPAIGN, execTime);
                skipped++;
                continue;
            }
            String fmtErr = keywordFormatError(queryText);
            if (fmtErr != null) {
                writeSkipLog(rule, queryid, queryText, campaignid, adgroupid, row, calcAcos(row),
                        "SKIP_INVALID", fmtErr, execTime);
                skipped++;
                continue;
            }

            // ACOS 仅用于日志展示，达标与否已由条件组 DSL 精筛决定
            BigDecimal cost = toDec(row.get("cost"));
            BigDecimal sales = toDec(row.get("sales"));
            BigDecimal acos = calcAcos(row);
            // 竞价：固定竞价 or 读取该广告组当前默认竞价（缺失则跳过，不臆造）
            BigDecimal rowBid = resolveBid(rule, row);
            if (rowBid == null) {
                writeSkipLog(rule, queryid, queryText, campaignid, adgroupid, row, acos,
                        "SKIP_INVALID", "广告组未设置默认竞价", execTime);
                skipped++;
                continue;
            }

            // 去重1：日志表已加过（按同匹配方式判重，精准加过后仍可加词组/广泛）
            if (logMapper.countAdded(rule.getProfileid(), adgroupid, queryid, matchType) > 0) {
                skipped++;
                continue;
            }
            // 去重2：亚马逊关键词表已存在同名同匹配方式关键词
            if (ruleMapper.countExistingKeyword(rule.getProfileid(), adgroupid, queryText, matchType) > 0) {
                writeSkipLog(rule, queryid, queryText, campaignid, adgroupid, row, acos,
                        "SKIP_DUP", Reason.DUP, execTime);
                skipped++;
                continue;
            }
            // 去重3：广告组关键词已达亚马逊 1000 条上限，提前跳过，避免整批写入报错
            if (adgroupKeywordCount(rule.getProfileid(), adgroupid, adgroupCountCache) >= SP_MAX_KEYWORDS_PER_ADGROUP) {
                writeSkipLog(rule, queryid, queryText, campaignid, adgroupid, row, acos,
                        "SKIP_INVALID", Reason.ADGROUP_FULL, execTime);
                skipped++;
                continue;
            }
            String dedupKey = adgroupid + "|" + queryText.toLowerCase();
            if (!batchSeen.add(dedupKey)) {
                skipped++;
                continue;
            }

            // 构造创建参数（复用 amzCreateKeywords 的 JSON 契约）
            JSONObject kw = new JSONObject();
            kw.put("keywordtext", queryText);
            kw.put("matchtype", matchType);
            kw.put("bid", rowBid);
            kw.put("campaignid", campaignid);
            kw.put("adgroupid", adgroupid);
            kw.put("state", "ENABLED");
            toCreate.add(kw);

            AutoKeywordLog lg = new AutoKeywordLog();
            lg.setRuleId(ruleId);
            lg.setProfileid(rule.getProfileid());
            lg.setQueryid(queryid);
            lg.setQueryText(queryText);
            lg.setCampaignid(campaignid);
            lg.setAdgroupid(adgroupid);
            lg.setKeywordText(queryText);
            lg.setMatchType(matchType);
            lg.setBid(rowBid);
            lg.setClicks(toInt(row.get("clicks")));
            lg.setCost(cost);
            lg.setSales(sales);
            lg.setConversions(toInt(row.get("conversions")));
            lg.setAcos(acos);
            lg.setExecTime(execTime);
            pendingLogs.add(lg);
        }

        // 2. 写 Amazon 或预演：定时 realWrite=true 时强制真实写入，手动入口受全局 dryRun 约束
        int preview = 0;
        if (toCreate.size() > 0) {
            if (!write) {
                // 预演口径：扫描+阈值+去重照常执行，但不调用 amzCreateKeywords，
                // 日志记为 PREVIEW，added 恒为 0，不更新 lastRunTime（不伪造真实执行）。
                preview = toCreate.size();
                for (AutoKeywordLog lg : pendingLogs) {
                    lg.setAction("PREVIEW");
                    lg.setReason("dryRun预演(未写Amazon)：点击" + lg.getClicks()
                            + " 转化" + lg.getConversions()
                            + " ACOS" + (lg.getAcos() == null ? "N/A" : pct(lg.getAcos())));
                    try { logMapper.insertSelective(lg); } catch (Exception ignore) {}
                }
                log.info("[auto-keyword] 规则{} dryRun预演完成，候选{}个，未写Amazon", ruleId, preview);
            } else {
                try {
                    amzAdvKeywordsService.amzCreateKeywords(user, rule.getProfileid().toString(), toCreate);
                    // 审计幂等：已有 PREVIEW/FAILED 记录时更新为 ADDED，不因唯一键回滚已成功的写入
                    for (AutoKeywordLog lg : pendingLogs) {
                        lg.setReason((realWrite ? "定时执行候选词：" : "手动执行扫描：") + "点击" + lg.getClicks()
                                + " 转化" + lg.getConversions()
                                + " ACOS" + (lg.getAcos() == null ? "N/A" : pct(lg.getAcos())));
                        auditWriter.writeAudits(Collections.singletonList(lg), "ADDED");
                    }
                    added = toCreate.size();
                    log.info("[auto-keyword] 规则{}真实写入完成，候选{}个，realWrite={}", ruleId, added, realWrite);
                } catch (Exception ex) {
                    // 批量接口可能部分成功/部分失败：逐条按实际结果落审计（成功 ADDED、已存在 SKIP_DUP、
                    // 其余 FAILED），不再把整批都记 FAILED；也不抛异常，避免外层事务回滚审计日志。
                    log.error("[auto-keyword] 规则{}写Amazon失败: {}", ruleId,
                            truncate(String.valueOf(ex.getMessage()), 500), ex);
                    Map<String, Integer> reasonCounts = new LinkedHashMap<String, Integer>();
                    int[] counts = reconcileWriteFailure(rule, pendingLogs, ex,
                            (realWrite ? "定时执行候选词：" : "手动执行扫描："), reasonCounts);
                    added += counts[0];
                    failed += counts[1];
                    skipped += counts[2];
                    writeError = buildOutcomeSummary(added, failed, reasonCounts, skipped);
                }
            }
        }

        // 3. 更新规则上次执行时间（预演不更新，避免伪造真实执行）
        if (write) {
            AutoKeywordRule upd = new AutoKeywordRule();
            upd.setId(ruleId);
            upd.setLastRunTime(execTime);
            ruleMapper.updateByPrimaryKeySelective(upd);
        }

        Map<String, Object> res = new HashMap<String, Object>();
        res.put("ok", true);
        res.put("dryRun", !write);
        res.put("ruleId", ruleId);
        res.put("profileid", String.valueOf(rule.getProfileid()));
        res.put("scanned", scan.scanned);
        res.put("candidates", candidates.size());
        res.put("added", added);
        res.put("failed", failed);
        res.put("preview", preview);
        res.put("skipped", skipped);
        res.put("execTime", execTime);
        res.put("error", writeError);
        return res;
    }

    /**
     * 只读扫描：返回全部候选词及状态，不写 Amazon、不写审计日志、不更新 lastRunTime。
     * 前端据此展示候选清单，并让用户勾选候选后调用 executeCandidates 手动执行。
     */
    @Override
    public Map<String, Object> previewRule(Long ruleId, UserInfo operator) {
        AutoKeywordRule rule = getEnabledRule(ruleId);
        int maxAdd = rule.getMaxAddPerRun() == null ? 20 : rule.getMaxAddPerRun();
        ScanResult scan = scanCandidates(rule);
        List<Map<String, Object>> rows = scan.matched;
        Date scanTime = new Date();

        List<Map<String, Object>> views = new ArrayList<Map<String, Object>>();
        Map<String, Integer> counts = new HashMap<String, Integer>();
        java.util.Set<String> batchSeen = new java.util.HashSet<String>();
        Map<BigInteger, Integer> adgroupCountCache = new HashMap<BigInteger, Integer>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> view = candidateView(rule, row);
            String status = classifyCandidate(rule, row, batchSeen, view, adgroupCountCache);
            view.put("status", status);
            view.put("reason", statusReason(status, view));
            counts.put(status, (counts.get(status) == null ? 0 : counts.get(status)) + 1);
            views.add(view);
        }

        int eligible = counts.get("ELIGIBLE") == null ? 0 : counts.get("ELIGIBLE");
        Map<String, Object> res = new HashMap<String, Object>();
        res.put("ok", true);
        res.put("dryRun", dryRun);
        res.put("ruleId", ruleId);
        res.put("ruleName", rule.getRuleName());
        res.put("profileid", String.valueOf(rule.getProfileid()));
        res.put("scanned", scan.scanned);
        res.put("candidates", views.size());
        res.put("eligible", eligible);
        res.put("preview", Math.min(eligible, maxAdd));
        res.put("skipped", views.size() - eligible);
        res.put("counts", counts);
        res.put("scanTime", scanTime);
        res.put("rows", views);
        return res;
    }

    /**
     * 手动执行候选清单中选中的词。重新扫描并按候选 key 匹配，所有阈值和去重条件重新校验，
     * 不使用前端传来的点击/转化/ACOS 数值；手动执行始终真实写入 Amazon 对应广告组。
     * 全局 dryRun 仅约束定时 executeRule/executeAll，不影响手动勾选执行。
     */
    @Override
    public Map<String, Object> executeCandidates(Long ruleId, List<String> candidateKeys, UserInfo operator) {
        // 不包裹 @Transactional：远程亚马逊批量写入可能部分成功/部分失败，且失败时抛异常；
        // 若整方法在同一事务里，catch 中写入的 FAILED 审计日志会被回滚吞掉（页面看不到失败记录）。
        AutoKeywordRule rule = getEnabledRule(ruleId);
        if (candidateKeys == null || candidateKeys.isEmpty()) throw new BaseException("请先勾选候选词");
        int maxAdd = rule.getMaxAddPerRun() == null ? 20 : rule.getMaxAddPerRun();
        if (candidateKeys.size() > maxAdd) {
            throw new BaseException("本次最多执行 " + maxAdd + " 个词，请减少勾选");
        }
        UserInfo user = (operator != null) ? operator : systemUser();

        java.util.Set<String> wanted = new java.util.LinkedHashSet<String>(candidateKeys);
        List<Map<String, Object>> rows = scanCandidates(rule).matched;
        java.util.Set<String> batchSeen = new java.util.HashSet<String>();
        Map<BigInteger, Integer> adgroupCountCache = new HashMap<BigInteger, Integer>();
        Map<String, Map<String, Object>> eligibleByKey = new java.util.LinkedHashMap<String, Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> view = candidateView(rule, row);
            String status = classifyCandidate(rule, row, batchSeen, view, adgroupCountCache);
            if ("ELIGIBLE".equals(status)) {
                eligibleByKey.put(String.valueOf(view.get("candidateKey")), view);
            }
        }

        Date execTime = new Date();
        JSONArray toCreate = new JSONArray();
        List<AutoKeywordLog> pendingLogs = new ArrayList<AutoKeywordLog>();
        int skipped = 0;
        for (String key : wanted) {
            Map<String, Object> view = eligibleByKey.get(key);
            if (view == null) { skipped++; continue; }
            toCreate.add(buildKeyword(view, rule));
            pendingLogs.add(buildLog(view, rule, execTime));
        }

        int added = 0, failed = 0;
        Map<String, Integer> reasonCounts = new LinkedHashMap<String, Integer>();
        if (toCreate.size() > 0) {
            try {
                amzAdvKeywordsService.amzCreateKeywords(user, String.valueOf(rule.getProfileid()), toCreate);
                for (AutoKeywordLog lg : pendingLogs) {
                    lg.setReason("手动执行候选词：" + lg.getReason());
                    auditWriter.writeAudits(Collections.singletonList(lg), "ADDED");
                }
                added = toCreate.size();
                AutoKeywordRule upd = new AutoKeywordRule();
                upd.setId(ruleId);
                upd.setLastRunTime(execTime);
                ruleMapper.updateByPrimaryKeySelective(upd);
            } catch (Exception ex) {
                log.error("[auto-keyword] 规则{}手动执行候选词失败: {}", ruleId,
                        truncate(String.valueOf(ex.getMessage()), 500), ex);
                int[] counts = reconcileWriteFailure(rule, pendingLogs, ex, "手动执行候选词：", reasonCounts);
                added = counts[0];
                failed = counts[1];
                skipped += counts[2];
                if (added > 0) {
                    AutoKeywordRule upd = new AutoKeywordRule();
                    upd.setId(ruleId);
                    upd.setLastRunTime(execTime);
                    ruleMapper.updateByPrimaryKeySelective(upd);
                }
            }
        }

        Map<String, Object> res = new HashMap<String, Object>();
        res.put("ok", true);
        res.put("dryRun", false);
        res.put("ruleId", ruleId);
        res.put("requested", wanted.size());
        res.put("added", added);
        res.put("failed", failed);
        res.put("preview", 0);
        res.put("skipped", skipped);
        res.put("execTime", execTime);
        res.put("message", buildOutcomeSummary(added, failed, reasonCounts, skipped));
        return res;
    }

    /**
     * 手动再次执行选中的失败日志：按日志里已保存的档案/活动/广告组/搜索词/匹配方式/竞价逐条重新写 Amazon。
     * 不做整体事务：远程调用逐条成功或失败，分别落审计（ADDED/FAILED/SKIP_DUP），互不影响。
     * 单次最多 50 条，前端会按 10 条分批调用，避免 Nginx 60s 超时。
     */
    @Override
    public Map<String, Object> retryFailed(List<Long> logIds, UserInfo operator) {
        if (logIds == null || logIds.isEmpty()) throw new BaseException("请先勾选要再次执行的失败记录");
        Set<Long> ids = new LinkedHashSet<Long>();
        for (Long id : logIds) if (id != null) ids.add(id);
        if (ids.isEmpty()) throw new BaseException("请先勾选要再次执行的失败记录");
        if (ids.size() > 50) throw new BaseException("单次最多再次执行 50 条，请分批重试");
        UserInfo user = (operator != null) ? operator : systemUser();

        int added = 0, failed = 0, skipped = 0;
        List<Map<String, Object>> details = new ArrayList<Map<String, Object>>();
        for (Long id : ids) {
            AutoKeywordLog lg = logMapper.selectByPrimaryKey(id);
            Map<String, Object> detail = new HashMap<String, Object>();
            detail.put("id", id);
            if (lg == null) {
                skipped++;
                detail.put("result", "SKIP");
                detail.put("reason", "记录不存在");
                details.add(detail);
                continue;
            }
            detail.put("queryText", lg.getQueryText());
            detail.put("adgroupId", lg.getAdgroupid() == null ? null : String.valueOf(lg.getAdgroupid()));
            if (!"FAILED".equalsIgnoreCase(String.valueOf(lg.getAction()))) {
                skipped++;
                detail.put("result", "SKIP");
                detail.put("reason", "仅失败记录可再次执行");
                details.add(detail);
                continue;
            }
            String queryText = lg.getKeywordText() != null && !lg.getKeywordText().trim().isEmpty()
                    ? lg.getKeywordText().trim()
                    : (lg.getQueryText() == null ? null : lg.getQueryText().trim());
            if (queryText == null || queryText.isEmpty() || lg.getProfileid() == null
                    || lg.getCampaignid() == null || lg.getAdgroupid() == null || lg.getBid() == null) {
                failed++;
                String msg = "信息不全，无法再次执行";
                lg.setAction("FAILED");
                lg.setReason(msg);
                lg.setExecTime(new Date());
                auditWriter.writeAudits(Collections.singletonList(lg), "FAILED");
                detail.put("result", "FAILED");
                detail.put("reason", msg);
                details.add(detail);
                continue;
            }
            String matchType = normalizeMatchType(lg.getMatchType(), true);
            // 关键词格式/自动广告活动/广告组上限前置校验：不再无谓调用亚马逊
            String fmtErr = keywordFormatError(queryText);
            if (fmtErr != null) {
                failed++;
                lg.setAction("FAILED");
                lg.setReason(fmtErr);
                lg.setExecTime(new Date());
                auditWriter.writeAudits(Collections.singletonList(lg), "FAILED");
                detail.put("result", "FAILED");
                detail.put("reason", fmtErr);
                details.add(detail);
                continue;
            }
            String targetingType = ruleMapper.selectCampaignTargetingType(lg.getProfileid(), lg.getCampaignid());
            if ("AUTO".equalsIgnoreCase(targetingType)) {
                failed++;
                lg.setAction("FAILED");
                lg.setReason(Reason.AUTO_CAMPAIGN);
                lg.setExecTime(new Date());
                auditWriter.writeAudits(Collections.singletonList(lg), "FAILED");
                detail.put("result", "FAILED");
                detail.put("reason", Reason.AUTO_CAMPAIGN);
                details.add(detail);
                continue;
            }
            // 本地关键词表已存在同名同匹配：不重复写 Amazon，日志转为 SKIP_DUP
            if (ruleMapper.countExistingKeyword(lg.getProfileid(), lg.getAdgroupid(), queryText, matchType) > 0) {
                skipped++;
                lg.setAction("SKIP_DUP");
                lg.setReason(Reason.DUP);
                lg.setExecTime(new Date());
                auditWriter.writeAudits(Collections.singletonList(lg), "SKIP_DUP");
                detail.put("result", "SKIPPED");
                detail.put("reason", Reason.DUP);
                details.add(detail);
                continue;
            }
            if (ruleMapper.countKeywordsInAdgroup(lg.getProfileid(), lg.getAdgroupid()) >= SP_MAX_KEYWORDS_PER_ADGROUP) {
                failed++;
                lg.setAction("FAILED");
                lg.setReason(Reason.ADGROUP_FULL);
                lg.setExecTime(new Date());
                auditWriter.writeAudits(Collections.singletonList(lg), "FAILED");
                detail.put("result", "FAILED");
                detail.put("reason", Reason.ADGROUP_FULL);
                details.add(detail);
                continue;
            }
            try {
                JSONObject kw = new JSONObject();
                kw.put("keywordtext", queryText);
                kw.put("matchtype", matchType);
                kw.put("bid", lg.getBid());
                kw.put("campaignid", lg.getCampaignid());
                kw.put("adgroupid", lg.getAdgroupid());
                kw.put("state", "ENABLED");
                JSONArray arr = new JSONArray();
                arr.add(kw);
                List<AmzAdvKeywords> created = amzAdvKeywordsService.amzCreateKeywords(
                        user, String.valueOf(lg.getProfileid()), arr);
                if (created != null && !created.isEmpty() && created.get(0).getKeywordid() != null) {
                    lg.setKeywordId(created.get(0).getKeywordid());
                }
                added++;
                lg.setKeywordText(queryText);
                lg.setMatchType(matchType);
                lg.setAction("ADDED");
                lg.setReason("再次执行成功：" + statsReason(lg));
                lg.setExecTime(new Date());
                auditWriter.writeAudits(Collections.singletonList(lg), "ADDED");
                detail.put("result", "ADDED");
                detail.put("reason", "再次执行成功");
            } catch (Exception ex) {
                String failReason = mapErrorMessage(ex.getMessage());
                log.error("[auto-keyword] 规则{}再次执行失败 logId={}: {}", lg.getRuleId(), id,
                        truncate(String.valueOf(ex.getMessage()), 500), ex);
                if (Reason.DUP_AMAZON.equals(failReason)) {
                    skipped++;
                    lg.setAction("SKIP_DUP");
                    lg.setReason(Reason.DUP_AMAZON);
                    lg.setExecTime(new Date());
                    auditWriter.writeAudits(Collections.singletonList(lg), "SKIP_DUP");
                    detail.put("result", "SKIPPED");
                    detail.put("reason", Reason.DUP_AMAZON);
                } else {
                    failed++;
                    lg.setAction("FAILED");
                    lg.setReason(failReason);
                    lg.setExecTime(new Date());
                    auditWriter.writeAudits(Collections.singletonList(lg), "FAILED");
                    detail.put("result", "FAILED");
                    detail.put("reason", failReason);
                }
            }
            details.add(detail);
        }
        Map<String, Object> res = new HashMap<String, Object>();
        res.put("ok", true);
        res.put("requested", ids.size());
        res.put("added", added);
        res.put("failed", failed);
        res.put("skipped", skipped);
        res.put("details", details);
        return res;
    }

    /** 手动执行审计幂等：已有 PREVIEW/FAILED 记录时更新为最终动作，不因唯一键回滚真实写入 */
    private void upsertManualAudit(AutoKeywordLog lg, String action) {
        try {
            lg.setAction(action);
            if (logMapper.insertIgnore(lg) == 0) {
                logMapper.updateAudit(lg);
            }
        } catch (Exception auditEx) {
            // 亚马逊已写入成功后，审计异常不能再触发事务回滚；记录日志供排查。
            log.warn("[auto-keyword] 手动执行审计写入失败 rule={} queryid={}: {}",
                    lg.getRuleId(), lg.getQueryid(), auditEx.getMessage());
        }
    }

    private AutoKeywordRule getEnabledRule(Long ruleId) {
        if (ruleId == null) throw new BaseException("规则ID不能为空");
        AutoKeywordRule rule = ruleMapper.selectByPrimaryKey(ruleId);
        if (rule == null) throw new BaseException("规则不存在");
        if (!"ENABLED".equalsIgnoreCase(String.valueOf(rule.getRuleState()))) {
            throw new BaseException("规则未启用");
        }
        return rule;
    }

    /** 扫描结果：scanned=窗口内扫到的搜索词条数（去重后）；matched=命中条件组的候选（按转化/花费倒序） */
    private static final class ScanResult {
        int scanned;
        List<Map<String, Object>> matched = new ArrayList<Map<String, Object>>();
    }

    /** 单个搜索词（同一 queryid+campaignid+adgroupid）按天聚合数据 */
    private static final class QueryAgg {
        final Map<String, Object> meta = new HashMap<String, Object>();
        final TreeMap<LocalDate, BigDecimal[]> days = new TreeMap<LocalDate, BigDecimal[]>();
        // 数组下标：0 clicks, 1 impressions, 2 cost, 3 conversions, 4 sales
    }

    private static final int IDX_CLICKS = 0;
    private static final int IDX_IMPRESSIONS = 1;
    private static final int IDX_COST = 2;
    private static final int IDX_CONVERSIONS = 3;
    private static final int IDX_SALES = 4;

    /**
     * 扫描候选：统一走条件组 DSL 单轨。
     * 1) SQL 只取窗口内全部搜索词的按天明细（不 LIMIT，避免只看到排序靠前的一小部分）；
     * 2) 按各条件自己的时间窗口（含排除近N天）在内存汇总；
     * 3) 全部候选交由 ConditionEvaluator 精筛；缺失指标不臆造、条件不成立。
     */
    private ScanResult scanCandidates(AutoKeywordRule rule) {
        ScanResult out = new ScanResult();
        String dsl = rule.getConditionGroups();
        // 单轨 DSL：无有效条件组的规则不产生候选，避免全量放行误加词
        if (!ConditionEvaluator.hasConditions(dsl)) return out;
        int lookback = ConditionEvaluator.maxLookbackDays(dsl);
        LocalDate today = LocalDate.now();
        String startDate = today.minusDays(lookback - 1).toString();
        String endDate = today.toString();
        List<Map<String, Object>> daily = ruleMapper.scanDailyRows(
                rule.getProfileid(), rule.getCampaignid(), rule.getAdgroupid(), startDate, endDate);

        Map<String, QueryAgg> grouped = new LinkedHashMap<String, QueryAgg>();
        for (Map<String, Object> row : daily) {
            String key = str(row.get("queryid")) + "|" + str(row.get("campaignid")) + "|" + str(row.get("adgroupid"));
            QueryAgg agg = grouped.get(key);
            if (agg == null) {
                agg = new QueryAgg();
                agg.meta.put("queryid", row.get("queryid"));
                agg.meta.put("queryText", row.get("queryText"));
                agg.meta.put("campaignid", row.get("campaignid"));
                agg.meta.put("adgroupid", row.get("adgroupid"));
                agg.meta.put("campaignName", row.get("campaignName"));
                agg.meta.put("campaignTargetingType", row.get("campaignTargetingType"));
                agg.meta.put("adgroupName", row.get("adgroupName"));
                agg.meta.put("adgroupDefaultBid", row.get("adgroupDefaultBid"));
                grouped.put(key, agg);
            }
            LocalDate d = parseDate(row.get("bydate"));
            if (d == null) d = today;
            BigDecimal[] t = agg.days.get(d);
            if (t == null) {
                t = new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
                agg.days.put(d, t);
            }
            t[IDX_CLICKS] = t[IDX_CLICKS].add(nz(toDec(row.get("clicks"))));
            t[IDX_IMPRESSIONS] = t[IDX_IMPRESSIONS].add(nz(toDec(row.get("impressions"))));
            t[IDX_COST] = t[IDX_COST].add(nz(toDec(row.get("cost"))));
            t[IDX_CONVERSIONS] = t[IDX_CONVERSIONS].add(nz(toDec(row.get("conversions"))));
            t[IDX_SALES] = t[IDX_SALES].add(nz(toDec(row.get("sales"))));
        }
        out.scanned = grouped.size();
        if (grouped.isEmpty()) return out;

        JSONObject primaryCond = firstCondition(dsl);
        for (QueryAgg agg : grouped.values()) {
            final Map<String, Map<String, Object>> cache = new HashMap<String, Map<String, Object>>();
            final Map<String, Object> displayRow = aggregateRow(agg, primaryCond, today);
            boolean ok = ConditionEvaluator.matches(dsl, displayRow, new java.util.function.Function<JSONObject, Map<String, Object>>() {
                @Override
                public Map<String, Object> apply(JSONObject c) {
                    String k = ConditionEvaluator.windowKey(c);
                    Map<String, Object> cached = cache.get(k);
                    if (cached == null) {
                        cached = aggregateRow(agg, c, today);
                        cache.put(k, cached);
                    }
                    return cached;
                }
            });
            if (ok) out.matched.add(displayRow);
        }
        // 与旧 SQL ORDER BY conversions DESC, cost DESC 保持一致：优先高转化、高花费
        out.matched.sort(new Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> a, Map<String, Object> b) {
                int c = nz(toDec(b.get("conversions"))).compareTo(nz(toDec(a.get("conversions"))));
                if (c != 0) return c;
                return nz(toDec(b.get("cost"))).compareTo(nz(toDec(a.get("cost"))));
            }
        });
        return out;
    }

    private static JSONObject firstCondition(String dslJson) {
        try {
            JSONObject dsl = JSON.parseObject(dslJson);
            JSONArray groups = dsl.getJSONArray("groups");
            for (int i = 0; i < groups.size(); i++) {
                JSONArray cs = groups.getJSONObject(i).getJSONArray("conditions");
                if (cs != null && !cs.isEmpty()) return cs.getJSONObject(0);
            }
        } catch (Exception ignore) {}
        return new JSONObject();
    }

    /** 按条件的时间窗口汇总该搜索词的数据，返回可直接用于展示/判定的行 */
    private Map<String, Object> aggregateRow(QueryAgg agg, JSONObject cond, LocalDate today) {
        LocalDate[] range = ConditionEvaluator.windowRange(cond, today);
        BigDecimal clicks = BigDecimal.ZERO, impressions = BigDecimal.ZERO, cost = BigDecimal.ZERO,
                conversions = BigDecimal.ZERO, sales = BigDecimal.ZERO;
        Map<LocalDate, BigDecimal[]> sub = agg.days.subMap(range[0], true, range[1], true);
        for (BigDecimal[] t : sub.values()) {
            clicks = clicks.add(t[IDX_CLICKS]);
            impressions = impressions.add(t[IDX_IMPRESSIONS]);
            cost = cost.add(t[IDX_COST]);
            conversions = conversions.add(t[IDX_CONVERSIONS]);
            sales = sales.add(t[IDX_SALES]);
        }
        Map<String, Object> row = new HashMap<String, Object>(agg.meta);
        row.put("clicks", clicks);
        row.put("impressions", impressions);
        row.put("cost", cost);
        row.put("conversions", conversions);
        row.put("sales", sales);
        return row;
    }

    private static LocalDate parseDate(Object o) {
        if (o == null) return null;
        String s = String.valueOf(o).trim();
        if (s.length() > 10) s = s.substring(0, 10);
        try { return LocalDate.parse(s); } catch (Exception e) { return null; }
    }

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    /** 把扫描行转成前端可直接展示的候选（ID/金额一律字符串，避免精度丢失） */
    private Map<String, Object> candidateView(AutoKeywordRule rule, Map<String, Object> row) {
        BigInteger queryid = toBigInt(row.get("queryid"));
        BigInteger campaignid = toBigInt(row.get("campaignid"));
        BigInteger adgroupid = toBigInt(row.get("adgroupid"));
        String queryText = str(row.get("queryText"));
        if (queryText != null) queryText = queryText.trim();
        String key = (queryid == null ? "q-" + queryText : String.valueOf(queryid))
                + "|" + (campaignid == null ? "" : String.valueOf(campaignid))
                + "|" + (adgroupid == null ? "" : String.valueOf(adgroupid));
        BigDecimal rowBid = resolveBid(rule, row);
        BigDecimal adgroupDefaultBid = toDec(row.get("adgroupDefaultBid"));
        Map<String, Object> view = new HashMap<String, Object>();
        view.put("candidateKey", key);
        view.put("queryid", queryid == null ? null : String.valueOf(queryid));
        view.put("queryText", queryText);
        view.put("campaignid", campaignid == null ? null : String.valueOf(campaignid));
        view.put("campaignName", str(row.get("campaignName")));
        view.put("adgroupid", adgroupid == null ? null : String.valueOf(adgroupid));
        view.put("adgroupName", str(row.get("adgroupName")));
        view.put("clicks", toInt(row.get("clicks")));
        view.put("impressions", toInt(row.get("impressions")));
        view.put("conversions", toInt(row.get("conversions")));
        view.put("cost", str(row.get("cost")));
        view.put("sales", str(row.get("sales")));
        BigDecimal acos = calcAcos(row);
        view.put("acosText", acos == null ? "N/A" : pct(acos));
        view.put("bid", rowBid == null ? "N/A" : rowBid.toPlainString());
        view.put("adgroupDefaultBid", adgroupDefaultBid == null ? null : adgroupDefaultBid.toPlainString());
        view.put("bidMode", rule.getBidMode() == null ? "FIXED" : rule.getBidMode());
        String matchType = normalizeMatchType(rule.getMatchType(), true);
        view.put("matchType", matchType);
        view.put("matchTypeLabel", matchTypeLabel(matchType));
        return view;
    }

    /** 候选状态判定，与 executeRule 的格式、上限、去重口径保持一致 */
    private String classifyCandidate(AutoKeywordRule rule, Map<String, Object> row,
                                     java.util.Set<String> batchSeen, Map<String, Object> view,
                                     Map<BigInteger, Integer> adgroupCountCache) {
        String queryText = str(view.get("queryText"));
        BigInteger campaignid = toBigInt(row.get("campaignid"));
        BigInteger adgroupid = toBigInt(row.get("adgroupid"));
        BigInteger queryid = toBigInt(row.get("queryid"));
        if (queryText == null || queryText.trim().isEmpty() || campaignid == null || adgroupid == null) {
            view.put("invalidReason", Reason.INVALID);
            return "SKIP_INVALID";
        }
        queryText = queryText.trim();
        if (isAutoCampaignRow(row)) {
            view.put("invalidReason", Reason.AUTO_CAMPAIGN);
            return "SKIP_INVALID";
        }
        String fmtErr = keywordFormatError(queryText);
        if (fmtErr != null) {
            view.put("invalidReason", fmtErr);
            return "SKIP_INVALID";
        }
        // 广告组默认竞价模式下读不到广告组默认竞价：不写入，标记为信息不全
        if ("N/A".equals(String.valueOf(view.get("bid")))) {
            view.put("invalidReason", "广告组未设置默认竞价");
            return "SKIP_INVALID";
        }
        // 阈值/ACOS 已在 scanCandidates 由条件组 DSL 精筛，此处只做去重与上限判定
        String matchType = normalizeMatchType(rule.getMatchType(), true);
        if (logMapper.countAdded(rule.getProfileid(), adgroupid, queryid, matchType) > 0) return "SKIP_ADDED";
        if (ruleMapper.countExistingKeyword(rule.getProfileid(), adgroupid, queryText, matchType) > 0) {
            return "SKIP_DUP";
        }
        if (adgroupKeywordCount(rule.getProfileid(), adgroupid, adgroupCountCache) >= SP_MAX_KEYWORDS_PER_ADGROUP) {
            view.put("invalidReason", Reason.ADGROUP_FULL);
            return "SKIP_INVALID";
        }
        if (!batchSeen.add(String.valueOf(view.get("candidateKey")))) return "SKIP_BATCH";
        return "ELIGIBLE";
    }

    private String statusReason(String status, Map<String, Object> view) {
        if ("SKIP_INVALID".equals(status)) {
            Object r = view.get("invalidReason");
            return r == null || String.valueOf(r).trim().isEmpty() ? Reason.INVALID : String.valueOf(r);
        }
        if ("SKIP_ADDED".equals(status)) return Reason.ADDED;
        if ("SKIP_DUP".equals(status)) return Reason.DUP;
        if ("SKIP_BATCH".equals(status)) return Reason.BATCH;
        return Reason.OK;
    }

    private BigDecimal calcAcos(Map<String, Object> row) {
        BigDecimal cost = toDec(row.get("cost"));
        BigDecimal sales = toDec(row.get("sales"));
        if (cost == null || sales == null || sales.compareTo(BigDecimal.ZERO) <= 0) return null;
        return cost.divide(sales, 4, BigDecimal.ROUND_HALF_UP);
    }

    private JSONObject buildKeyword(Map<String, Object> view, AutoKeywordRule rule) {
        // 动作层解耦：按规则匹配方式选择 EXACT_ADD / PHRASE_ADD / BROAD_ADD
        String matchType = normalizeMatchType(rule.getMatchType(), true);
        AutoKeywordAction action = AutoKeywordAction.resolve(matchType + "_ADD");
        return action.buildKeyword(view,
                toBigInt(view.get("campaignid")),
                toBigInt(view.get("adgroupid")),
                new BigDecimal(String.valueOf(view.get("bid"))));
    }

    private AutoKeywordLog buildLog(Map<String, Object> view, AutoKeywordRule rule, Date execTime) {
        AutoKeywordLog lg = new AutoKeywordLog();
        lg.setRuleId(rule.getId());
        lg.setProfileid(rule.getProfileid());
        lg.setQueryid(toBigInt(view.get("queryid")));
        lg.setQueryText(String.valueOf(view.get("queryText")));
        lg.setCampaignid(toBigInt(view.get("campaignid")));
        lg.setAdgroupid(toBigInt(view.get("adgroupid")));
        lg.setKeywordText(String.valueOf(view.get("queryText")));
        String matchType = normalizeMatchType(rule.getMatchType(), true);
        lg.setMatchType(matchType);
        lg.setBid(new BigDecimal(String.valueOf(view.get("bid"))));
        lg.setClicks(toInt(view.get("clicks")));
        lg.setCost(toDec(view.get("cost")));
        lg.setSales(toDec(view.get("sales")));
        lg.setConversions(toInt(view.get("conversions")));
        lg.setAcos(calcAcosFromView(view));
        lg.setExecTime(execTime);
        lg.setReason("点击" + view.get("clicks") + " 转化" + view.get("conversions")
                + " ACOS" + view.get("acosText"));
        return lg;
    }

    private BigDecimal calcAcosFromView(Map<String, Object> view) {
        String t = String.valueOf(view.get("acosText"));
        if (t == null || "N/A".equals(t) || !t.endsWith("%")) return null;
        try { return new BigDecimal(t.substring(0, t.length() - 1)).divide(new BigDecimal("100"), 4, BigDecimal.ROUND_HALF_UP); }
        catch (Exception e) { return null; }
    }

    private void writeSkipLog(AutoKeywordRule rule, BigInteger queryid, String queryText,
                              BigInteger campaignid, BigInteger adgroupid, Map<String, Object> row,
                              BigDecimal acos, String action, String reason, Date execTime) {
        try {
            AutoKeywordLog lg = new AutoKeywordLog();
            lg.setRuleId(rule.getId());
            lg.setProfileid(rule.getProfileid());
            lg.setQueryid(queryid);
            lg.setQueryText(queryText);
            lg.setCampaignid(campaignid);
            lg.setAdgroupid(adgroupid);
            lg.setKeywordText(queryText);
            lg.setMatchType(normalizeMatchType(rule.getMatchType(), true));
            lg.setClicks(toInt(row.get("clicks")));
            lg.setCost(toDec(row.get("cost")));
            lg.setSales(toDec(row.get("sales")));
            lg.setConversions(toInt(row.get("conversions")));
            lg.setAcos(acos);
            lg.setAction(action);
            lg.setReason(reason);
            lg.setExecTime(execTime);
            // 去重uk可能导致重复skip冲突，忽略
            logMapper.insertSelective(lg);
        } catch (Exception ignore) {}
    }

    @Override
    public List<Map<String, Object>> queryLogs(Long ruleId, String profileid, String action, Integer limit) {
        BigInteger pid = null;
        if (profileid != null && !profileid.trim().isEmpty()) pid = new BigInteger(profileid);
        return logMapper.queryLogs(ruleId, pid, action, null, limit == null ? 100 : Math.min(limit, 500));
    }

    @Override
    public void ensureScheduler() {
        // 定时任务通过 t_sys_quartz_task 统一注册（部署时初始化一条 jobPath 指向
        // /amazonadv/api/v1/autoKeyword/executeAll，每6小时一次），此处无需逐规则注册。
    }

    // ---------- 匹配方式 ----------

    /** 规范匹配方式：EXACT=精准 / PHRASE=词组 / BROAD=广泛；空值默认 EXACT，非法值拒绝 */
    private static String normalizeMatchType(String raw, boolean strict) {
        if (raw == null || raw.trim().isEmpty()) return "EXACT";
        String v = raw.trim().toUpperCase();
        if ("EXACT".equals(v) || "PHRASE".equals(v) || "BROAD".equals(v)) return v;
        if (strict) throw new BaseException("不支持的匹配方式：" + raw + "（仅支持 EXACT/PHRASE/BROAD）");
        return "EXACT";
    }

    private static String matchTypeLabel(String matchType) {
        if ("PHRASE".equals(matchType)) return "词组匹配";
        if ("BROAD".equals(matchType)) return "广泛匹配";
        return "精准匹配";
    }

    // ---------- 竞价与定时计划 ----------

    /** 解析本行实际写入的竞价：ADGROUP_DEFAULT=用广告组当前默认竞价；FIXED=规则固定竞价。缺失返回 null（跳过不写） */
    private BigDecimal resolveBid(AutoKeywordRule rule, Map<String, Object> row) {
        BigDecimal fixed = rule.getDefaultBid() == null ? new BigDecimal("0.30") : rule.getDefaultBid();
        if (!"ADGROUP_DEFAULT".equalsIgnoreCase(String.valueOf(rule.getBidMode()))) return fixed;
        BigDecimal d = toDec(row.get("adgroupDefaultBid"));
        return (d != null && d.compareTo(BigDecimal.ZERO) > 0) ? d : null;
    }

    /**
     * 判断规则此刻是否到执行时间：以上次执行时间（没有则用创建时间）为基准，
     * 计算规则 cron 的下一次触发时刻，<= 当前时间则到期。
     */
    private boolean isRuleDue(AutoKeywordRule rule, Date now) {
        try {
            String cron = rule.getCron();
            if (cron == null || cron.trim().isEmpty()) return true;
            // Quartz cron 的 ? 在 Spring CronExpression 中不支持，统一换成 *
            String expr = cron.trim().replace('?', '*');
            org.springframework.scheduling.support.CronExpression ce =
                    org.springframework.scheduling.support.CronExpression.parse(expr);
            Date base = rule.getLastRunTime() != null ? rule.getLastRunTime() : rule.getCreatedDate();
            if (base == null) return true;
            ZoneId zone = ZoneId.systemDefault();
            LocalDateTime baseTime = LocalDateTime.ofInstant(base.toInstant(), zone);
            LocalDateTime next = ce.next(baseTime);
            if (next == null) return false;
            LocalDateTime nowTime = LocalDateTime.ofInstant(now.toInstant(), zone);
            return !next.isAfter(nowTime);
        } catch (Exception e) {
            log.warn("[auto-keyword] 规则{}定时表达式无法解析 cron={}: {}", rule.getId(), rule.getCron(), e.getMessage());
            return false;
        }
    }

    /**
     * 大白话定时字段 → Quartz cron（秒 分 时 日 月 周）：
     *  - INTERVAL_HOURS：每 N 小时一次 → 0 0 * /N * * ?
     *  - DAYS_TIMES：每 D 天执行 M 次（从 HH:mm 开始，按 24/M 小时均分）→ 0 mm h1,h2 D * ?
     */
    private String buildCronFromSchedule(AutoKeywordRule rule) {
        String type = rule.getScheduleType().trim();
        if ("INTERVAL_HOURS".equalsIgnoreCase(type)) {
            int n = rule.getIntervalHours() == null ? 6 : rule.getIntervalHours();
            if (n < 1) n = 1;
            if (n > 23) n = 23;
            rule.setIntervalHours(n);
            return n == 1 ? "0 0 * * * ?" : "0 0 */" + n + " * * ?";
        }
        if ("DAYS_TIMES".equalsIgnoreCase(type)) {
            int d = rule.getEveryDays() == null ? 1 : rule.getEveryDays();
            int m = rule.getTimesPerDay() == null ? 1 : rule.getTimesPerDay();
            if (d < 1) d = 1;
            if (d > 30) d = 30;
            if (m < 1) m = 1;
            if (m > 4) m = 4;
            rule.setEveryDays(d);
            rule.setTimesPerDay(m);
            String start = rule.getStartTime() == null ? "06:00" : rule.getStartTime().trim();
            int sh = 6, sm = 0;
            try {
                String[] hm = start.split(":");
                sh = Integer.parseInt(hm[0].trim());
                sm = hm.length > 1 ? Integer.parseInt(hm[1].trim()) : 0;
                if (sh < 0 || sh > 23 || sm < 0 || sm > 59) { sh = 6; sm = 0; }
            } catch (Exception ignore) { sh = 6; sm = 0; }
            rule.setStartTime(String.format("%02d:%02d", sh, sm));
            int stepMin = 1440 / m;
            TreeSet<Integer> hours = new TreeSet<Integer>();
            for (int i = 0; i < m; i++) {
                int total = (sh * 60 + sm + i * stepMin) % 1440;
                hours.add(total / 60);
            }
            StringBuilder hs = new StringBuilder();
            for (Integer h : hours) {
                if (hs.length() > 0) hs.append(",");
                hs.append(h);
            }
            String dayPart = d == 1 ? "*" : ("1/" + d);
            return "0 " + sm + " " + hs + " " + dayPart + " * ?";
        }
        return null;
    }

    // ---------- 工具 ----------

    /** 亚马逊 SP 关键词规则：≤80字符，仅允许字母/数字/空格/连字符/撇号，禁止双引号、逗号、&、URL 等特殊字符 */
    private static String keywordFormatError(String text) {
        if (text == null || text.trim().isEmpty()) return Reason.INVALID;
        String t = text.trim();
        if (t.length() > 80) return "关键词超过80字符";
        if (t.contains("  ")) return "关键词包含多余空格";
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (Character.isLetterOrDigit(ch) || ch == ' ' || ch == '-' || ch == '\'') continue;
            return Reason.KEYWORD_INVALID;
        }
        return null;
    }

    private static boolean isAutoCampaignRow(Map<String, Object> row) {
        return "AUTO".equalsIgnoreCase(str(row.get("campaignTargetingType")));
    }

    private int adgroupKeywordCount(BigInteger profileid, BigInteger adgroupid, Map<BigInteger, Integer> cache) {
        if (profileid == null || adgroupid == null) return 0;
        Integer c = cache == null ? null : cache.get(adgroupid);
        if (c == null) {
            c = ruleMapper.countKeywordsInAdgroup(profileid, adgroupid);
            if (cache != null) cache.put(adgroupid, c == null ? 0 : c);
        }
        return c == null ? 0 : c;
    }

    /**
     * 批量写入异常后按每条实际结果收敛审计与计数：
     *  - 亚马逊批量响应中未返回错误的下标 = 已成功写入，记 ADDED；
     *  - 返回 already exists = 广告组已存在，记 SKIP_DUP，不算失败；
     *  - 其余按错误消息映射为明确原因记 FAILED；
     *  - 非批量响应（网络/鉴权/前置校验失败）整批按原因记 FAILED，不误判成功。
     * 返回 [added, failed, skipped]。
     */
    private int[] reconcileWriteFailure(AutoKeywordRule rule, List<AutoKeywordLog> pendingLogs, Exception ex,
                                        String successPrefix, Map<String, Integer> reasonCounts) {
        Map<Integer, String> perIndex = parseBulkErrorMessages(ex);
        boolean bulkResponse = !perIndex.isEmpty();
        String fallback = shortWriteError(ex);
        int added = 0, failed = 0, skipped = 0;
        for (int i = 0; i < pendingLogs.size(); i++) {
            AutoKeywordLog lg = pendingLogs.get(i);
            if (bulkResponse && perIndex.get(i) == null) {
                added++;
                lg.setReason(successPrefix + lg.getReason());
                auditWriter.writeAudits(Collections.singletonList(lg), "ADDED");
                continue;
            }
            String msg = bulkResponse ? perIndex.get(i) : null;
            String reason = bulkResponse ? mapErrorMessage(msg) : fallback;
            if (Reason.DUP_AMAZON.equals(reason)) {
                // 非批量响应（如 amzCreateKeywords 本地重复前置校验）只把本地确实已存在的记 SKIP_DUP，
                // 同批其他未写入的词仍记 FAILED，避免并发重复时把整批误判为已存在。
                boolean existsNow = true;
                if (!bulkResponse) {
                    existsNow = false;
                    try {
                        existsNow = ruleMapper.countExistingKeyword(lg.getProfileid(), lg.getAdgroupid(),
                                lg.getKeywordText(), lg.getMatchType()) > 0;
                    } catch (Exception ignore) {}
                }
                if (existsNow) {
                    skipped++;
                    lg.setReason(Reason.DUP_AMAZON);
                    auditWriter.writeAudits(Collections.singletonList(lg), "SKIP_DUP");
                } else {
                    failed++;
                    String r = Reason.WRITE_FAILED;
                    lg.setReason(r);
                    auditWriter.writeAudits(Collections.singletonList(lg), "FAILED");
                    if (reasonCounts != null) {
                        Integer old = reasonCounts.get(r);
                        reasonCounts.put(r, old == null ? 1 : old + 1);
                    }
                }
            } else {
                failed++;
                lg.setReason(reason);
                auditWriter.writeAudits(Collections.singletonList(lg), "FAILED");
                if (reasonCounts != null) {
                    Integer old = reasonCounts.get(reason);
                    reasonCounts.put(reason, old == null ? 1 : old + 1);
                }
            }
        }
        return new int[]{added, failed, skipped};
    }

    /**
     * 解析 amzCreateKeywords 批量错误消息（多个 JSON 对象直接拼接）为 index -> message。
     * 解析失败返回空 Map，由调用方按整体失败处理，避免把失败误判成功。
     */
    private static Map<Integer, String> parseBulkErrorMessages(Throwable ex) {
        Map<Integer, String> out = new LinkedHashMap<Integer, String>();
        if (ex == null || ex.getMessage() == null) return out;
        String s = ex.getMessage();
        int i = 0;
        while (i < s.length()) {
            int start = s.indexOf('{', i);
            if (start < 0) break;
            int depth = 0;
            boolean inStr = false, esc = false;
            int end = -1;
            for (int j = start; j < s.length(); j++) {
                char c = s.charAt(j);
                if (inStr) {
                    if (esc) esc = false;
                    else if (c == '\\') esc = true;
                    else if (c == '"') inStr = false;
                } else {
                    if (c == '"') inStr = true;
                    else if (c == '{') depth++;
                    else if (c == '}') {
                        depth--;
                        if (depth == 0) { end = j; break; }
                    }
                }
            }
            if (end < 0) return new LinkedHashMap<Integer, String>();
            String obj = s.substring(start, end + 1);
            try {
                JSONObject o = JSON.parseObject(obj);
                Integer idx = o.getInteger("index");
                JSONArray errs = o.getJSONArray("errors");
                if (idx != null && errs != null && !errs.isEmpty()) {
                    JSONObject e = errs.getJSONObject(0);
                    String msg = null;
                    JSONObject ev = e.getJSONObject("errorValue");
                    if (ev != null) {
                        for (String k : ev.keySet()) {
                            Object v = ev.get(k);
                            if (v instanceof JSONObject) {
                                Object m = ((JSONObject) v).get("message");
                                if (m != null) { msg = String.valueOf(m); break; }
                            }
                        }
                    }
                    if (msg == null || msg.isEmpty()) msg = e.toJSONString();
                    out.put(idx, msg);
                } else if (idx != null) {
                    out.put(idx, "UNKNOWN");
                } else {
                    // 批量错误对象缺少 index 时无法按条归属，按整批失败处理，避免误判成功
                    return new LinkedHashMap<Integer, String>();
                }
            } catch (Exception parseEx) {
                return new LinkedHashMap<Integer, String>();
            }
            i = end + 1;
        }
        return out;
    }

    private static String buildOutcomeSummary(int added, int failed, Map<String, Integer> reasonCounts, int skipped) {
        StringBuilder sb = new StringBuilder();
        sb.append("成功 ").append(added).append(" 条，失败 ").append(failed).append(" 条");
        if (skipped > 0) sb.append("，跳过 ").append(skipped).append(" 条");
        if (reasonCounts != null && !reasonCounts.isEmpty()) {
            sb.append("（");
            boolean first = true;
            for (Map.Entry<String, Integer> e : reasonCounts.entrySet()) {
                if (!first) sb.append("；");
                sb.append(e.getKey()).append(" ").append(e.getValue()).append(" 条");
                first = false;
            }
            sb.append("）");
        }
        return sb.toString();
    }

    /** 把亚马逊/接口异常收敛为运营可读的短原因，避免只显示笼统的“写入失败” */
    private static String shortWriteError(Throwable ex) {
        return mapErrorMessage(ex == null ? null : ex.getMessage());
    }

    private static String mapErrorMessage(String raw) {
        if (raw == null) return Reason.WRITE_FAILED;
        String m = String.valueOf(raw);
        String lower = m.toLowerCase();
        if (lower.contains("exceeds the limit") || lower.contains("too_high")) return Reason.ADGROUP_FULL;
        if (lower.contains("already exists") || m.contains("已存在")) return Reason.DUP_AMAZON;
        if (lower.contains("auto-targeting") || lower.contains("negative keywords")) return Reason.AUTO_CAMPAIGN;
        if (lower.contains("keyword is invalid")) return Reason.KEYWORD_INVALID;
        if (lower.contains("unauthorized") || lower.contains("invalid_client")
                || lower.contains("access denied") || lower.contains("401")) {
            return "授权失效，请重新授权";
        }
        if (lower.contains("timeout") || lower.contains("timed out")) {
            return "亚马逊接口超时，请稍后重试";
        }
        return Reason.WRITE_FAILED;
    }

    private static String statsReason(AutoKeywordLog lg) {
        return "点击" + (lg.getClicks() == null ? 0 : lg.getClicks())
                + " 转化" + (lg.getConversions() == null ? 0 : lg.getConversions())
                + " ACOS" + pct(lg.getAcos());
    }

    /** 按列长度截断，避免写入 varchar(N) 时 Data too long */
    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
    private static String str(Object o) { return o == null ? null : String.valueOf(o); }
    private static BigInteger toBigInt(Object o) {
        if (o == null) return null;
        try { return new BigInteger(String.valueOf(o)); } catch (Exception e) { return null; }
    }
    private static BigDecimal toDec(Object o) {
        if (o == null) return null;
        try { return new BigDecimal(String.valueOf(o)); } catch (Exception e) { return null; }
    }
    private static Integer toInt(Object o) {
        if (o == null) return 0;
        try { return ((Number) o).intValue(); } catch (Exception e) { return 0; }
    }
    private static String pct(BigDecimal v) {
        if (v == null) return "N/A";
        return v.multiply(new BigDecimal("100")).setScale(1, BigDecimal.ROUND_HALF_UP).toPlainString() + "%";
    }
}
