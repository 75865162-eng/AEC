package com.aec.amazon.adv.batch.service.impl;

import java.math.BigDecimal;

import org.springframework.stereotype.Service;

import com.aec.amazon.adv.batch.dto.BatchConstants;
import com.aec.amazon.adv.batch.dto.RawRow;
import com.aec.amazon.adv.batch.dto.ValidationResult;
import com.aec.amazon.adv.batch.service.IAdChangeValidationService;

/**
 * 业务校验（第一期SP）：
 * - 对象/操作白名单：禁DELETE、禁ARCHIVED；
 * - 字段白名单：活动state/budget、广告组state/defaultbid、关键词state/bid；
 * - 值域：state仅enabled/paused；竞价/预算为正数且有上限。
 */
@Service
public class AdChangeValidationServiceImpl implements IAdChangeValidationService {

    private static final BigDecimal MAX_BID = new BigDecimal("10000");
    private static final BigDecimal MAX_BUDGET = new BigDecimal("1000000");
    private static final BigDecimal MIN_VALUE = new BigDecimal("0.01");

    @Override
    public ValidationResult validate(RawRow row) {
        // 操作类型：一期仅UPDATE
        String op = row.get(BatchConstants.F_OPERATION);
        if (op != null && !op.trim().isEmpty()) {
            String o = op.trim().toUpperCase();
            if ("DELETE".equals(o) || "ARCHIVE".equals(o) || "ARCHIVED".equals(o)) {
                return ValidationResult.fail("FORBIDDEN_OPERATION", "一期禁止DELETE/ARCHIVED操作");
            }
            if (!"UPDATE".equals(o) && !"修改".equals(o) && !"调整".equals(o)) {
                return ValidationResult.fail("INVALID_OPERATION", "不支持的操作类型：" + op);
            }
        }

        // 确定要修改的字段与目标值
        String entity = detectEntity(row);
        if (entity == null) return ValidationResult.fail("INVALID_ENTITY", "无法确定对象类型");

        boolean anyField = false;
        // state
        String state = firstNotBlank(row.get(BatchConstants.F_STATE + "_target"),
                                     row.get(BatchConstants.F_STATE));
        ValidationResult target = null; // 校验通过时保留携带目标字段/目标值的结果
        if (state != null && !state.isEmpty()) {
            anyField = true;
            if (!BatchConstants.allowedField(entity, BatchConstants.F_STATE)) {
                return ValidationResult.fail("INVALID_FIELD", entity + "不支持修改state");
            }
            ValidationResult vr = checkState(state);
            if (!vr.isValid()) return vr;
            if (target == null) target = vr;
        }
        // bid / defaultbid / budget
        ValidationResult vr = checkDecimalField(entity, row, BatchConstants.F_BID, MAX_BID);
        if (vr != null && !vr.isValid()) return vr;
        if (vr != null) { anyField = true; if (target == null) target = vr; }

        vr = checkDecimalField(entity, row, BatchConstants.F_DEFAULTBID, MAX_BID);
        if (vr != null && !vr.isValid()) return vr;
        if (vr != null) { anyField = true; if (target == null) target = vr; }

        vr = checkDecimalField(entity, row, BatchConstants.F_BUDGET, MAX_BUDGET);
        if (vr != null && !vr.isValid()) return vr;
        if (vr != null) { anyField = true; if (target == null) target = vr; }

        if (!anyField) {
            return ValidationResult.fail("NO_TARGET", "未找到任何可修改的目标字段(state/bid/budget/defaultBid)");
        }
        return target != null ? target : ValidationResult.ok();
    }

