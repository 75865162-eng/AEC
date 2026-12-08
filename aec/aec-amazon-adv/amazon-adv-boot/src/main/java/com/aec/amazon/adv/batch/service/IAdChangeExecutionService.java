package com.aec.amazon.adv.batch.service;
import java.util.Map;
/** 执行引擎：幂等/并发/限流/重试/令牌过期/取消/部分成功。 */
public interface IAdChangeExecutionService {
    /** 执行任务，返回统计 */
    Map<String, Object> execute(java.math.BigInteger taskId, String user);
    void cancel(java.math.BigInteger taskId, String user);
}
