package com.aec.amazon.replenish3.service;

import com.aec.amazon.replenish3.pojo.entity.ProductReplenishScenario;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** P3 智能补货服务接口。 */
public interface IP3ReplenishService {

    /** 查询三场景结果 */
    List<ProductReplenishScenario> queryScenarios(String sku, String scenario, String alertType, Integer limit);

    /** 预警分布统计（scenario 为空=全部场景，页面传 BASE 避免三场景重复计数） */
    List<Map<String, Object>> countByAlert(String scenario);

    /**
     * 重算三场景（默认 dryRun 只算不写）。
     *
     * @param dryRun        true=只算不写
     * @param simulationDays 逐日模拟天数（90~180，默认90）
     * @param targetMonths  目标覆盖月数（默认3）
     */
    Map<String, Object> recalculate(boolean dryRun, int simulationDays, BigDecimal targetMonths);

    /** 单 SKU 即时推演（不写库，供前端交互） */
    Map<String, Object> simulateOne(String sku, String marketplaceid, int simulationDays);
}
