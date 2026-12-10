package com.aec.amazon.inventory.mapper;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.aec.amazon.inventory.pojo.vo.ReplenishCalcSourceVo;

/**
 * 补货计算取数 Mapper：批量取销量/库存/在途/规则原始字段，供 Java 层调用 getAvgSales 计算。
 *
 * @author aec team
 * @since 2026-12-06
 */
@Mapper
public interface ReplenishCalcMapper {

    /**
     * 批量取补货计算所需的原始字段（一次 SQL 取全量，避免 N+1）。
     */
    List<ReplenishCalcSourceVo> selectCalcSources(@Param("shopid") String shopid);

    /**
     * 取店铺启用的补货规则（按优先级 scope 倒序，Java 层挑最精确匹配）。
     */
    List<Map<String, Object>> selectRules(@Param("shopid") String shopid);

    /** 取所有需计算的店铺ID(来自亚马逊授权表 distinct shop_id)，供定时任务遍历。 */
    List<String> selectAllShopids();

    /** 取店铺淡旺季因子全局配置(season_enabled/season_intensity)。 */
    Map<String, Object> selectSeasonConfig(@Param("shopid") String shopid);
}
