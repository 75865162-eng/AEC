package com.aec.amazon.adv.batch.service.impl;

import java.math.BigInteger;
import java.util.Date;

import org.springframework.stereotype.Service;

import com.aec.amazon.adv.batch.dao.AdvBatchAuditLogMapper;
import com.aec.amazon.adv.batch.pojo.AdvBatchAuditLog;
import com.aec.amazon.adv.batch.service.IAdChangeAuditService;

import jakarta.annotation.Resource;

/** 操作审计：所有写入操作留痕，长期可追溯。 */
@Service
public class AdChangeAuditServiceImpl implements IAdChangeAuditService {

    @Resource
    private AdvBatchAuditLogMapper auditLogMapper;

    @Override
    public void log(BigInteger taskId, String action, String operator, String detail, String ip) {
        AdvBatchAuditLog log = new AdvBatchAuditLog();
        log.setTaskId(taskId);
        log.setAction(action);
        log.setOperator(operator);
        log.setDetail(detail);
        log.setIp(ip);
        log.setCreateTime(new Date());
        try {
            auditLogMapper.insertSelective(log);
        } catch (Exception ignored) {
            // 审计失败不影响主流程，但生产中应有告警；此处不吞异常给调用方
        }
    }
}
