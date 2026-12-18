package com.aec.amazon.dq.service.impl;

import com.aec.amazon.dq.engine.DqDetectEngine;
import com.aec.amazon.dq.mapper.DqIssueMapper;
import com.aec.amazon.dq.pojo.entity.DqIssue;
import com.aec.amazon.dq.pojo.entity.DqRule;
import com.aec.amazon.dq.service.IDqService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.annotation.Resource;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.*;

/** 数据质量监测服务实现（只读为主，状态流转需权限由 Controller 层保证）。 */
@Service
public class DqServiceImpl implements IDqService {

    private static final Logger log = LoggerFactory.getLogger(DqServiceImpl.class);

    @Resource
    private DqIssueMapper issueMapper;
    @Resource
    private DqDetectEngine detectEngine;
    @Resource
    private JdbcTemplate jdbcTemplate;

    @Override
    public Map<String, Object> overview() {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> bySeverity = issueMapper.overviewBySeverity();
        List<Map<String, Object>> byDomain = issueMapper.overviewByDomain();
        long open = 0, total = 0, p0 = 0;
        for (Map<String, Object> r : bySeverity) {
            total += toLong(r.get("cnt"));
            open += toLong(r.get("open_cnt"));
            // P0 口径统一为「未闭环」：已 RESOLVED 的成本问题不再计入严重项，
            // 与问题工作台默认只展示未闭环保持一致，避免出现「P0=146 但工作台看不到」的矛盾。
            // 历史累计仍可经 bySeverity.cnt 追溯（cnt=历史全量，open_cnt=未闭环）。
            if ("P0".equals(String.valueOf(r.get("severity")))) p0 += toLong(r.get("open_cnt"));
        }
        out.put("totalIssues", total);
        out.put("openIssues", open);
        out.put("p0Issues", p0);
        out.put("bySeverity", bySeverity);
        out.put("byDomain", byDomain);
        // 健康评分：满分100，按未闭环问题扣分（P0权重大）；数值为展示参考，不作为门禁依据
        int score = 100 - (int) Math.min(100, p0 * 5 + Math.max(0, open - p0) * 1);
        out.put("healthScore", Math.max(0, score));
        // Phase0：最近一次扫描状态（首页顶部状态条/停更红条依据）
        out.put("lastScan", lastScanInfo());
        return out;
    }

    @Override
    public List<DqIssue> queryIssues(Map<String, Object> query) {
        return issueMapper.queryIssues(query);
    }

    @Override
    public Map<String, Object> queryIssuesPage(Map<String, Object> query) {
        int page = toInt(query.get("page"), 1);
        int pageSize = toInt(query.get("pageSize"), 100);
        if (page < 1) page = 1;
        if (pageSize < 1) pageSize = 100;
        if (pageSize > 500) pageSize = 500;
        query.put("offset", (page - 1) * pageSize);
        query.put("limit", pageSize);
        long total = issueMapper.countIssues(query);
        List<DqIssue> rows = issueMapper.queryIssues(query);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("page", page);
        out.put("pageSize", pageSize);
        out.put("rows", rows);
        return out;
    }

    @Override
    public List<Map<String, Object>> queryEvidence(String issueKey) {
        return issueMapper.queryEvidence(issueKey);
    }

