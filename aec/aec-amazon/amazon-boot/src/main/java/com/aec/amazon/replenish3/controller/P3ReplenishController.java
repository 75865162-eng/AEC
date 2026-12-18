package com.aec.amazon.replenish3.controller;

import com.aec.amazon.replenish3.pojo.entity.ProductReplenishScenario;
import com.aec.amazon.replenish3.service.IP3ReplenishService;
import com.aec.common.result.Result;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * P3 智能补货与预测联动接口。
 * 只产出补货建议草稿与模拟，不自动下采购单（保留人工确认）。
 */
@Api(tags = "智能补货P3")
@RestController
@RequestMapping("/api/v1/replenish3")
public class P3ReplenishController {

    @Resource
    private IP3ReplenishService service;

    @ApiOperation("查询三场景补货结果")
    @GetMapping("/scenarios")
    public Result<List<ProductReplenishScenario>> scenarios(
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) String scenario,
            @RequestParam(required = false) String alertType,
            @RequestParam(required = false, defaultValue = "200") Integer limit) {
        return Result.success(service.queryScenarios(sku, scenario, alertType, limit));
    }

    @ApiOperation("预警分布统计（默认按基准场景 BASE 统计，避免三场景重复计数）")
    @GetMapping("/count")
    public Result<List<Map<String, Object>>> count(
            @RequestParam(required = false, defaultValue = "BASE") String scenario) {
        return Result.success(service.countByAlert(scenario));
    }

    @ApiOperation("重算三场景（默认 dryRun 只算不写）")
    @PostMapping("/recalculate")
    public Result<Map<String, Object>> recalculate(
            @RequestParam(required = false, defaultValue = "true") boolean dryRun,
            @RequestParam(required = false, defaultValue = "90") int simulationDays,
            @RequestParam(required = false) String targetMonths) {
        BigDecimal tm = null;
        if (targetMonths != null && !targetMonths.isEmpty()) {
            try { tm = new BigDecimal(targetMonths); } catch (Exception ignore) {}
        }
        return Result.success(service.recalculate(dryRun, simulationDays, tm));
    }

    /**
     * 定时调度专用端点：调度框架 SchedulerApiUtil 统一用 HTTP GET 调用任务 path，
     * 而页面写库入口 /recalculate 是 POST（GET 会 405）。单独提供 GET 端点，
     * 强制 dryRun=false（不接受调用方覆盖），每日在补货主表(P0 8:10)与需求预测(P1 8:25)
     * 重算之后重算三场景结果表 product_replenish_scenarios，避免页面读到隔日/手工触发的旧数据。
     */
    @ApiOperation("定时重算三场景（GET，强制写库，供Quartz调度）")
    @GetMapping("/recalculate-scheduled")
    public Result<Map<String, Object>> recalculateScheduled() {
        return Result.success(service.recalculate(false, 90, null));
    }

    @ApiOperation("单 SKU 逐日模拟推演（不写库）")
    @GetMapping("/simulate")
    public Result<Map<String, Object>> simulate(
            @RequestParam String sku,
            @RequestParam(required = false) String marketplaceid,
            @RequestParam(required = false, defaultValue = "90") int simulationDays) {
        return Result.success(service.simulateOne(sku, marketplaceid, simulationDays));
    }
}
