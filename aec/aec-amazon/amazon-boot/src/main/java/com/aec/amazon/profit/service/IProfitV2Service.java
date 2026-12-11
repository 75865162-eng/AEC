package com.aec.amazon.profit.service;

import com.aec.amazon.profit.pojo.entity.ProfitResultV2;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;
import java.util.Map;

/**
 * 统一利润引擎 v2 服务（P0）。
 * 查询统一利润结果；重算从源表取数并调用唯一引擎 UniformProfitEngine 计算后幂等写入。
 */
public interface IProfitV2Service extends IService<ProfitResultV2> {

    /** 按条件查询 v2 结果 */
    List<ProfitResultV2> query(String sku, String marketplace, String periodStart, String periodEnd, Integer limit);

    /**
     * 从源表重算并写入 v2。
     *
     * @param dryRun      true=只计算不写库（用于验证）
     * @param calcVersion 结果版本标识
     * @return 统计信息（scanned/calculated/written/dashMargin/incomplete/elapsedMs）
     */
    Map<String, Object> recalculate(boolean dryRun, String calcVersion);
}
