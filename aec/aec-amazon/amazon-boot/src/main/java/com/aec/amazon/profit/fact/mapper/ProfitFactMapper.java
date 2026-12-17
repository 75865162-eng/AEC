package com.aec.amazon.profit.fact.mapper;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 手册口径事实层查询 Mapper。 */
@Mapper
public interface ProfitFactMapper {

    /**
     * 按 SKU+站点+店铺 聚合区间（stat_date）指标：28 项公式字段 + 销量/订单量/退款量。
     * profit 在无结算费用覆盖（settlement_flag 为空）时返回 null（不补零）。
     */
    List<Map<String, Object>> selectSkuProfitAgg(@Param("begin") String begin,
                                                 @Param("end") String end,
                                                 @Param("skuList") List<String> skuList,
                                                 @Param("metrics") List<String> metrics);
}