    @Override
    public List<DqRule> queryRules(String domainCode, Integer enabled) {
        StringBuilder sql = new StringBuilder("SELECT * FROM db_amazon.t_dq_rule WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (domainCode != null && !domainCode.isEmpty()) { sql.append(" AND domain_code=?"); args.add(domainCode); }
        if (enabled != null) { sql.append(" AND enabled=?"); args.add(enabled); }
        sql.append(" ORDER BY severity, rule_code");
        return jdbcTemplate.query(sql.toString(), (rs, n) -> mapRule(rs), args.toArray());
    }

    @Override
    public Map<String, Object> runScan(String scanType, String ruleCode) {
        long start = System.currentTimeMillis();
        // 与 DATETIME 秒精度对齐，保证「本轮新建问题」统计不因毫秒截断漏计。
        // 时区纪律：started_at / finished_at 统一由应用时钟写入，不再混用 MySQL NOW()
        //（生产 MySQL 容器为 UTC，应用 JVM 为 Asia/Shanghai，混用会导致同一条扫描记录跨 8 小时）。
        Date startedAt = new Date((start / 1000) * 1000);
        String type = scanType == null || scanType.trim().isEmpty() ? "MANUAL" : scanType.trim().toUpperCase(Locale.ROOT);
        String runType = ("TIMER".equals(type) || "DAILY".equals(type)) ? "DAILY" : type;
        Long runId = createScanRun(runType, type, startedAt);

        StringBuilder sql = new StringBuilder("SELECT * FROM db_amazon.t_dq_rule WHERE enabled=1");
        List<Object> args = new ArrayList<>();
        if (ruleCode != null && !ruleCode.isEmpty()) { sql.append(" AND rule_code=?"); args.add(ruleCode); }
        List<DqRule> rules = jdbcTemplate.query(sql.toString(), (rs, n) -> mapRule(rs), args.toArray());

        int totalFound = 0, ruleRun = 0, ruleFailed = 0;
        List<String> failedRules = new ArrayList<>();
        List<String> successRules = new ArrayList<>();
        for (DqRule r : rules) {
            long rStart = System.currentTimeMillis();
            try {
                int found = detectEngine.runRule(r, runId);
                totalFound += found;
                ruleRun++;
                successRules.add(r.getRuleCode());
                logRuleRun(runId, r.getRuleCode(), "SUCCESS", found, (int) (System.currentTimeMillis() - rStart), null);
            } catch (Exception e) {
                ruleFailed++;
                // 可观测性：规则失败必须留痕，禁止静默吞异常导致"启用却扫不出"的黑洞。
                log.error("[DHC] 规则扫描失败 ruleCode={} ruleName={} err={}", r.getRuleCode(), r.getRuleName(), e.toString(), e);
                failedRules.add(r.getRuleCode());
                logRuleRun(runId, r.getRuleCode(), "FAILED", 0, (int) (System.currentTimeMillis() - rStart), truncate(e.toString(), 1000));
            }
        }
        // Phase0 自动闭环：仅对本轮执行成功的规则结算——本轮未再命中的未闭环问题自动 RESOLVED(AUTO_FIXED)；
        // 失败规则绝不结算，避免"规则报错把问题误关为已解决"。
        int closed = 0;
        if (runId != null && !successRules.isEmpty()) {
            try {
                closed = issueMapper.settleIssues(successRules, runId, "AUTO", "AUTO_FIXED");
            } catch (Exception e) {
                log.error("[DHC] 自动闭环结算失败 runId={} err={}", runId, e.toString(), e);
            }
        }
        long opened = 0;
        if (runId != null) {
            try {
                opened = issueMapper.countOpenedByRun(runId, startedAt);
            } catch (Exception e) {
                log.warn("[DHC] 统计本轮新增问题失败 runId={} err={}", runId, e.toString());
            }
        }
        long elapsed = System.currentTimeMillis() - start;
        String status = ruleFailed == 0 ? "SUCCESS" : (ruleRun > 0 ? "PARTIAL" : "FAILED");
        Date finishedAt = new Date();
        finishScanRun(runId, status, finishedAt, elapsed, rules.size(), ruleRun, ruleFailed, totalFound, (int) opened, closed,
                failedRules.isEmpty() ? null : ("failedRules=" + String.join(",", failedRules)));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scanType", scanType == null ? "MANUAL" : scanType);
        out.put("runId", runId);
        out.put("status", status);
        out.put("rulesEnabled", rules.size());
        out.put("rulesRan", ruleRun);
        out.put("rulesFailed", ruleFailed);
        out.put("failedRules", failedRules);
        out.put("issuesFound", totalFound);
        out.put("issuesOpened", opened);
        out.put("issuesClosed", closed);
        out.put("elapsedMs", elapsed);
        return out;
    }

    @Override
    public Map<String, Object> runWatchdog() {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> scan = lastScanInfo();
        boolean present = Boolean.TRUE.equals(scan.get("present"));
        boolean stale = Boolean.TRUE.equals(scan.get("stale"));
        out.put("present", present);
        out.put("stale", stale);
        out.put("lastSuccessAt", scan.get("lastSuccessAt"));
        if (!present) {
            // 扫描记录表未初始化：不生成问题，避免误报
            out.put("action", "SKIPPED_NO_SCAN_TABLE");
            return out;
        }
        Date now = new Date();
        if (stale) {
            // 停更：生成/更新 P0 问题（按 issue_key 幂等，重复看门狗不重复生成）
            DqIssue issue = new DqIssue();
            issue.setRuleCode("SCAN_STALE");
            issue.setRuleVersion("v1.0.0");
            issue.setDomainCode("SYSTEM");
            issue.setObjectType("SYSTEM");
            issue.setObjectId("DQ_DAILY_SCAN");
            issue.setFieldCode("last_success_at");
            issue.setIssueType("STALE");
            issue.setSeverity("P0");
            issue.setIssueStatus("OPEN");
            issue.setIssueTitle("每日数据质量扫描停更（超过26小时无成功扫描）");
            issue.setIssueDescription("最近一次成功扫描：" + (scan.get("lastSuccessAt") == null ? "从未成功" : scan.get("lastSuccessAt"))
                    + "；请检查定时任务 AEC-DQ-SCAN-DAILY 与扫描运行记录（t_dq_scan_run）。");
            issue.setCurrentValue(scan.get("lastSuccessAt") == null ? "NEVER" : String.valueOf(scan.get("lastSuccessAt")));
            issue.setExpectedValue("每 24 小时至少成功扫描一次（看门狗阈值 26h）");
            issue.setAffectedCount(1);
            issue.setRepairRoute("/home");
            issue.setIssueKey(md5("|SCAN_STALE|SYSTEM|DQ_DAILY_SCAN|last_success_at"));
            issue.setFirstDetectedAt(now);
            issue.setLastDetectedAt(now);
            issueMapper.upsertIssue(issue);
            out.put("action", "OPENED_SCAN_STALE");
        } else {
            // 已恢复：自动闭环 SCAN_STALE 问题
            int resolved = issueMapper.resolveRuleIssues("SCAN_STALE", "AUTO", "AUTO_FIXED");
            out.put("action", resolved > 0 ? "RESOLVED_SCAN_STALE" : "OK");
            out.put("resolved", resolved);
        }
        return out;
    }

    /** 最近一次扫描状态 + 是否停更（>26h 无 SUCCESS/PARTIAL 扫描）。迁移未执行时优雅降级。 */
    private Map<String, Object> lastScanInfo() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("present", false);
        out.put("stale", false);
        try {
            List<Map<String, Object>> runs = jdbcTemplate.queryForList(
                    "SELECT * FROM db_amazon.t_dq_scan_run ORDER BY id DESC LIMIT 1");
            if (!runs.isEmpty()) {
                Map<String, Object> r = runs.get(0);
                out.put("present", true);
                out.put("runId", toLong(r.get("id")));
                out.put("runType", r.get("run_type"));
                out.put("status", r.get("status"));
                out.put("startedAt", str(r.get("started_at")));
                out.put("finishedAt", str(r.get("finished_at")));
                out.put("durationMs", r.get("duration_ms"));
                out.put("rulesTotal", r.get("rules_total"));
                out.put("rulesSuccess", r.get("rules_success"));
                out.put("rulesFailed", r.get("rules_failed"));
                out.put("issuesFound", r.get("issues_found"));
                out.put("issuesOpened", r.get("issues_opened"));
                out.put("issuesClosed", r.get("issues_closed"));
                out.put("errorMessage", r.get("error_message"));
            }
            List<Map<String, Object>> ok = jdbcTemplate.queryForList(
                    "SELECT id,started_at,finished_at FROM db_amazon.t_dq_scan_run WHERE status IN ('SUCCESS','PARTIAL') ORDER BY id DESC LIMIT 1");
            Date lastSuccess = null;
            if (!ok.isEmpty()) {
                lastSuccess = toDate(ok.get(0).get("finished_at"));
                if (lastSuccess == null) lastSuccess = toDate(ok.get(0).get("started_at"));
            }
            out.put("lastSuccessAt", lastSuccess == null ? null : str(lastSuccess));
            boolean stale = lastSuccess == null
                    || (System.currentTimeMillis() - lastSuccess.getTime() > 26L * 3600L * 1000L);
            out.put("stale", stale);
        } catch (Exception e) {
            // 表未初始化（迁移尚未执行）时不影响首页其它数据
            log.debug("[DHC] 读取扫描记录失败（忽略）: {}", e.toString());
        }
        return out;
    }

