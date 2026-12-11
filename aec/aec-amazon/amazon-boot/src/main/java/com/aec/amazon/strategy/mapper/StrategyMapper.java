package com.aec.amazon.strategy.mapper;

import com.aec.amazon.strategy.pojo.entity.ProductInventoryHealth;
import com.aec.amazon.strategy.pojo.entity.ProductStrategyTag;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * P1 策略数据 Mapper：库存健康 + 经营标签，复用补货结果与商品主档作为源。
 */
@Mapper
public interface StrategyMapper extends BaseMapper<ProductInventoryHealth> {

    // ===== 读源：补货结果（仅取引擎所需列）=====
    List<Map<String, Object>> selectReplenishSource();

    // ===== 读源：商品上架时间（生命周期用）=====
    List<Map<String, Object>> selectProductOpenDates();

    // ===== 写：库存健康幂等 =====
    int upsertHealth(@Param("h") ProductInventoryHealth h);

    // ===== 读：经营标签 =====
    List<ProductStrategyTag> selectTags(@Param("sku") String sku,
                                        @Param("dimension") String dimension,
                                        @Param("limit") Integer limit);

    // ===== 写：标签幂等（人工锁定行不覆盖，由 SQL 条件保证）=====
    int upsertTag(@Param("t") ProductStrategyTag t);

    // ===== 写：标签历史（只增）=====
    int insertHistory(@Param("sellerAccountId") Long sellerAccountId,
                      @Param("sku") String sku,
                      @Param("marketplaceid") String marketplaceid,
                      @Param("dimension") String dimension,
                      @Param("oldCode") String oldCode,
                      @Param("newCode") String newCode,
                      @Param("reason") String reason,
                      @Param("source") String source,
                      @Param("operator") Long operator);
}
