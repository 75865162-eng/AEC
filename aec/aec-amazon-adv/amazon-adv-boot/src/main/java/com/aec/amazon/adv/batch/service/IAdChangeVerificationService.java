package com.aec.amazon.adv.batch.service;
import java.util.Map;
/** 结果核验：重读Amazon对比state/bid/budget，五态核验。 */
public interface IAdChangeVerificationService {
    /** 核验一次执行的所有成功项，返回各状态计数 */
    Map<String, Object> verifyExecution(java.math.BigInteger execId);
    /** 核验单个item，返回核验状态 */
    String verifyItem(java.math.BigInteger itemId);
}