    private Long createScanRun(String runType, String triggerSource, Date startedAt) {
        try {
            KeyHolder kh = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO db_amazon.t_dq_scan_run(run_type,trigger_source,status,started_at,created_at) VALUES(?,?,?,?,?)",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, runType);
                ps.setString(2, triggerSource);
                ps.setString(3, "RUNNING");
                java.sql.Timestamp ts = new java.sql.Timestamp(startedAt.getTime());
                ps.setTimestamp(4, ts);
                ps.setTimestamp(5, ts);
                return ps;
            }, kh);
            Number key = kh.getKey();
            return key == null ? null : key.longValue();
        } catch (Exception e) {
            log.warn("[DHC] 写入扫描运行记录失败（继续扫描，不做自动结算）: {}", e.toString());
            return null;
        }
    }

    private void logRuleRun(Long runId, String ruleCode, String status, int found, int elapsedMs, String error) {
        if (runId == null) return;
        try {
            jdbcTemplate.update(
                    "INSERT INTO db_amazon.t_dq_scan_rule_log(run_id,rule_code,status,found_count,elapsed_ms,error_message,created_at) VALUES(?,?,?,?,?,?,NOW())",
                    runId, ruleCode, status, found, elapsedMs, error);
        } catch (Exception e) {
            log.warn("[DHC] 写入规则扫描日志失败 runId={} rule={} err={}", runId, ruleCode, e.toString());
        }
    }

    private void finishScanRun(Long runId, String status, Date finishedAt, long elapsed, int total, int success, int failed,
                               int found, int opened, int closed, String error) {
        if (runId == null) return;
        try {
            jdbcTemplate.update(
                    "UPDATE db_amazon.t_dq_scan_run SET status=?,finished_at=?,duration_ms=?,rules_total=?,rules_success=?,rules_failed=?,issues_found=?,issues_opened=?,issues_closed=?,error_message=? WHERE id=?",
                    status, new java.sql.Timestamp(finishedAt.getTime()), (int) elapsed, total, success, failed, found, opened, closed, error, runId);
        } catch (Exception e) {
            log.warn("[DHC] 更新扫描运行记录失败 runId={} err={}", runId, e.toString());
        }
    }

    @Override
    public List<Map<String, Object>> queryFormulas(String domainCode) {
        String sql = "SELECT * FROM db_amazon.t_dq_formula_dict"
                + (domainCode != null && !domainCode.isEmpty() ? " WHERE domain_code='" + domainCode.replace("'", "") + "'" : "")
                + " ORDER BY domain_code, metric_code";
        return jdbcTemplate.queryForList(sql);
    }

    @Override
    public List<Map<String, Object>> querySyncChain(String taskName, Integer limit) {
        String sql = "SELECT * FROM db_amazon.t_dq_sync_chain";
        if (taskName != null && !taskName.isEmpty()) sql += " WHERE task_name='" + taskName.replace("'", "") + "'";
        sql += " ORDER BY request_time DESC LIMIT " + (limit == null ? 100 : Math.min(limit, 1000));
        return jdbcTemplate.queryForList(sql);
    }

    @Override
    public int refreshSyncChain(Integer limit) {
        // 只读真实报表请求记录；不碰任何业务表。分段计数在请求记录中不存在，一律保持 NULL（不反推、不补 0）。
        int lim = limit == null || limit <= 0 ? 500 : Math.min(limit, 5000);
        String src = "SELECT sellerid, marketPlaceId, reportType, reportRequestId, reportDocumentId, "
                + "startDate, endDate, report_processing_status, availableDate, `log` "
                + "FROM db_amazon.t_report_requestrecord "
                + "ORDER BY endDate DESC LIMIT " + lim;
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(src);
        int n = 0;
        for (Map<String, Object> r : rows) {
            String reportType = str(r.get("reportType"));
            String seller = str(r.get("sellerid"));
            String market = str(r.get("marketPlaceId"));
            String reqId = str(r.get("reportRequestId"));
            String docId = str(r.get("reportDocumentId"));
            String status = str(r.get("report_processing_status"));
            String syncKey = md5(join("|", reportType, seller, market, reqId));
            java.util.Date requestTime = toDate(r.get("endDate"));
            if (requestTime == null) requestTime = toDate(r.get("startDate"));
            // 最近成功：仅 DONE 状态取 availableDate 作为真实成功时间；其余保持 NULL
            java.util.Date lastSuccess = "DONE".equalsIgnoreCase(status) ? toDate(r.get("availableDate")) : null;
            // 错误日志：仅 FATAL/CANCELLED 视为错误原文；DONE/处理中保留 NULL（不凭 log 内容臆断失败）
            String error = ("FATAL".equalsIgnoreCase(status) || "CANCELLED".equalsIgnoreCase(status))
                    ? truncate(str(r.get("log")), 1000) : null;
            String params = "reportRequestId=" + reqId + (docId.isEmpty() ? "" : "; reportDocumentId=" + docId);
            String sql = "INSERT INTO db_amazon.t_dq_sync_chain "
                    + "(sync_key,task_name,api_name,seller_account_id,marketplace,request_time,request_params,"
                    + "page_status,api_return_count,parsed_count,map_failed_count,persisted_count,"
                    + "duplicate_count,persist_failed_count,calc_used,last_success_at,error_message,created_at,updated_at) "
                    + "VALUES (?,?,?,?,?,?,?,?,NULL,NULL,NULL,NULL,NULL,NULL,'UNKNOWN',?,?,NOW(),NOW()) "
                    + "ON DUPLICATE KEY UPDATE "
                    + "page_status=VALUES(page_status), last_success_at=VALUES(last_success_at), "
                    + "error_message=VALUES(error_message), updated_at=NOW()";
            jdbcTemplate.update(sql, syncKey, reportType, reportType, seller, market,
                    requestTime, truncate(params, 1000), nullToNull(status), lastSuccess, error);
            n++;
        }
        return n;
    }

    @Override
    public int updateIssueStatus(String issueKey, String status, String assignedUserId) {
        return issueMapper.updateStatus(issueKey, status, assignedUserId);
    }

    private DqRule mapRule(java.sql.ResultSet rs) throws java.sql.SQLException {
        DqRule r = new DqRule();
        r.setRuleCode(rs.getString("rule_code"));
        r.setRuleVersion(rs.getString("rule_version"));
        r.setRuleName(rs.getString("rule_name"));
        r.setDomainCode(rs.getString("domain_code"));
        r.setIssueType(rs.getString("issue_type"));
        r.setSeverity(rs.getString("severity"));
        r.setCheckSql(rs.getString("check_sql"));
        r.setCountSql(rs.getString("count_sql"));
        r.setEvidenceSql(rs.getString("evidence_sql"));
        r.setRepairRoute(rs.getString("repair_route"));
        r.setEnabled(rs.getInt("enabled"));
        r.setRemark(rs.getString("remark"));
        return r;
    }

    private static long toLong(Object o) {
        if (o == null) return 0;
        if (o instanceof Number) return ((Number) o).longValue();
        try { return Long.parseLong(String.valueOf(o)); } catch (Exception e) { return 0; }
    }

    private static int toInt(Object o, int def) {
        if (o == null) return def;
        if (o instanceof Number) return ((Number) o).intValue();
        try { return Integer.parseInt(String.valueOf(o)); } catch (Exception e) { return def; }
    }

    // ===== P0-7b 链路派生工具 =====
    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static String nullToNull(String s) { return s == null || s.isEmpty() ? null : s; }
    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
    private static String join(String sep, String... parts) {
        return String.join(sep, parts);
    }
    private static String md5(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] b = md.digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    /** JDBC 驱动可能返回 Date/Timestamp/LocalDateTime/LocalDate/字符串，统一转 java.util.Date 供 SQL 参数绑定。 */
    private static java.util.Date toDate(Object o) {
        if (o == null) return null;
        if (o instanceof java.util.Date) return (java.util.Date) o;
        if (o instanceof java.time.LocalDateTime) {
            return java.util.Date.from(((java.time.LocalDateTime) o)
                    .atZone(java.time.ZoneId.systemDefault()).toInstant());
        }
        if (o instanceof java.time.LocalDate) {
            return java.util.Date.from(((java.time.LocalDate) o)
                    .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant());
        }
        if (o instanceof java.time.Instant) return java.util.Date.from((java.time.Instant) o);
        return null; // 未知类型视为无时间，不臆造
    }
}
