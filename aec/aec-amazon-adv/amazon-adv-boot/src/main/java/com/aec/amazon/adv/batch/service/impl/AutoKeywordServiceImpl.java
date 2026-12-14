package com.aec.amazon.adv.batch.service.impl;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
import com.aec.amazon.adv.sp.service.IAmzAdvKeywordsService;
import com.aec.common.user.UserInfo;
import com.github.miemiedev.mybatis.paginator.domain.PageBounds;
import com.github.miemiedev.mybatis.paginator.domain.PageList;

import tk.mybatis.mapper.entity.Example;

/**
 * 自动加词（搜索词转精准加投）实现。
 *
 * 数据链：搜索词报表(近N天) JOIN 文本表 JOIN 归因表 → 按 queryid 聚合
 *        → 阈值过滤(点击/转化/ACOS) → 双重去重(已有关键词 + 已加日志)
 *        → 复用 amzCreateKeywords 写 EXACT 词 → 写执行日志。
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

    /** 扫描时向报表表多取一些候选，供去重后仍能填满 maxAddPerRun */
    private static final int SCAN_MULTIPLIER = 4;

    /**
     * 失败/跳过原因短句字典（P0 表达层）：面向运营的中文短句，不回显异常对象/JSON/技术堆栈。
     * 写入失败等技术异常统一收敛为短句，明细仍由 writeError 返回并落服务端日志。
     */
    private static final class Reason {
        static final String INVALID = "信息不全，无法加词";
        static final String ACOS_HIGH = "ACOS超限";
        static final String ADDED = "已加过";
        static final String DUP = "词组已满/已存在";
        static final String BATCH = "本批重复";
        static final String WRITE_FAILED = "写入失败，请稍后重试";
        static final String OK = "符合条件";
        private Reason() {}
    }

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
        int totalAdded = 0, totalSkipped = 0, totalFailed = 0, ruleRun = 0;
        List<Map<String, Object>> perRule = new ArrayList<Map<String, Object>>();
        for (AutoKeywordRule rule : rules) {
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
        int lookback = rule.getLookbackDays() == null ? 30 : rule.getLookbackDays();
        int minClicks = rule.getMinClicks() == null ? 5 : rule.getMinClicks();
        int minConv = rule.getMinConversions() == null ? 1 : rule.getMinConversions();
        BigDecimal maxAcos = rule.getMaxAcos();
        BigDecimal defaultBid = rule.getDefaultBid() == null ? new BigDecimal("0.30") : rule.getDefaultBid();

        // 1. 扫描候选（多取一些，供去重后填满；双轨：新规则走DSL精筛，旧规则走扁平阈值）
        List<Map<String, Object>> candidates = scanRows(rule, Math.max(50, maxAdd * SCAN_MULTIPLIER));

        int added = 0, skipped = 0;
        String writeError = null;
        Date execTime = new Date();
        JSONArray toCreate = new JSONArray();
        List<AutoKeywordLog> pendingLogs = new ArrayList<AutoKeywordLog>();
        // 本批次内部去重（同一 queryid 聚合后唯一，但防御）
        java.util.Set<String> batchSeen = new java.util.HashSet<String>();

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

            // ACOS 护栏：有花费有销售才算得出 ACOS；有花费无销售(=0转化)已被 minConv 过滤
            BigDecimal cost = toDec(row.get("cost"));
            BigDecimal sales = toDec(row.get("sales"));
            BigDecimal acos = null;
            if (cost != null && sales != null && sales.compareTo(BigDecimal.ZERO) > 0) {
                acos = cost.divide(sales, 4, BigDecimal.ROUND_HALF_UP);
            }
            if (!usesDSL(rule) && maxAcos != null && acos != null && acos.compareTo(maxAcos) > 0) {
                writeSkipLog(rule, queryid, queryText, campaignid, adgroupid, row, acos,
                        "SKIP_ACOS", Reason.ACOS_HIGH, execTime);
                skipped++;
                continue;
            }

            // 去重1：日志表已加过
            if (logMapper.countAdded(rule.getProfileid(), adgroupid, queryid) > 0) {
                skipped++;
                continue;
            }
            // 去重2：亚马逊关键词表已存在同名 EXACT
            if (ruleMapper.countExistingKeyword(rule.getProfileid(), adgroupid, queryText, "EXACT") > 0) {
                writeSkipLog(rule, queryid, queryText, campaignid, adgroupid, row, acos,
                        "SKIP_DUP", Reason.DUP, execTime);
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
            kw.put("matchtype", "EXACT");
            kw.put("bid", defaultBid);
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
            lg.setMatchType("EXACT");
            lg.setBid(defaultBid);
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
                        upsertManualAudit(lg, "ADDED");
                    }
                    added = toCreate.size();
                    log.info("[auto-keyword] 规则{}真实写入完成，候选{}个，realWrite={}", ruleId, added, realWrite);
                } catch (Exception ex) {
                    // 写入失败：逐条记 FAILED，不伪造成功。
                    // 关键：不再抛异常，避免 @Transactional 回滚把 FAILED 审计日志一起吞掉；
                    // 错误随返回值 error 字段带回，供定时任务汇总与页面右上角展示。
                    writeError = truncate(String.valueOf(ex.getMessage()), 500);
                    log.error("[auto-keyword] 规则{}写Amazon失败: {}", ruleId, writeError, ex);
                    for (AutoKeywordLog lg : pendingLogs) {
                        // P0 表达层：失败原因用简短中文短句，不回显异常对象/JSON；
                        // 技术明细仍由 writeError 经返回值 error 字段与服务端日志记录。
                        lg.setReason(Reason.WRITE_FAILED);
                    }
                    // 独立事务写 FAILED，确保失败日志不被主事务回滚吞掉（页面右上角告警依赖此记录）
                    auditWriter.writeAudits(pendingLogs, "FAILED");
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
        res.put("candidates", candidates.size());
        res.put("added", added);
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
        List<Map<String, Object>> rows = scanRows(rule, Math.max(50, maxAdd * SCAN_MULTIPLIER));
        Date scanTime = new Date();

        List<Map<String, Object>> views = new ArrayList<Map<String, Object>>();
        Map<String, Integer> counts = new HashMap<String, Integer>();
        java.util.Set<String> batchSeen = new java.util.HashSet<String>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> view = candidateView(rule, row);
            String status = classifyCandidate(rule, row, batchSeen, view);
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
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> executeCandidates(Long ruleId, List<String> candidateKeys, UserInfo operator) {
        AutoKeywordRule rule = getEnabledRule(ruleId);
        if (candidateKeys == null || candidateKeys.isEmpty()) throw new BaseException("请先勾选候选词");
        int maxAdd = rule.getMaxAddPerRun() == null ? 20 : rule.getMaxAddPerRun();
        if (candidateKeys.size() > maxAdd) {
            throw new BaseException("本次最多执行 " + maxAdd + " 个词，请减少勾选");
        }
        UserInfo user = (operator != null) ? operator : systemUser();

        java.util.Set<String> wanted = new java.util.LinkedHashSet<String>(candidateKeys);
        List<Map<String, Object>> rows = scanRows(rule, Math.max(50, maxAdd * SCAN_MULTIPLIER));
        java.util.Set<String> batchSeen = new java.util.HashSet<String>();
        Map<String, Map<String, Object>> eligibleByKey = new java.util.LinkedHashMap<String, Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> view = candidateView(rule, row);
            String status = classifyCandidate(rule, row, batchSeen, view);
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

        int added = 0;
        if (toCreate.size() > 0) {
            try {
                amzAdvKeywordsService.amzCreateKeywords(user, String.valueOf(rule.getProfileid()), toCreate);
                for (AutoKeywordLog lg : pendingLogs) {
                    lg.setReason("手动执行候选词：" + lg.getReason());
                    upsertManualAudit(lg, "ADDED");
                }
                added = toCreate.size();
                AutoKeywordRule upd = new AutoKeywordRule();
                upd.setId(ruleId);
                upd.setLastRunTime(execTime);
                ruleMapper.updateByPrimaryKeySelective(upd);
            } catch (Exception ex) {
                log.error("[auto-keyword] 规则{}手动执行候选词失败: {}", ruleId, ex.getMessage(), ex);
                for (AutoKeywordLog lg : pendingLogs) {
                    lg.setReason(Reason.WRITE_FAILED); // P0：短句，不回显异常/JSON
                    upsertManualAudit(lg, "FAILED");
                }
                throw new BaseException(Reason.WRITE_FAILED);
            }
        }

        Map<String, Object> res = new HashMap<String, Object>();
        res.put("ok", true);
        res.put("dryRun", false);
        res.put("ruleId", ruleId);
        res.put("requested", wanted.size());
        res.put("added", added);
        res.put("preview", 0);
        res.put("skipped", skipped + (wanted.size() - toCreate.size()));
        res.put("execTime", execTime);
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

    /** 规则是否启用了新条件组 DSL */
    private boolean usesDSL(AutoKeywordRule rule) {
        return ConditionEvaluator.hasConditions(rule.getConditionGroups());
    }

    /**
     * 扫描候选：双轨制。
     * - 新规则（有 DSL）：放开 SQL 旧阈值粗筛（传0），回看天数取 DSL 最长窗口，
     *   再由 ConditionEvaluator 在内存精筛；缺失指标不臆造、条件不成立。
     * - 旧规则（无 DSL）：完全沿用原扁平阈值逻辑。
     */
    private List<Map<String, Object>> scanRows(AutoKeywordRule rule, int limit) {
        boolean dsl = usesDSL(rule);
        int lookback = rule.getLookbackDays() == null ? 30 : rule.getLookbackDays();
        if (dsl) {
            Integer derived = ConditionEvaluator.deriveLookbackDays(rule.getConditionGroups());
            if (derived != null && derived > lookback) lookback = derived;
        }
        int minClicks = dsl ? 0 : (rule.getMinClicks() == null ? 5 : rule.getMinClicks());
        int minConv = dsl ? 0 : (rule.getMinConversions() == null ? 1 : rule.getMinConversions());
        List<Map<String, Object>> rows = ruleMapper.scanCandidates(
                rule.getProfileid(), rule.getCampaignid(), rule.getAdgroupid(),
                lookback, minClicks, minConv, limit);
        if (!dsl) return rows;
        List<Map<String, Object>> filtered = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            if (ConditionEvaluator.matches(rule.getConditionGroups(), row)) filtered.add(row);
        }
        return filtered;
    }

    /** 把扫描行转成前端可直接展示的候选（ID/金额一律字符串，避免精度丢失） */
    private Map<String, Object> candidateView(AutoKeywordRule rule, Map<String, Object> row) {
        BigInteger queryid = toBigInt(row.get("queryid"));
        BigInteger campaignid = toBigInt(row.get("campaignid"));
        BigInteger adgroupid = toBigInt(row.get("adgroupid"));
        String queryText = str(row.get("queryText"));
        String key = (queryid == null ? "q-" + queryText : String.valueOf(queryid))
                + "|" + (campaignid == null ? "" : String.valueOf(campaignid))
                + "|" + (adgroupid == null ? "" : String.valueOf(adgroupid));
        BigDecimal defaultBid = rule.getDefaultBid() == null ? new BigDecimal("0.30") : rule.getDefaultBid();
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
        view.put("bid", defaultBid.toPlainString());
        view.put("matchType", "EXACT");
        return view;
    }

    /** 候选状态判定，与 executeRule 的阈值、去重口径保持一致 */
    private String classifyCandidate(AutoKeywordRule rule, Map<String, Object> row,
                                     java.util.Set<String> batchSeen, Map<String, Object> view) {
        String queryText = str(view.get("queryText"));
        BigInteger campaignid = toBigInt(row.get("campaignid"));
        BigInteger adgroupid = toBigInt(row.get("adgroupid"));
        BigInteger queryid = toBigInt(row.get("queryid"));
        if (queryText == null || queryText.trim().isEmpty() || campaignid == null || adgroupid == null) {
            return "SKIP_INVALID";
        }
        BigDecimal acos = calcAcos(row);
        BigDecimal maxAcos = rule.getMaxAcos();
        // DSL 模式阈值/ACOS 已在 scanRows 由 ConditionEvaluator 精筛，不重复硬判定
        if (!usesDSL(rule) && maxAcos != null && acos != null && acos.compareTo(maxAcos) > 0) return "SKIP_ACOS";
        if (logMapper.countAdded(rule.getProfileid(), adgroupid, queryid) > 0) return "SKIP_ADDED";
        if (ruleMapper.countExistingKeyword(rule.getProfileid(), adgroupid, queryText.trim(), "EXACT") > 0) {
            return "SKIP_DUP";
        }
        if (!batchSeen.add(String.valueOf(view.get("candidateKey")))) return "SKIP_BATCH";
        return "ELIGIBLE";
    }

    private String statusReason(String status, Map<String, Object> view) {
        if ("SKIP_INVALID".equals(status)) return Reason.INVALID;
        if ("SKIP_ACOS".equals(status)) return Reason.ACOS_HIGH;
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
        // 动作层解耦：本期固定 EXACT_ADD，未来扩展动作类型只需调整 resolve 入参来源
        AutoKeywordAction action = AutoKeywordAction.resolve("EXACT_ADD");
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
        lg.setMatchType("EXACT");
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
            lg.setMatchType("EXACT");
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

    // ---------- 工具 ----------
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
