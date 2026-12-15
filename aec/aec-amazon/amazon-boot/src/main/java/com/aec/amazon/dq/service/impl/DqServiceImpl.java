package com.aec.amazon.dq.service.impl;

import com.aec.amazon.dq.engine.DqDetectEngine;
import com.aec.amazon.dq.mapper.DqIssueMapper;
import com.aec.amazon.dq.pojo.entity.DqIssue;
import com.aec.amazon.dq.pojo.entity.DqRule;
import com.aec.amazon.dq.service.IDqService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.annotation.Resource;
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
        return out;
    }

    @Override
    public List<DqIssue> queryIssues(Map<String, Object> query) {
        return issueMapper.queryIssues(query);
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
        StringBuilder sql = new StringBuilder("SELECT * FROM db_amazon.t_dq_rule WHERE enabled=1");
        List<Object> args = new ArrayList<>();
        if (ruleCode != null && !ruleCode.isEmpty()) { sql.append(" AND rule_code=?"); args.add(ruleCode); }
        List<DqRule> rules = jdbcTemplate.query(sql.toString(), (rs, n) -> mapRule(rs), args.toArray());
        int totalFound = 0, ruleRun = 0, ruleFailed = 0;
        List<String> failedRules = new ArrayList<>();
        for (DqRule r : rules) {
            try {
                totalFound += detectEngine.runRule(r);
                ruleRun++;
            } catch (Exception e) {
                ruleFailed++;
                // 可观测性：规则失败必须留痕，禁止静默吞异常导致"启用却扫不出"的黑洞。
                log.error("[DHC] 规则扫描失败 ruleCode={} ruleName={} err={}", r.getRuleCode(), r.getRuleName(), e.toString(), e);
                failedRules.add(r.getRuleCode());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scanType", scanType == null ? "MANUAL" : scanType);
        out.put("rulesEnabled", rules.size());
        out.put("rulesRan", ruleRun);
        out.put("rulesFailed", ruleFailed);
        out.put("failedRules", failedRules);
        out.put("issuesFound", totalFound);
        out.put("elapsedMs", System.currentTimeMillis() - start);
        return out;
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
