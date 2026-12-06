package com.aec.amazon.inventory.controller;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.aec.amazon.inventory.mapper.ReplenishRuleMapper;
import com.aec.amazon.inventory.mapper.ReplenishResultMapper;
import com.aec.amazon.inventory.pojo.dto.ReplenishResultDTO;
import com.aec.amazon.inventory.pojo.vo.ReplenishResultVo;
import com.aec.amazon.inventory.service.impl.ReplenishCalcServiceImpl;
import com.aec.amazon.inventory.service.impl.ReplenishPlanServiceImpl;
import com.aec.common.result.Result;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 补货建议统一控制器：列表/统计/详情/规则/计算/计划。
 *
 * @author aec team
 * @since 2026-12-06
 */
@Api(tags = "补货建议")
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/replenish")
public class ReplenishController {

    final ReplenishResultMapper resultMapper;
    final ReplenishRuleMapper ruleMapper;
    final ReplenishCalcServiceImpl calcService;
    final ReplenishPlanServiceImpl planService;
    final ObjectMapper objectMapper;

    // ==================== 建议主页面 ====================

    @ApiOperation("补货建议分页列表")
    @PostMapping("/list")
    public Result<IPage<ReplenishResultVo>> list(@RequestBody ReplenishResultDTO dto) {
        UserInfo u = UserInfoContext.get();
        dto.setShopid(u.getCompanyid());
        return Result.success(resultMapper.selectResultPage(dto.getPage(), dto));
    }

    @ApiOperation("顶部统计卡片(与筛选条件一致)")
    @PostMapping("/summary")
    public Result<Map<String, Object>> summary(@RequestBody ReplenishResultDTO dto) {
        UserInfo u = UserInfoContext.get();
        dto.setShopid(u.getCompanyid());
        return Result.success(resultMapper.selectSummary(dto));
    }

    @ApiOperation("补货详情(计算过程追溯)")
    @GetMapping("/detail")
    public Result<ReplenishResultVo> detail(@RequestParam Long id) {
        return Result.success(resultMapper.selectById(id));
    }

    // ==================== 计算 ====================

    @ApiOperation("全量重算(当前店铺，前端手动触发)")
    @PostMapping("/calculate")
    public Result<Map<String, Object>> calculate() {
        UserInfo u = UserInfoContext.get();
        int count = calcService.calculate(u.getCompanyid());
        Map<String, Object> r = new HashMap<>();
        r.put("count", count);
        return Result.success(r);
    }

    /**
     * 定时任务入口：按指定店铺重算，无用户上下文。
     * 供 AEC-SYNC 任务通过 HTTP 调用；shopid 为空时遍历所有启用店铺。
     * 注意：此接口放在无需鉴权的内部路径风格与现有 AEC-SYNC 任务一致
     *（参考 /api/v0/orders/refreshOrder 等定时任务端点）。
     */
    @ApiOperation("定时计算入口(按店铺，无用户上下文)")
    @RequestMapping(value = "/calculateByShop", method = { org.springframework.web.bind.annotation.RequestMethod.GET, org.springframework.web.bind.annotation.RequestMethod.POST })
    public Result<Map<String, Object>> calculateByShop(@RequestParam(required = false) String shopid) {
        int count;
        if (shopid != null && !shopid.isEmpty()) {
            count = calcService.calculate(shopid);
        } else {
            count = calcService.calculateAllShops();
        }
        Map<String, Object> r = new HashMap<>();
        r.put("count", count);
        return Result.success(r);
    }

    // ==================== 规则 ====================

    @ApiOperation("规则列表")
    @GetMapping("/rules")
    public Result<List<Map<String, Object>>> rules() {
        return Result.success(ruleMapper.listRules(UserInfoContext.get().getCompanyid()));
    }

    @ApiOperation("保存规则(含版本留痕)")
    @PostMapping("/rule/save")
    public Result<Map<String, Object>> saveRule(@RequestBody Map<String, Object> rule) {
        UserInfo u = UserInfoContext.get();
        rule.put("shopid", u.getCompanyid());
        rule.put("operator", u.getId());
        ruleMapper.saveRule(rule);
        Object rid = rule.get("id");
        Long ruleId = rid == null ? 0L : Long.valueOf(rid.toString());
        try {
            ruleMapper.saveVersion(ruleId, u.getCompanyid(), objectMapper.writeValueAsString(rule),
                    "save", String.valueOf(rule.get("remark")), String.valueOf(u.getId()));
        } catch (Exception ignore) {
            // 版本快照写入失败不影响主流程
        }
        return Result.success(rule);
    }

