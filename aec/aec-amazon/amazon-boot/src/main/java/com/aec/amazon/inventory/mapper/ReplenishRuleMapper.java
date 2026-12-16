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

    /** 取店铺补货全局配置(含淡旺季开关/强度)；不存在返回 null。 */
    Map<String, Object> selectConfig(@Param("shopid") String shopid);

    /** 保存/更新店铺补货全局配置的淡旺季因子字段。 */
    int saveSeasonConfig(@Param("shopid") String shopid,
                         @Param("enabled") Boolean enabled,
                         @Param("intensity") java.math.BigDecimal intensity);

    /** P2：保存/更新历史同期销量叠加层配置（开关/权重α/窗口月数/季节来源）。 */
    int saveHistoryConfig(@Param("shopid") String shopid,
                          @Param("enabled") Boolean enabled,
                          @Param("alpha") java.math.BigDecimal alpha,
                          @Param("windowMonths") Integer windowMonths,
                          @Param("seasonSource") String seasonSource);
}
