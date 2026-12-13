package com.aec.amazon.dq.engine;

import com.aec.amazon.dq.mapper.DqIssueMapper;
import com.aec.amazon.dq.pojo.entity.DqIssue;
import com.aec.amazon.dq.pojo.entity.DqRule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * 数据质量检测引擎（只读扫描）。
 *
 * <p>纪律：</p>
 * <ul>
 *   <li>仅执行 enabled=1 的规则；规则 check_sql 来源 t_dq_rule（受控），仍强制校验必须以 SELECT 开头，
 *       且不得包含 UPDATE/DELETE/DROP/INSERT/ALTER/TRUNCATE —— 扫描过程绝不修改业务数据。</li>
 *   <li>问题按 issue_key = MD5(tenant|rule|objectType|objectId|fieldCode) 幂等，相同问题不重复生成；
 *       复发（RESOLVED 后再现）由 upsert SQL 累计复发次数。</li>
 *   <li>affected_count 为 NULL 表示未统计，不补 0；evidence 保存受影响对象原始数据，可追溯到源头。</li>
 *   <li> alkan 影响范围按对象隔离：一条商品异常只生成该对象的问题，不扩大到全站。</li>
 * </ul>
 */
@Component
public class DqDetectEngine {

    private static final Set<String> FORBIDDEN = new HashSet<>(Arrays.asList(
            "UPDATE", "DELETE", "DROP", "INSERT", "ALTER", "TRUNCATE", "CREATE", "REPLACE", "GRANT"));

    private final JdbcTemplate jdbcTemplate;
    private final DqIssueMapper issueMapper;

    public DqDetectEngine(JdbcTemplate jdbcTemplate, DqIssueMapper issueMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.issueMapper = issueMapper;
    }

    /** 检测单条规则，返回新发现/更新的问题数。 */
    public int runRule(DqRule rule) {
        if (rule == null || rule.getEnabled() == null || rule.getEnabled() != 1) return 0;
        String sql = rule.getCheckSql();
        if (!isReadOnlySelect(sql)) {
            throw new IllegalArgumentException("拒绝执行非只读SQL: rule=" + rule.getRuleCode());
        }
        List<Map<String, Object>> rows;
        try {
            rows = jdbcTemplate.queryForList(sql);
        } catch (Exception e) {
            // 规则 SQL 执行失败不影响其它规则；记录到该规则的 error 问题，不臆造业务数据
            DqIssue err = buildBase(rule);
            err.setObjectType("RULE");
            err.setObjectId(rule.getRuleCode());
            err.setFieldCode("check_sql");
            err.setIssueType("SYNC_ERROR");
            err.setSeverity("P2");
            err.setIssueTitle("检测规则执行失败: " + rule.getRuleCode());
            err.setIssueDescription(String.valueOf(e.getMessage()));
            err.setIssueKey(md5(joinKey(err)));
            issueMapper.upsertIssue(err);
            return 0;
        }
        int n = 0;
        Date now = new Date();
        for (Map<String, Object> row : rows) {
            DqIssue issue = buildBase(rule);
            String objectId = str(row.get("object_id"));
            String asin = str(row.get("asin"));
            String marketplace = str(row.get("marketplace"));
            String currentValue = str(row.get("current_value"));
            issue.setObjectId(objectId);
            issue.setAsin(asin);
            issue.setMarketplace(marketplace);
            issue.setCurrentValue(currentValue);
            issue.setIssueKey(md5(joinKey(issue)));
            issue.setFirstDetectedAt(now);
            issue.setLastDetectedAt(now);
            // 防御：object_id 可能为 NULL（如商品关键字段全缺失的场景），str() 返回 null，
            // 直接 isEmpty() 会抛 NPE 被外层 runScan 静默吞掉导致整条规则失败。
            issue.setIssueTitle(rule.getRuleName() + (objectId == null || objectId.isEmpty() ? "" : " · " + objectId));
            issue.setAffectedCount(1); // 每条检测行对应一个受影响对象；聚合统计由 count_sql 另算
            issueMapper.upsertIssue(issue);
            // 证据：保存该行原始数据（去除计算别名外保留全部列），可追溯到具体业务记录
            StringBuilder raw = new StringBuilder();
            for (Map.Entry<String, Object> e : row.entrySet()) {
                raw.append(e.getKey()).append('=').append(str(e.getValue())).append("; ");
            }
            issueMapper.insertEvidence(issue.getIssueKey(), rule.getDomainCode(), objectId,
                    "t_dq_rule.check_sql@" + rule.getRuleCode(), raw.toString(), null);
            n++;
        }
        return n;
    }

    private DqIssue buildBase(DqRule r) {
        DqIssue i = new DqIssue();
        i.setRuleCode(r.getRuleCode());
        i.setRuleVersion(r.getRuleVersion());
        i.setDomainCode(r.getDomainCode());
        i.setObjectType(r.getDomainCode());
        i.setFieldCode(r.getIssueType());
        i.setIssueType(r.getIssueType());
        i.setSeverity(r.getSeverity());
        i.setIssueStatus("OPEN");
        i.setIssueDescription(r.getRemark());
        i.setRepairRoute(r.getRepairRoute());
        return i;
    }

    private String joinKey(DqIssue i) {
        return nz(i.getTenantId()) + "|" + nz(i.getRuleCode()) + "|" + nz(i.getObjectType())
                + "|" + nz(i.getObjectId()) + "|" + nz(i.getFieldCode());
    }

    /** 只读校验：必须以 SELECT/WITH 开头，且不含任何写关键字词。 */
    public boolean isReadOnlySelect(String sql) {
        if (sql == null) return false;
        String s = sql.trim().toUpperCase(Locale.ROOT);
        if (!(s.startsWith("SELECT") || s.startsWith("WITH"))) return false;
        for (String kw : FORBIDDEN) {
            // 用词边界粗校验：关键字前后非字母
            if (s.matches("(?s).*\\b" + kw + "\\b.*")) return false;
        }
        return true;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static String str(Object o) { return o == null ? null : String.valueOf(o); }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] b = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
