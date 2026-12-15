package com.aec.amazon.dq.service;

import java.util.Map;

/** DHC 首页补录闭环：按规则码把缺失值补录到真实源表，并写审计留痕。 */
public interface DqRepairService {

    /**
     * 补录一条问题。
     *
     * @param issueKey 问题幂等键（必填，服务端据此定位问题与对象，前端不能伪造对象）
     * @param values   补录值（键为真实字段名，如 w1~w12 / purchaseCost / sku；广告类可为空）
     * @param operator 操作人（记录留痕）
     * @return 结果：ok/目标表/前后值/是否触发重算或重拉，失败给出 reason
     */
    Map<String, Object> repair(String issueKey, Map<String, Object> values, String operator);

    /** 某规则码是否支持首页补录（前端据此显示表单还是仅跳转）。 */
    Map<String, Object> repairCapability(String ruleCode);

    /**
     * 补录预检：按 issueKey 定位真实问题对象，读取其关联业务记录的真实当前值，
     * 供前端「自动带出已有字段、只让补真正缺失字段」使用（只读，不写库、不臆造）。
     *
     * @param issueKey 问题幂等键
     * @return 含 ruleCode、existing（真实字段值）、missing（缺失字段名列表）、reason（无法定位时）
     */
    Map<String, Object> repairPreview(String issueKey);
}
