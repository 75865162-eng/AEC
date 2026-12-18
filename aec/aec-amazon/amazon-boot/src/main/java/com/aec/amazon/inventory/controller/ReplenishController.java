package com.aec.amazon.inventory.controller;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.aec.amazon.inventory.mapper.ReplenishRuleMapper;
import com.aec.amazon.inventory.mapper.ReplenishResultMapper;
import com.aec.amazon.inventory.pojo.dto.ReplenishResultDTO;
import com.aec.amazon.inventory.pojo.vo.ReplenishResultVo;
import com.aec.amazon.inventory.service.ReplenishParentAggregator;
import com.aec.amazon.inventory.service.impl.ReplenishCalcServiceImpl;
import com.aec.amazon.inventory.service.impl.ReplenishPlanServiceImpl;
import com.aec.common.result.Result;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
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
    final ReplenishParentAggregator parentAggregator;
    final ObjectMapper objectMapper;

    // ==================== 建议主页面 ====================

    @ApiOperation("补货建议分页列表(groupBy=parentsku 时按父SKU=本地SKU 聚合)")
    @PostMapping("/list")
    public Result<IPage<ReplenishResultVo>> list(@RequestBody ReplenishResultDTO dto) {
        UserInfo u = UserInfoContext.get();
        dto.setShopid(u.getCompanyid());
        dto.setOrder(safeOrder(dto.getOrder()));
        if (isParentGroup(dto)) {
            List<ReplenishResultVo> grouped = parentAggregator.aggregate(resultMapper.selectResultList(dto));
            parentAggregator.sort(grouped, dto.getSortField(), dto.getOrder(), dto.getPriorityTop());
            long current = Math.max(1, dto.getCurrentpage());
            long size = Math.max(1, dto.getPagesize());
            Page<ReplenishResultVo> page = new Page<>(current, size, grouped.size());
            int from = (int) Math.min((current - 1) * size, grouped.size());
            int to = (int) Math.min(from + size, grouped.size());
            page.setRecords(new ArrayList<>(grouped.subList(from, to)));
            return Result.success(page);
        }
        return Result.success(resultMapper.selectResultPage(dto.getPage(), dto));
    }

    /** groupBy=parentsku 时走父SKU聚合。 */
    private static boolean isParentGroup(ReplenishResultDTO dto) {
        return dto != null && dto.getGroupBy() != null && "parentsku".equalsIgnoreCase(dto.getGroupBy().trim());
    }

    /** 【安全加固】order 会被 ${} 拼进 ORDER BY，仅允许 asc/desc。 */
    private static String safeOrder(String order) {
        return "asc".equalsIgnoreCase(order) ? "asc" : "desc";
    }

    @ApiOperation("顶部统计卡片(与筛选条件一致)")
    @PostMapping("/summary")
    public Result<Map<String, Object>> summary(@RequestBody ReplenishResultDTO dto) {
        UserInfo u = UserInfoContext.get();
        dto.setShopid(u.getCompanyid());
        dto.setOrder(safeOrder(dto.getOrder()));
        if (isParentGroup(dto)) {
            List<ReplenishResultVo> grouped = parentAggregator.aggregate(resultMapper.selectResultList(dto));
            long need = 0, soon = 0, out = 0, suggest = 0, pending = 0;
            for (ReplenishResultVo r : grouped) {
                int fq = r.getFinalQty() == null ? 0 : r.getFinalQty();
                if (fq > 0) need++;
                if ("即将断货".equals(r.getStockoutStatus())) soon++;
                if ("已断货".equals(r.getStockoutStatus())
                        || (r.getCoverDays() != null && r.getCoverDays().compareTo(java.math.BigDecimal.ZERO) <= 0)) out++;
                suggest += fq;
                if ("待处理".equals(r.getPlanStatus()) && fq > 0) pending++;
            }
            Map<String, Object> sum = new HashMap<>();
            sum.put("total", grouped.size());
            sum.put("needReplenishCount", need);
            sum.put("soonStockoutCount", soon);
            sum.put("stockoutCount", out);
            sum.put("suggestTotalQty", suggest);
            sum.put("suggestAmount", null);
            sum.put("pendingCount", pending);
            return Result.success(sum);
        }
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
        String shopid = UserInfoContext.get().getCompanyid();
        List<Map<String, Object>> list = ruleMapper.listRules(shopid);
        if (list == null) list = new ArrayList<>();
        // 系统默认规则是补货建议计算的兜底口径。当店铺尚未配置全局默认规则(scope=0)时，
        // 补一条"内置默认"展示出来，避免"建议补货有数量、规则设置却显示暂无数据"的口径割裂。
        // 该行未落库(builtin=true)，运营编辑保存后即固化为正式规则；scope=0 不可删除。
        if (!hasGlobalDefault(list)) {
            list.add(ReplenishCalcServiceImpl.systemDefaultRule(shopid));
        }
        return Result.success(list);
    }

    /** 是否已存在全局默认规则：scope=0 且未绑定 SKU/站点（对全店铺生效）。 */
    private boolean hasGlobalDefault(List<Map<String, Object>> list) {
        for (Map<String, Object> m : list) {
            Object scope = m.get("scope");
            int sc = scope instanceof Number ? ((Number) scope).intValue()
                    : (scope == null ? -1 : Integer.parseInt(scope.toString()));
            String msku = m.get("msku") == null ? "" : m.get("msku").toString();
            String market = m.get("marketplaceid") == null ? "" : m.get("marketplaceid").toString();
            if (sc == 0 && msku.isEmpty() && market.isEmpty()) return true;
        }
        return false;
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

    @ApiOperation("补货全局配置(含淡旺季影响因子开关/强度)")
    @GetMapping("/config")
    public Result<Map<String, Object>> config() {
        Map<String, Object> cfg = ruleMapper.selectConfig(UserInfoContext.get().getCompanyid());
        if (cfg == null) {
            cfg = new HashMap<>();
            cfg.put("season_enabled", false);
            cfg.put("season_intensity", java.math.BigDecimal.ZERO);
        }
        // P2：历史叠加层缺省值（配置行不存在/旧库未迁移时也有明确值）
        if (!cfg.containsKey("season_source")) cfg.put("season_source", "W12");
        if (!cfg.containsKey("history_weight_enabled")) cfg.put("history_weight_enabled", false);
        if (!cfg.containsKey("hist_influence_weight")) cfg.put("hist_influence_weight", new java.math.BigDecimal("0.20"));
        if (!cfg.containsKey("hist_window_months")) cfg.put("hist_window_months", 3);
        return Result.success(cfg);
    }

    @ApiOperation("保存淡旺季影响因子配置(全局开关+强度)")
    @PostMapping("/config/season")
    public Result<?> saveSeasonConfig(@RequestBody Map<String, Object> body) {
        Object enabled = body.get("enabled");
        Object intensity = body.get("intensity");
        boolean en = enabled != null && (Boolean.TRUE.equals(enabled) || "1".equals(String.valueOf(enabled)) || "true".equalsIgnoreCase(String.valueOf(enabled)));
        java.math.BigDecimal inten = new java.math.BigDecimal(intensity == null ? "0" : String.valueOf(intensity));
        if (inten.compareTo(java.math.BigDecimal.ZERO) < 0) inten = java.math.BigDecimal.ZERO;
        if (inten.compareTo(java.math.BigDecimal.ONE) > 0) inten = java.math.BigDecimal.ONE;
        ruleMapper.saveSeasonConfig(UserInfoContext.get().getCompanyid(), en, inten);
        return Result.success();
    }

    @ApiOperation("P2：保存历史同期销量叠加层配置(开关/影响权重α/参考窗口/季节来源)")
    @PostMapping("/config/history")
    public Result<?> saveHistoryConfig(@RequestBody Map<String, Object> body) {
        Object enabled = body.get("enabled");
        boolean en = enabled != null && (Boolean.TRUE.equals(enabled) || "1".equals(String.valueOf(enabled)) || "true".equalsIgnoreCase(String.valueOf(enabled)));
        java.math.BigDecimal alpha = new java.math.BigDecimal(body.get("alpha") == null ? "0.20" : String.valueOf(body.get("alpha")));
        if (alpha.compareTo(java.math.BigDecimal.ZERO) < 0) alpha = java.math.BigDecimal.ZERO;
        if (alpha.compareTo(java.math.BigDecimal.ONE) > 0) alpha = java.math.BigDecimal.ONE;
        int window = 3;
        try { window = Integer.parseInt(String.valueOf(body.get("windowMonths"))); } catch (Exception ignore) {}
        if (window < 1) window = 3;
        if (window > 6) window = 6;
        String source = String.valueOf(body.get("seasonSource") == null ? "W12" : body.get("seasonSource"));
        if (!"W12".equals(source) && !"WORKBOOK".equals(source)) source = "W12";
        ruleMapper.saveHistoryConfig(UserInfoContext.get().getCompanyid(), en, alpha, window, source);
        return Result.success();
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
