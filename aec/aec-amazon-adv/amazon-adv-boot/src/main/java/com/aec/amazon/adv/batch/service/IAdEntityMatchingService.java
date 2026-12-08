package com.aec.amazon.adv.batch.service;
import com.aec.amazon.adv.batch.dto.MatchResult;
import com.aec.amazon.adv.batch.dto.RawRow;
/** 广告对象匹配：ID精确优先，缺失时组合辅助；重名阻断；固化ObjectID。 */
public interface IAdEntityMatchingService {
    MatchResult match(RawRow row);
}
