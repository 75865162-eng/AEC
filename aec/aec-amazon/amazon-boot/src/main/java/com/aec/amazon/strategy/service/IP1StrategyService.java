package com.aec.amazon.strategy.service;

import com.aec.amazon.strategy.pojo.entity.ProductInventoryHealth;
import com.aec.amazon.strategy.pojo.entity.ProductStrategyTag;
import com.aec.amazon.strategy.pojo.entity.ProductDemandForecast;
import com.aec.amazon.strategy.pojo.entity.ProductSeasonalityWeights;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;
import java.util.Map;

/** P1 商品经营策略服务：库存健康 + 经营标签。 */
public interface IP1StrategyService extends IService<ProductInventoryHealth> {

    /** 查询库存健康结果 */
    List<ProductInventoryHealth> queryHealth(String sku, String status, Integer riskLevel, String marketplaceid, Integer limit);

    /** 查询经营标签 */
    List<ProductStrategyTag> queryTags(String sku, String dimension, Integer limit);

    /** 查询经营标签（支持子SKU / 本地产品ASIN / 站点过滤，供 MCP 与前端共用） */
    List<ProductStrategyTag> queryTags(String sku, String asin, String marketplaceid, String dimension, Integer limit);

    /**
     * 人工保存经营标签（最高优先级，落库并 locked=1 防重算覆盖，写变化历史）。
     * 校验维度 A/B/C/F 与标签代码合法性，非法输入拒绝，不臆造。
     */
    Map<String, Object> saveManualTag(ProductStrategyTag tag, Long operator);

    /**
     * 批量导入经营标签：逐行复用 saveManualTag 的校验/幂等/锁定/历史口径。
     * 单行非法只记失败原因、不影响其它行；不臆造、不补零。
     * @return total/success/failed/details（每行 sku/dimension/tagCode/ok/reason）
     */
    Map<String, Object> batchImportTags(List<ProductStrategyTag> rows, Long operator);

    /** 查询经营主档（C/F 维目标来源，前端可维护） */
    List<Map<String, Object>> queryProfiles(String sku, Integer limit);

    /** 保存经营主档（经营目标/负责人/最低利润/截止日），幂等只更非 NULL 字段 */
    Map<String, Object> saveProfile(Map<String, Object> profile);

    /**
     * 从补货结果重算库存健康 + 标签（A/B/C/F 维；季节 D 维已下线）。
     * @param dryRun true 只算不写
     */
    Map<String, Object> recalculate(boolean dryRun);

    // ===== 需求预测 =====
    /** 查询需求预测 */
    List<ProductDemandForecast> queryForecasts(String sku, String confidence, String marketplaceid, Integer limit);

    /**
     * 从补货结果 P0 加权日均重算需求预测（单一口径：P0加权日均×30×权重比R，1~10倍）。
     * @param targetMonth 目标月 1~12（0=当前月）
     * @param dryRun true 只算不写
     */
    Map<String, Object> recalculateForecast(int targetMonth, boolean dryRun);

    // ===== 季节权重 =====
    List<ProductSeasonalityWeights> queryWeights();
    ProductSeasonalityWeights getWeight(String sku, String marketplaceid);
    Map<String, Object> saveWeight(ProductSeasonalityWeights w);

    /**
     * 批量导入淡旺季权重（AI 提案/Excel/JSON 统一入口）。
     * 逐行复用 saveWeight 口径：10~100/NULL 校验、幂等 upsert、写变化历史、单行失败不影响其它行、上限 5000。
     * MANUAL 锁定行默认不被覆盖（skipLocked=true）。
     *
     * @param rows       权重行
     * @param operator   操作人（AI 提案可为 null）
     * @param skipLocked 是否跳过 MANUAL 锁定行
     */
    Map<String, Object> batchImportWeights(List<ProductSeasonalityWeights> rows, Long operator, boolean skipLocked);

    /** 查询权重变化历史（审计/回滚依据）。 */
    List<Map<String, Object>> queryWeightHistory(String sku, String marketplaceid, Integer limit);

    /** 回滚到指定历史记录的旧值（取该记录 old_weights 写回，形成新的审计链）。 */
    Map<String, Object> restoreWeightFromHistory(Long historyId);

    /**
     * 全站复用：按 SKU 批量取商品主档图片可访问 URL（国家-店铺名/SKU 图片默认规则的数据源）。
     * 复用 selectProductImages + FileUpload.getPictureImage，不补造 URL；返回 key 含 sku 与 sku|marketplaceid 两种。
     */
    Map<String, String> queryProductImageUrls(List<String> skus);

    /**
     * 产品导入导出合并用：按 SKU(即ASIN) 列表批量取淡旺季权重与五维经营标签。
     * 返回 { weights: { sku: {w1..w12,source,confidence,reason} }, tags: { sku: {A,B,C,D,F: tagCode} } }。
     * 仅返回有记录的 sku，未配置的维度/月份不补造。用于 erp 导出 Excel 一次拿全数据建索引，避免逐行 Feign 调用。
     */
    Map<String, Object> batchQueryForExport(List<String> skus);
}
