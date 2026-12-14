package com.aec.amazon.adv.batch.service.impl;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

import javax.sql.DataSource;

import jakarta.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.aec.amazon.adv.batch.pojo.AutoKeywordLog;

/**
 * 自动加词审计日志独立于主事务写入。
 *
 * 背景：executeRule 写入 Amazon 失败时，amzCreateKeywords 内部的本地写入参与同一事务并抛异常，
 * 会把共享事务标记为 rollback-only；即使外层 catch 掉异常，主事务提交时仍整体回滚，
 * 导致 FAILED 审计日志被一起吞掉，页面无法看到失败原因。
 * 这里用 DataSource 直取新连接（autocommit=true）执行 INSERT ... ON DUPLICATE KEY UPDATE，
 * 完全绕开 Spring 事务传播，确保失败日志可靠落库。
 */
@Component
public class AutoKeywordAuditWriter {
    private static final Logger log = LoggerFactory.getLogger(AutoKeywordAuditWriter.class);

    private static final String UPSERT_SQL =
            "INSERT INTO t_amz_adv_auto_keyword_log " +
            "(rule_id,profileid,queryid,query_text,campaignid,adgroupid,keyword_text,match_type,bid," +
            "clicks,cost,sales,conversions,acos,action,reason,exec_time) " +
            "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) " +
            "ON DUPLICATE KEY UPDATE " +
            "action=VALUES(action), reason=VALUES(reason), exec_time=VALUES(exec_time), " +
            "rule_id=VALUES(rule_id), bid=VALUES(bid), clicks=VALUES(clicks), conversions=VALUES(conversions), " +
            "cost=VALUES(cost), sales=VALUES(sales), acos=VALUES(acos), " +
            "query_text=VALUES(query_text), keyword_text=VALUES(keyword_text)";

    @Resource private DataSource dataSource;

    /** 独立连接写审计：唯一键已存在则更新为最终动作，不受调用方主事务回滚影响。 */
    public void writeAudits(List<AutoKeywordLog> logs, String action) {
        System.out.println("[AK-AUDIT-DIAG] writeAudits called, size=" + (logs == null ? -1 : logs.size()) + ", action=" + action + ", ds=" + (dataSource == null ? "NULL" : dataSource.getClass().getName()));
        if (logs == null || logs.isEmpty()) return;
        try (Connection conn = dataSource.getConnection()) {
            System.out.println("[AK-AUDIT-DIAG] got connection=" + conn.getClass().getName() + " autoCommit=" + conn.getAutoCommit());
            boolean oldAuto = conn.getAutoCommit();
            conn.setAutoCommit(true);
            try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
                int diagCount = 0;
                for (AutoKeywordLog lg : logs) {
                    try {
                        ps.setObject(1, lg.getRuleId());
                        ps.setObject(2, lg.getProfileid());
                        ps.setObject(3, lg.getQueryid());
                        if (diagCount == 0) System.out.println("[AK-AUDIT-DIAG] first row rule=" + lg.getRuleId() + " pid=" + lg.getProfileid() + " agid=" + lg.getAdgroupid() + " qid=" + lg.getQueryid() + " kw=" + lg.getKeywordText());
                        ps.setString(4, lg.getQueryText());
                        ps.setObject(5, lg.getCampaignid());
                        ps.setObject(6, lg.getAdgroupid());
                        ps.setString(7, lg.getKeywordText());
                        ps.setString(8, lg.getMatchType());
                        setDecimal(ps, 9, lg.getBid());
                        ps.setObject(10, lg.getClicks());
                        setDecimal(ps, 11, lg.getCost());
                        setDecimal(ps, 12, lg.getSales());
                        ps.setObject(13, lg.getConversions());
                        setDecimal(ps, 14, lg.getAcos());
                        ps.setString(15, action);
                        ps.setString(16, lg.getReason());
                        ps.setTimestamp(17, lg.getExecTime() == null ? null : new Timestamp(lg.getExecTime().getTime()));
                        int rc = ps.executeUpdate();
                        if (diagCount == 0) System.out.println("[AK-AUDIT-DIAG] first executeUpdate rc=" + rc);
                        diagCount++;
                    } catch (Exception oneEx) {
                        System.out.println("[AK-AUDIT-DIAG] executeUpdate EXCEPTION=" + oneEx.getClass().getName() + " msg=" + oneEx.getMessage());
                        log.warn("[auto-keyword] 独立审计单条写入失败 rule={} queryid={}: {}",
                                lg.getRuleId(), lg.getQueryid(), oneEx.getMessage());
                    }
                }
            } finally {
                conn.setAutoCommit(oldAuto);
            }
        } catch (SQLException connEx) {
            log.warn("[auto-keyword] 独立审计连接获取失败: {}", connEx.getMessage());
        }
    }

    private static void setDecimal(PreparedStatement ps, int idx, BigDecimal v) throws SQLException {
        if (v == null) ps.setNull(idx, java.sql.Types.DECIMAL);
        else ps.setBigDecimal(idx, v);
    }
}
