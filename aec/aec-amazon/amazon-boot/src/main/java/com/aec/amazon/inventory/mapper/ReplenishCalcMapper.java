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

    /** 取店铺淡旺季因子全局配置(season_enabled/season_intensity + P2历史权重配置)。 */
    Map<String, Object> selectSeasonConfig(@Param("shopid") String shopid);

    /**
     * 查店铺全部季节权重(asin → w1..w12)，供 Java 层按 asin 关联（P1 统一季节来源 W12）。
     * 返回行含 asin/sku/marketplaceid/w1..w12；父级优先由 Java 处理。
     */
    List<Map<String, Object>> selectSeasonWeights();

    /**
     * 查去年同期的按 SKU/站点月销（P2 历史叠加层）。
     * 只取销量字段，不含库存/在途；按 shopid 限定店铺边界，防跨店串数据。
     *
     * @param startMonth 去年起始月（yyyy-MM-01）
     * @param endMonth   去年截止月（yyyy-MM-01）
     */
    List<Map<String, Object>> selectLastYearMonthlySales(@Param("shopid") String shopid,
                                                          @Param("startMonth") String startMonth,
                                                          @Param("endMonth") String endMonth);

    /**
     * 查清库存红线标签（C_CLEAR / F_CLEARANCE），供 P0 补货建议强制建议量=0。
     * 返回 sku/marketplaceid/tag_code，按 sku+站点匹配。
     */
    List<Map<String, Object>> selectClearanceTags();
}
