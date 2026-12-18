package com.aec.amazon.replenish3.mapper;

import com.aec.amazon.replenish3.pojo.entity.ProductReplenishScenario;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * P3 智能补货 Mapper：读补货结果/预测/权重真实源，幂等写三场景结果。
 */
@Mapper
public interface P3ReplenishMapper extends BaseMapper<ProductReplenishScenario> {

    /** 读补货源：库存各仓口径 + 到货批次日期 + lead_detail + 断货日（真实数据） */
    List<Map<String, Object>> selectReplenishSource();

    /** 读各仓库存明细用于逐日模拟到货批次（sku+market -> 到货日/数量） */
    List<Map<String, Object>> selectArrivals();

    /** 读 P1 需求预测（自然/广告增量/置信度/低基数） */
    List<Map<String, Object>> selectForecastSource();

    /** 读季节权重（用于旺季阶段判定与季节系数） */
    List<Map<String, Object>> selectWeights();

    /** 读补货季节配置（season_enabled/season_intensity） */
    Map<String, Object> selectReplenishConfig(@Param("shopid") String shopid);

    /** 读店铺补货规则（safe_days/target_cover_days 等；shopid 不命中回退全局规则） */
    Map<String, Object> selectRule(@Param("shopid") String shopid);

    /** 读经营标签 A/B/C/F（用于清库存红线与生命周期档位） */
    List<Map<String, Object>> selectTags();

    /** 查询三场景结果 */
    List<ProductReplenishScenario> selectScenarios(@Param("sku") String sku,
                                                   @Param("scenario") String scenario,
                                                   @Param("alertType") String alertType,
                                                   @Param("limit") Integer limit);

    /** 幂等写三场景结果：唯一键 uk_sku_market_scenario */
    int upsertScenario(@Param("s") ProductReplenishScenario s);

    /** 预警分布统计（按场景过滤：三场景行并存，不按 scenario 过滤会把同 SKU 计 3 次） */
    List<Map<String, Object>> countByAlert(@Param("scenario") String scenario);
}
