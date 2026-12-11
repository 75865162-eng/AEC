package com.aec.amazon.strategy.service;

import com.aec.amazon.strategy.pojo.entity.ProductInventoryHealth;
import com.aec.amazon.strategy.pojo.entity.ProductStrategyTag;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;
import java.util.Map;

/** P1 商品经营策略服务：库存健康 + 经营标签。 */
public interface IP1StrategyService extends IService<ProductInventoryHealth> {

    /** 查询库存健康结果 */
    List<ProductInventoryHealth> queryHealth(String sku, String status, Integer riskLevel, Integer limit);

    /** 查询经营标签 */
    List<ProductStrategyTag> queryTags(String sku, String dimension, Integer limit);

    /**
     * 从补货结果重算库存健康 + 自动生成 A/B 维标签。
     * @param dryRun true=只算不写
     */
    Map<String, Object> recalculate(boolean dryRun);
}
