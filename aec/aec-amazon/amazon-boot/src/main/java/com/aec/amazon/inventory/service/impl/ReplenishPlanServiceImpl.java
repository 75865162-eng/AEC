package com.aec.amazon.inventory.service.impl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aec.amazon.inventory.mapper.ReplenishPlanMapper;
import com.aec.amazon.inventory.mapper.ReplenishResultMapper;
import com.aec.amazon.inventory.pojo.vo.ReplenishResultVo;
import com.aec.common.user.UserInfo;

import lombok.RequiredArgsConstructor;

/**
 * 补货计划服务：建议转计划、调整、对接采购单、操作留痕。
 *
 * 对接采购的口径（经用户拍板 + 数据现实约束）：
 *  - 现有 ERP 采购单 savePurchaseDataAction 强制要求 supplier/itemprice/orderprice，
 *    这些字段补货建议中没有，且按铁律不得伪造。
 *  - 因此：加入计划仅生成"待采购"计划并关联物料；运营在现有 ERP 采购流程补全
 *    供应商与价格并生成采购单后，通过 /linkPurchase 回写采购单号。
 *  - 这样既不重复建设采购系统，也不伪造数据，且保留完整状态链路。
 *
 * @author aec team
 * @since 2026-12-06
 */
@Service
@RequiredArgsConstructor
public class ReplenishPlanServiceImpl {

    private final ReplenishPlanMapper planMapper;
    private final ReplenishResultMapper resultMapper;

    /**
     * 把补货建议加入补货计划（支持单品与批量）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> addToPlan(List<Long> resultIds, Map<String, Object> planHeader, UserInfo user) {
        String shopid = user.getCompanyid();
        List<ReplenishResultVo> results = new ArrayList<>();
        for (Long id : resultIds) {
            ReplenishResultVo vo = resultMapper.selectById(id);
            if (vo != null && (vo.getFinalQty() == null || vo.getFinalQty() <= 0)) {
                // 只加入有实际建议量的记录，避免生成空计划
                continue;
            }
            if (vo != null) results.add(vo);
        }
        if (results.isEmpty()) {
            throw new IllegalArgumentException("所选建议无可补货数量，无法加入计划");
        }

        String planNo = planMapper.nextPlanNo(shopid);
        int suggestTotal = results.stream().mapToInt(r -> nz(r.getFinalQty())).sum();

        Map<String, Object> plan = new HashMap<>();
        plan.put("plan_no", planNo);
        plan.put("shopid", shopid);
        plan.put("status", "已加入计划");
        plan.put("route_type", planHeader.get("routeType"));
        plan.put("total_suggest_qty", suggestTotal);
        plan.put("total_plan_qty", suggestTotal);
        plan.put("remark", planHeader.get("remark"));
        plan.put("creator", user.getId());
        plan.put("operator", user.getId());
        planMapper.savePlan(plan);
        Long planId = toLong(plan.get("id"));

        List<Map<String, Object>> items = new ArrayList<>();
        for (ReplenishResultVo vo : results) {
            Map<String, Object> item = new HashMap<>();
            item.put("plan_id", planId);
            item.put("result_id", vo.getId());
            item.put("shopid", shopid);
            item.put("msku", vo.getMsku());
            item.put("asin", vo.getAsin());
            item.put("marketplaceid", vo.getMarketplaceid());
            item.put("suggest_qty", vo.getFinalQty());
            item.put("plan_qty", vo.getFinalQty());
            item.put("route_type", vo.getRouteType());
            item.put("channel", vo.getSuggestChannel());
            item.put("plan_ship_date", vo.getSuggestShipDate());
            item.put("plan_arrive_date", vo.getSuggestArriveDate());
            item.put("adjust_reason", "");
            item.put("status", "待采购");
            items.add(item);
        }
        planMapper.savePlanItems(items);

        // 回写建议状态，避免重复生成
        List<Long> ids = new ArrayList<>();
        for (ReplenishResultVo vo : results) ids.add(vo.getId());
        planMapper.markResultPlanned(ids, "已加入计划");

        writeLog(shopid, "plan", planId, null, "加入补货计划", null,
                planNo + "(" + results.size() + "个SKU)", String.valueOf(planHeader.get("remark")), user);

        Map<String, Object> ret = new HashMap<>();
        ret.put("planId", planId);
        ret.put("planNo", planNo);
        ret.put("itemCount", results.size());
        ret.put("totalQty", suggestTotal);
        return ret;
    }

    /** 调整补货数量/渠道/时间，记录调整原因与操作人。 */
    @Transactional(rollbackFor = Exception.class)
    public void adjustItem(Long itemId, Integer planQty, Integer routeType, String channel,
                           String shipDate, String arriveDate, String reason, UserInfo user) {
        String shopid = user.getCompanyid();
        planMapper.updatePlanItem(itemId, planQty, routeType, channel, shipDate, arriveDate, reason, "待采购");
        writeLog(shopid, "adjust", itemId, null, "调整补货数量/渠道", null,
                "planQty=" + planQty + ",channel=" + channel, reason, user);
    }

    /** 运营在ERP生成采购单后回写采购单号，状态推进到"采购中"。 */
    @Transactional(rollbackFor = Exception.class)
    public void linkPurchase(Long planId, Long purchaseFormId, UserInfo user) {
        planMapper.updatePlanStatus(planId, "采购中", purchaseFormId);
        writeLog(user.getCompanyid(), "purchase", planId, null, "关联ERP采购单", null,
                "purchaseFormId=" + purchaseFormId, "", user);
    }

    /** 取消补货计划，并把来源建议状态恢复为待处理，允许重新生成。 */
    @Transactional(rollbackFor = Exception.class)
    public void cancelPlan(Long planId, UserInfo user) {
        String shopid = user.getCompanyid();
        Map<String, Object> plan = planMapper.getPlan(planId, shopid);
        planMapper.updatePlanStatus(planId, "已取消", null);
        if (plan != null && plan.get("result_id") != null) {
            List<Long> ids = new ArrayList<>();
            ids.add(toLong(plan.get("result_id")));
            planMapper.markResultPlanned(ids, "待处理");
        }
        writeLog(shopid, "cancel", planId, null, "取消补货计划", "已加入计划", "已取消", "", user);
    }

    public List<Map<String, Object>> listPlans(String shopid, String status) {
        return planMapper.listPlans(shopid, status);
    }

    public Map<String, Object> getPlan(Long id, String shopid) {
        Map<String, Object> plan = planMapper.getPlan(id, shopid);
        if (plan != null) {
            plan.put("items", planMapper.listPlanItems(id));
        }
        return plan;
    }

    public List<Map<String, Object>> listLogs(String shopid, String bizType) {
        return planMapper.listLogs(shopid, bizType);
    }

    private void writeLog(String shopid, String bizType, Long bizId, String msku, String action,
                          String before, String after, String reason, UserInfo user) {
        Map<String, Object> log = new HashMap<>();
        log.put("shopid", shopid);
        log.put("biz_type", bizType);
        log.put("biz_id", bizId);
        log.put("msku", msku);
        log.put("action", action);
        log.put("before_value", before);
        log.put("after_value", after);
        log.put("reason", reason);
        log.put("operator", user == null ? null : user.getId());
        log.put("operator_name", user == null ? null : user.getUserName());
        planMapper.saveLog(log);
    }

    private static int nz(Integer i) { return i == null ? 0 : i; }
    private static long toLong(Object o) {
        if (o == null) return 0;
        return o instanceof Number ? ((Number) o).longValue() : Long.parseLong(o.toString());
    }
}
