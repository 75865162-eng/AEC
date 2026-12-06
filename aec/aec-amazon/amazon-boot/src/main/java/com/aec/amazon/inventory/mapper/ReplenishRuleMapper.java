package com.aec.amazon.inventory.mapper;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 补货规则 Mapper（含版本留痕）。
 *
 * @author aec team
 * @since 2026-12-06
 */
@Mapper
public interface ReplenishRuleMapper {

    List<Map<String, Object>> listRules(@Param("shopid") String shopid);

    Map<String, Object> getRule(@Param("id") Long id);

    int saveRule(@Param("rule") Map<String, Object> rule);

    int deleteRule(@Param("id") Long id, @Param("shopid") String shopid);

    int saveVersion(@Param("ruleId") Long ruleId, @Param("shopid") String shopid,
                    @Param("snapshot") String snapshot, @Param("changeType") String changeType,
                    @Param("reason") String reason, @Param("operator") String operator);

    List<Map<String, Object>> listVersions(@Param("ruleId") Long ruleId);
}
