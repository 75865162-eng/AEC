package com.aec.amazon.adv.batch.service.impl;

import java.util.List;

import jakarta.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.aec.amazon.adv.batch.dao.AutoKeywordLogMapper;
import com.aec.amazon.adv.batch.pojo.AutoKeywordLog;

/**
 * 自动加词审计日志独立于主事务写入。
 *
 * 背景：executeRule 写入 Amazon 失败时，amzCreateKeywords 内部已产生的本地变更
 * 会使主事务回滚；若审计日志与主事务同处一个事务，FAILED 记录会被一起回滚，
 * 导致页面无法看到失败原因。此处用 REQUIRES_NEW 独立事务写审计，确保失败日志可靠落库。
 */
@Component
public class AutoKeywordAuditWriter {
    private static final Logger log = LoggerFactory.getLogger(AutoKeywordAuditWriter.class);

    @Resource private AutoKeywordLogMapper logMapper;

    /** 独立事务写审计：唯一键已存在则更新为最终动作，不受调用方主事务回滚影响。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void writeAudits(List<AutoKeywordLog> logs, String action) {
        if (logs == null || logs.isEmpty()) return;
        for (AutoKeywordLog lg : logs) {
            try {
                lg.setAction(action);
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
}
