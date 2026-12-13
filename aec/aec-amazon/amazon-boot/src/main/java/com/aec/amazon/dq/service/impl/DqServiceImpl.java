package com.aec.amazon.dq.service.impl;

import com.aec.amazon.dq.engine.DqDetectEngine;
import com.aec.amazon.dq.mapper.DqIssueMapper;
import com.aec.amazon.dq.pojo.entity.DqIssue;
import com.aec.amazon.dq.pojo.entity.DqRule;
import com.aec.amazon.dq.service.IDqService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.util.*;

/** 数据质量监测服务实现（只读为主，状态流转需权限由 Controller 层保证）。 */
@Service
public class DqServiceImpl implements IDqService {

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
            if ("P0".equals(String.valueOf(r.get("severity")))) p0 += toLong(r.get("cnt"));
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
        for (DqRule r : rules) {
            try {
                totalFound += detectEngine.runRule(r);
                ruleRun++;
            } catch (Exception e) {
                ruleFailed++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scanType", scanType == null ? "MANUAL" : scanType);
        out.put("rulesEnabled", rules.size());
        out.put("rulesRan", ruleRun);
        out.put("rulesFailed", ruleFailed);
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
}
