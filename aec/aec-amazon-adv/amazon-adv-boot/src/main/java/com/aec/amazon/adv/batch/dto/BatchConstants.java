package com.aec.amazon.adv.batch.dto;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 广告批量调整中心常量与白名单定义。
 * 第一期仅 Sponsored Products，仅 UPDATE，仅 state/bid/budget/defaultBid。
 * 禁止 ARCHIVED/DELETE（任务书第四条）。
 */
public final class BatchConstants {

    private BatchConstants() {}

    // ===== 任务状态 =====
    public static final String TASK_PREVIEW  = "PREVIEW";
    public static final String TASK_RUNNING  = "RUNNING";
    public static final String TASK_DONE     = "DONE";
    public static final String TASK_PARTIAL  = "PARTIAL";
    public static final String TASK_CANCELLED= "CANCELLED";

    // ===== 对象类型 =====
    public static final String ENTITY_CAMPAIGN = "CAMPAIGN";
    public static final String ENTITY_ADGROUP  = "ADGROUP";
    public static final String ENTITY_KEYWORD  = "KEYWORD";

    // ===== 广告类型 =====
    public static final String TYPE_SP = "sp";
    public static final String TYPE_SB = "sb";
    public static final String TYPE_SD = "sd";

    // ===== 匹配状态 =====
    public static final String MATCH_PENDING   = "PENDING";
    public static final String MATCHED         = "MATCHED";
    public static final String MATCH_NOT_FOUND = "NOT_FOUND";
    public static final String MATCH_AMBIGUOUS = "AMBIGUOUS";

    // ===== 校验状态 =====
    public static final String VALID_PENDING = "PENDING";
    public static final String VALID         = "VALID";
    public static final String INVALID       = "INVALID";

    // ===== 执行状态 =====
    public static final String EXEC_PENDING  = "PENDING";
    public static final String EXEC_SUCCESS  = "SUCCESS";
    public static final String EXEC_FAILED   = "FAILED";
    public static final String EXEC_SKIPPED  = "SKIPPED";
    public static final String EXEC_TIMEOUT  = "TIMEOUT";

    // ===== 核验状态（任务书第八条五态）=====
    public static final String VERIFY_VERIFIED        = "VERIFIED";
    public static final String VERIFY_FAILED          = "FAILED";
    public static final String VERIFY_PENDING         = "VERIFY_PENDING";
    public static final String VERIFY_MISMATCH        = "VERIFY_MISMATCH";
    public static final String VERIFY_UNKNOWN         = "UNKNOWN";

    // ===== 一期允许的目标状态（禁ARCHIVED/DELETE）=====
    public static final Set<String> ALLOWED_STATES = new HashSet<String>(Arrays.asList(
            "enabled", "paused"));

    // ===== 一期允许修改的字段白名单，按对象类型 =====
    public static final Set<String> CAMPAIGN_FIELDS = new HashSet<String>(Arrays.asList("state", "budget"));
    public static final Set<String> ADGROUP_FIELDS  = new HashSet<String>(Arrays.asList("state", "defaultbid"));
    public static final Set<String> KEYWORD_FIELDS  = new HashSet<String>(Arrays.asList("state", "bid"));

    // ===== 执行权限点（需拥有任一角色）=====
    public static final String[] EXEC_ROLES = {"admin", "adv_manager", "ad_operator"};

    /** 标准字段名（中英文表头归一化后） */
    public static final String F_PROFILE      = "profileid";
    public static final String F_MARKETPLACE  = "marketplace";
    public static final String F_CAMPAIGN_ID  = "campaignid";
    public static final String F_CAMPAIGN_NAME= "campaignname";
    public static final String F_ADGROUP_ID   = "adgroupid";
    public static final String F_ADGROUP_NAME = "adgroupname";
    public static final String F_KEYWORD_ID   = "keywordid";
    public static final String F_KEYWORD_TEXT = "keywordtext";
    public static final String F_MATCH_TYPE   = "matchtype";
    public static final String F_TARGET_ID    = "targetid";
    public static final String F_ENTITY_TYPE  = "entitytype";
    public static final String F_OPERATION    = "operation";
    public static final String F_STATE        = "state";
    public static final String F_BID          = "bid";
    public static final String F_BUDGET       = "budget";
    public static final String F_DEFAULTBID   = "defaultbid";
    public static final String F_PLACEMENT    = "placement";
    public static final String F_PERCENTAGE   = "percentage";
    /** 备注/原因：表格「备注」列归一化后的标准字段，落库到 exec_msg 供前端「原因」列展示 */
    public static final String F_REMARK       = "remark";

    public static boolean allowedField(String entityType, String field) {
        if (field == null) return false;
        String f = field.toLowerCase();
        if (ENTITY_CAMPAIGN.equals(entityType)) return CAMPAIGN_FIELDS.contains(f);
        if (ENTITY_ADGROUP.equals(entityType))  return ADGROUP_FIELDS.contains(f);
        if (ENTITY_KEYWORD.equals(entityType))  return KEYWORD_FIELDS.contains(f);
        return false;
    }
}