    @Override
    public ValidationResult revalidate(String entityType, String targetField, String targetValue) {
        if (targetField == null || !BatchConstants.allowedField(entityType, targetField)) {
            return ValidationResult.fail("INVALID_FIELD", "字段不在一期白名单：" + targetField);
        }
        if (BatchConstants.F_STATE.equals(targetField)) {
            return checkState(targetValue);
        }
        BigDecimal v;
        try { v = new BigDecimal(targetValue); }
        catch (Exception e) { return ValidationResult.fail("INVALID_VALUE", "数值格式非法：" + targetValue); }
        BigDecimal max = BatchConstants.F_BUDGET.equals(targetField) ? MAX_BUDGET : MAX_BID;
        if (v.compareTo(MIN_VALUE) < 0 || v.compareTo(max) > 0) {
            return ValidationResult.fail("INVALID_VALUE", "数值超出允许范围[" + MIN_VALUE + "," + max + "]");
        }
        ValidationResult ok = ValidationResult.ok();
        ok.setTargetField(targetField);
        ok.setTargetValue(v.stripTrailingZeros().toPlainString());
        return ok;
    }

    private ValidationResult checkState(String state) {
        String v = state.trim().toLowerCase();
        if (v.contains("启用") || "enabled".equals(v)) v = "enabled";
        else if (v.contains("暂停") || "paused".equals(v)) v = "paused";
        else if (v.contains("归档") || "archived".equals(v) || v.contains("关闭")) {
            return ValidationResult.fail("FORBIDDEN_STATE", "一期禁止ARCHIVED/关闭，仅允许启用/暂停");
        }
        if (!BatchConstants.ALLOWED_STATES.contains(v)) {
            return ValidationResult.fail("INVALID_STATE", "目标状态非法：" + state + "（仅enabled/paused）");
        }
        ValidationResult ok = ValidationResult.ok();
        ok.setTargetField(BatchConstants.F_STATE);
        ok.setTargetValue(v);
        return ok;
    }

    /** 返回null表示该字段未提供；否则返回校验结果 */
    private ValidationResult checkDecimalField(String entity, RawRow row, String field, BigDecimal max) {
        String raw = firstNotBlank(row.get(field + "_target"), row.get(field));
        if (raw == null || raw.isEmpty()) return null;
        if (!BatchConstants.allowedField(entity, field)) {
            return ValidationResult.fail("INVALID_FIELD", entity + "不支持修改" + field);
        }
        BigDecimal v;
        try { v = new BigDecimal(raw); }
        catch (Exception e) { return ValidationResult.fail("INVALID_VALUE", field + "数值格式非法：" + raw); }
        if (v.compareTo(MIN_VALUE) < 0 || v.compareTo(max) > 0) {
            return ValidationResult.fail("INVALID_VALUE", field + "超出允许范围[" + MIN_VALUE + "," + max + "]");
        }
        ValidationResult ok = ValidationResult.ok();
        ok.setTargetField(field);
        ok.setTargetValue(v.stripTrailingZeros().toPlainString());
        return ok;
    }

    private String detectEntity(RawRow row) {
        String explicit = row.get(BatchConstants.F_ENTITY_TYPE);
        if (explicit != null && !explicit.trim().isEmpty()) {
            String e = explicit.trim().toUpperCase();
            if (e.startsWith("CAMPAIGN") || "活动".equals(explicit.trim())) return BatchConstants.ENTITY_CAMPAIGN;
            if (e.startsWith("ADGROUP") || "广告组".equals(explicit.trim())) return BatchConstants.ENTITY_ADGROUP;
            if (e.startsWith("KEYWORD") || "关键词".equals(explicit.trim())) return BatchConstants.ENTITY_KEYWORD;
        }
        if (row.has(BatchConstants.F_KEYWORD_ID) || row.has(BatchConstants.F_KEYWORD_TEXT)) return BatchConstants.ENTITY_KEYWORD;
        if (row.has(BatchConstants.F_ADGROUP_ID) || row.has(BatchConstants.F_ADGROUP_NAME)) return BatchConstants.ENTITY_ADGROUP;
        if (row.has(BatchConstants.F_CAMPAIGN_ID) || row.has(BatchConstants.F_CAMPAIGN_NAME)) return BatchConstants.ENTITY_CAMPAIGN;
        return null;
    }

    private String firstNotBlank(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a;
        if (b != null && !b.trim().isEmpty()) return b;
        return null;
    }
}
