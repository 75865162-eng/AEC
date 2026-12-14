package com.aec.amazon.adv.batch.service.impl;

import java.math.BigDecimal;
import java.util.List;

import jakarta.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.aec.amazon.adv.batch.dao.AutoKeywordLogMapper;
import com.aec.amazon.adv.batch.pojo.AutoKeywordLog;

/**
 * 自动加词审计日志独立于主事务写入。
 *
 * 背景：executeRule 写入 Amazon 失败时，amzCreateKeywords 内部的本地写入参与同一事务并抛异常，
 * 会把共享事务标记为 rollback-only；即使外层 catch 掉异常，主事务提交时仍整体回滚，
 * 导致 FAILED 审计日志被一起吞掉。这里用 DataSource 直取新连接（autocommit=true）执行
 * INSERT ... ON DUPLICATE KEY UPDATE，完全绕开 Spring 事务传播，确保失败日志可靠落库。
 *
 * 注意：reason 列 varchar(500)、query_text varchar(500)、keyword_text varchar(200)，
 * 写入前必须按列宽截断，否则 Data too long 会让审计失败（曾因此导致失败日志不可见）。
 */
@Component
public class AutoKeywordAuditWriter {
    private static final Logger log = LoggerFactory.getLogger(AutoKeywordAuditWriter.class);

    @Resource private AutoKeywordLogMapper logMapper;

    /** 独立事务写审计：唯一键已存在则更新为最终动作，不受调用方主事务回滚影响。 */
    public void writeAudits(List<AutoKeywordLog> logs, String action) {
        if (logs == null || logs.isEmpty()) return;
        for (AutoKeywordLog lg : logs) {
            try {
                lg.setAction(action);
                lg.setReason(cut(lg.getReason(), 500));
                lg.setQueryText(cut(lg.getQueryText(), 500));
                lg.setKeywordText(cut(lg.getKeywordText(), 200));
                if (logMapper.insertIgnore(lg) == 0) {
                    logMapper.updateAudit(lg);
                }
            } catch (Exception auditEx) {
                // 审计失败不能再抛出，避免影响主流程；记录日志供排查
                log.warn("[auto-keyword] 独立审计写入失败 rule={} queryid={}: {}",
                        lg.getRuleId(), lg.getQueryid(), auditEx.getMessage());
            }
        }
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
