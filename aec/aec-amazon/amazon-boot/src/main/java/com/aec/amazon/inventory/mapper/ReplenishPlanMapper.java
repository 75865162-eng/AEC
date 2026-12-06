package com.aec.amazon.inventory.mapper;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 补货计划 Mapper。
 *
 * @author aec team
 * @since 2026-12-06
 */
@Mapper
public interface ReplenishPlanMapper {

    int savePlan(@Param("plan") Map<String, Object> plan);

    int savePlanItems(@Param("items") List<Map<String, Object>> items);

    List<Map<String, Object>> listPlans(@Param("shopid") String shopid, @Param("status") String status);

    Map<String, Object> getPlan(@Param("id") Long id, @Param("shopid") String shopid);

    List<Map<String, Object>> listPlanItems(@Param("planId") Long planId);

    /** 更新计划明细的调整量与状态 */
    int updatePlanItem(@Param("id") Long id, @Param("planQty") Integer planQty,
                       @Param("routeType") Integer routeType, @Param("channel") String channel,
                       @Param("shipDate") String shipDate, @Param("arriveDate") String arriveDate,
                       @Param("reason") String reason, @Param("status") String status);

    int updatePlanStatus(@Param("id") Long id, @Param("status") String status,
                         @Param("purchaseFormId") Long purchaseFormId);

    /** 回写补货建议的计划状态，避免重复生成 */
    int markResultPlanned(@Param("ids") List<Long> ids, @Param("status") String status);

    /** 按计划ID取来源建议ID(从明细表)，用于取消计划时回退建议状态 */
    List<Long> listResultIdsByPlan(@Param("planId") Long planId);

    int saveLog(@Param("log") Map<String, Object> log);

    List<Map<String, Object>> listLogs(@Param("shopid") String shopid, @Param("bizType") String bizType);

    /** 生成计划单号（用序列号规则） */
    String nextPlanNo(@Param("shopid") String shopid);
}
