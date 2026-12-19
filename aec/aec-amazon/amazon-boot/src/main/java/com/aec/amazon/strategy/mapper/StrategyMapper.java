package com.aec.amazon.strategy.mapper;

import com.aec.amazon.strategy.pojo.entity.ProductInventoryHealth;
import com.aec.amazon.strategy.pojo.entity.ProductStrategyTag;
import com.aec.amazon.strategy.pojo.entity.ProductDemandForecast;
import com.aec.amazon.strategy.pojo.entity.ProductSeasonalityWeights;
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
                                        @Param("marketplaceid") String marketplaceid,
                                        @Param("limit") Integer limit);

    /** 按子SKU / ASIN(本地产品SKU) / 站点 过滤经营标签（A/B/C/F 四维） */
    List<ProductStrategyTag> selectTagsByFilter(@Param("sku") String sku,
                                                @Param("asin") String asin,
                                                @Param("marketplaceid") String marketplaceid,
                                                @Param("dimension") String dimension,
                                                @Param("limit") Integer limit);

    // ===== 写：标签幂等（人工锁定行不覆盖，由 SQL 条件保证）=====
    int upsertTag(@Param("t") ProductStrategyTag t);

    // ===== 写：人工标签（最高优先级，覆盖式，强制 MANUAL+locked=1）=====
    int upsertManualTag(@Param("t") ProductStrategyTag t);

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

    // ===== 需求预测：读补货销量窗口（多窗口）=====
    List<Map<String, Object>> selectForecastSource();

    // ===== 需求预测：读断货信号(低基数保护) =====
    List<Map<String, Object>> selectStockoutSignals();

    // ===== 季节权重：读全部 + 幂等写 =====
    List<ProductSeasonalityWeights> selectAllWeights();
    ProductSeasonalityWeights selectWeight(@Param("sku") String sku, @Param("marketplaceid") String marketplaceid);
    int upsertWeight(@Param("w") ProductSeasonalityWeights w);

    // ===== 季节权重推理依据：写入本地产品工作簿(db_erp.t_erp_material.workbook_detail) =====
    // 完整 reason/confidence/source 超长，权重表 source(20)/reason(255) 存不下，
    // 故以 JSON 局部合并方式写入产品详情页工作簿 improvement.seasonEvidence（LONGTEXT 无长度限制）。
    String selectWorkbookDetail(@Param("sku") String sku);
    int updateSeasonEvidence(@Param("sku") String sku, @Param("evidence") String evidenceJson);

    // ===== 季节权重变化历史：只增 + 查询（审计/回滚依据）=====
    int insertWeightHistory(@Param("sellerAccountId") Long sellerAccountId,
                            @Param("sku") String sku,
                            @Param("marketplaceid") String marketplaceid,
                            @Param("oldWeights") String oldWeights,
                            @Param("newWeights") String newWeights,
                            @Param("oldSource") String oldSource,
                            @Param("newSource") String newSource,
                            @Param("oldConfidence") String oldConfidence,
                            @Param("newConfidence") String newConfidence,
                            @Param("reason") String reason,
                            @Param("operator") Long operator);
    List<Map<String, Object>> selectWeightHistory(@Param("sku") String sku,
                                                  @Param("marketplaceid") String marketplaceid,
                                                  @Param("limit") Integer limit);
    Map<String, Object> selectWeightHistoryById(@Param("id") Long id);

    // ===== 需求预测：查询 + 幂等写 =====
    List<ProductDemandForecast> selectForecasts(@Param("sku") String sku,
                                                @Param("confidence") String confidence,
                                                @Param("marketplaceid") String marketplaceid,
                                                @Param("limit") Integer limit);
    int upsertForecast(@Param("f") ProductDemandForecast f);

    // ===== 展示字段补齐：按 sku+marketplaceid 批量取商品图片（非计算/非落库）=====
    List<Map<String, Object>> selectProductImages(@Param("skus") List<String> skus);

    // ===== 展示字段补齐：按 groupid 批量取店铺名（非计算/非落库）=====
    List<Map<String, Object>> selectGroupNames(@Param("groupids") List<Long> groupids);

    // ===== 经营主档：读全部 + 幂等写（C/F维标签 + P2 goal 输入）=====
    List<Map<String, Object>> selectAllProfiles();
    int upsertProfile(@Param("sku") String sku, @Param("asin") String asin,
                      @Param("marketplaceid") String marketplaceid, @Param("owner") String owner,
                      @Param("goal") String goal, @Param("locked") Boolean locked,
                      @Param("minProfit") java.math.BigDecimal minProfit,
                      @Param("deadline") java.sql.Date deadline, @Param("notes") String notes);
}
