package com.aec.amazon.adv.batch.service;
/** 操作审计：所有写入操作留痕。 */
public interface IAdChangeAuditService {
    void log(java.math.BigInteger taskId, String action, String operator, String detail, String ip);
}
