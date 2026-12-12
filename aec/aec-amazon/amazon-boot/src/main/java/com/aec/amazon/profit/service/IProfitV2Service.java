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

    /**
     * 按条件查询 v2 结果。
     *
     * <p>【P0-1 虚假利润隔离 2026-12-12】calcVersion 可选：指定时仅返回该口径版本；
     * 未指定时默认排除已被判定为虚假的历史 backfill 版本（缺成本按 0 计入，产出 42%~64% 假毛利），
     * 只返回可信口径（needsdata / recalc 等），从 API 层阻断虚假 ACTUAL 利润对外呈现。
     * 数据层已由迁移脚本 009 备份后删除 backfill 行；本层排除为双保险。如需对比历史可查备份表
     * t_profit_result_v2_bak_20261212；显式传 backfill 版本时尊重调用方。</p>
     */
    List<ProfitResultV2> query(String sku, String marketplace, String periodStart, String periodEnd,
                               String calcVersion, Integer limit);

    /**
     * 从源表重算并写入 v2。
     *
     * @param dryRun      true=只计算不写库（用于验证）
     * @param calcVersion 结果版本标识
     * @return 统计信息（scanned/calculated/written/dashMargin/incomplete/elapsedMs）
     */
    Map<String, Object> recalculate(boolean dryRun, String calcVersion);

    /**
     * 合计毛利率（冻结字典 M003，D2+D3）：按站点+币种分组，加权合计，剔除 NEEDS_DATA 行。
     * 只读聚合，不改任何数据。
     *
     * @param calcVersion 权威版本（为空时取 v2.0.0-p0-needsdata）
     * @return 聚合结果列表，每项含 marketplace/currency/sumProfit/sumIncome/aggregateMargin/validRows/needsDataRows/coverage
     */
    List<Map<String, Object>> aggregateMargin(String calcVersion);
}