    @ApiOperation("删除规则")
    @PostMapping("/rule/delete")
    public Result<?> deleteRule(@RequestParam Long id) {
        UserInfo u = UserInfoContext.get();
        Map<String, Object> rule = ruleMapper.getRule(id);
        ruleMapper.deleteRule(id, u.getCompanyid());
        if (rule != null) {
            try {
                ruleMapper.saveVersion(id, u.getCompanyid(), objectMapper.writeValueAsString(rule),
                        "delete", "规则删除", String.valueOf(u.getId()));
            } catch (Exception ignore) { }
        }
        return Result.success();
    }

    @ApiOperation("规则历史版本")
    @GetMapping("/rule/versions")
    public Result<List<Map<String, Object>>> ruleVersions(@RequestParam Long ruleId) {
        return Result.success(ruleMapper.listVersions(ruleId));
    }

    // ==================== 补货计划 ====================

    @ApiOperation("加入补货计划(单个/批量)")
    @PostMapping("/plan/add")
    public Result<Map<String, Object>> planAdd(@RequestBody Map<String, Object> body) {
        UserInfo u = UserInfoContext.get();
        // Jackson 将 JSON 数字解析为 Integer，直接强转 List<Long> 会 ClassCastException；
        // 逐元素转 Long，兼容 Integer/Long/String
        List<Long> ids = new ArrayList<>();
        Object rawIds = body.get("resultIds");
        if (rawIds instanceof List<?>) {
            for (Object o : (List<?>) rawIds) {
                if (o != null) ids.add(Long.valueOf(o.toString()));
            }
        }
        Map<String, Object> header = body.get("header") instanceof Map
                ? (Map<String, Object>) body.get("header") : new HashMap<>();
        return Result.success(planService.addToPlan(ids, header, u));
    }

    @ApiOperation("调整计划明细")
    @PostMapping("/plan/adjust")
    public Result<?> planAdjust(@RequestBody Map<String, Object> body) {
        UserInfo u = UserInfoContext.get();
        planService.adjustItem(
                Long.valueOf(body.get("itemId").toString()),
                body.get("planQty") == null ? null : Integer.valueOf(body.get("planQty").toString()),
                body.get("routeType") == null ? null : Integer.valueOf(body.get("routeType").toString()),
                body.get("channel") == null ? null : body.get("channel").toString(),
                body.get("shipDate") == null ? null : body.get("shipDate").toString(),
                body.get("arriveDate") == null ? null : body.get("arriveDate").toString(),
                body.get("reason") == null ? "" : body.get("reason").toString(), u);
        return Result.success();
    }

    @ApiOperation("关联ERP采购单(运营在ERP建单后回写)")
    @PostMapping("/plan/linkPurchase")
    public Result<?> linkPurchase(@RequestParam Long planId, @RequestParam Long purchaseFormId) {
        planService.linkPurchase(planId, purchaseFormId, UserInfoContext.get());
        return Result.success();
    }

    @ApiOperation("取消补货计划")
    @PostMapping("/plan/cancel")
    public Result<?> cancelPlan(@RequestParam Long planId) {
        planService.cancelPlan(planId, UserInfoContext.get());
        return Result.success();
    }

    @ApiOperation("补货计划列表")
    @GetMapping("/plan/list")
    public Result<List<Map<String, Object>>> planList(@RequestParam(required = false) String status) {
        return Result.success(planService.listPlans(UserInfoContext.get().getCompanyid(), status));
    }

    @ApiOperation("补货计划详情")
    @GetMapping("/plan/detail")
    public Result<Map<String, Object>> planDetail(@RequestParam Long id) {
        return Result.success(planService.getPlan(id, UserInfoContext.get().getCompanyid()));
    }

    @ApiOperation("操作日志")
    @GetMapping("/logs")
    public Result<List<Map<String, Object>>> logs(@RequestParam(required = false) String bizType) {
        return Result.success(planService.listLogs(UserInfoContext.get().getCompanyid(), bizType));
    }
}
