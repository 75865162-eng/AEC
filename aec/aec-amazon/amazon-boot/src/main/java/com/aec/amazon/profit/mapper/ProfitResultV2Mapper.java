package com.aec.amazon.profit.mapper;

import com.aec.amazon.profit.pojo.entity.ProfitResultV2;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 统一利润结果 v2 Mapper。
 * 继承 BaseMapper 提供常规 CRUD；upsert 走 XML（按业务唯一键 uk_scope_period_ver 幂等）。
 */
@Mapper
public interface ProfitResultV2Mapper extends BaseMapper<ProfitResultV2> {

    /**
     * 幂等写入：按 (scope_type, sku, marketplace, period, calc_version) 冲突则更新。
     *
     * @param r 引擎计算结果（已映射到实体）
     * @return 影响行数
     */
    int upsert(@Param("r") ProfitResultV2 r);
}
