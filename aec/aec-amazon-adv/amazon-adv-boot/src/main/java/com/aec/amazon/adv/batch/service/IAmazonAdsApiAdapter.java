package com.aec.amazon.adv.batch.service;
import java.math.BigInteger;
import com.aec.amazon.adv.batch.dto.ApiResult;
import com.aec.amazon.adv.batch.pojo.AdvBatchItem;
/** Amazon Ads API适配器：SP独立适配；限流/重试/令牌过期处理。 */
public interface IAmazonAdsApiAdapter {
    /** 执行前复核账户授权，返回是否有效 */
    boolean checkAuth(BigInteger profileId);
    /** 执行单条修改（内部取完整对象只覆盖目标字段，调现有update service） */
    ApiResult apply(BigInteger profileId, AdvBatchItem item);
    /** 重读对象用于核验 */
    String readBack(BigInteger profileId, AdvBatchItem item);
}
