package com.aec.amazon.adv.batch.service;
import com.aec.amazon.adv.batch.dto.RawRow;
import com.aec.amazon.adv.batch.dto.ValidationResult;
/** 业务校验：一期SP白名单、值域、禁ARCHIVED/DELETE、异常竞价等。 */
public interface IAdChangeValidationService {
    ValidationResult validate(RawRow row);
    /** 用户改值后的重新校验 */
    ValidationResult revalidate(String entityType, String targetField, String targetValue);
}
