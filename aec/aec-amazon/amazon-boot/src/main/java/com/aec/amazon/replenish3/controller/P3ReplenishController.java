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

    @ApiOperation("预警分布统计")
    @GetMapping("/count")
    public Result<List<Map<String, Object>>> count() {
        return Result.success(service.countByAlert());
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

    @ApiOperation("单 SKU 逐日模拟推演（不写库）")
    @GetMapping("/simulate")
    public Result<Map<String, Object>> simulate(
            @RequestParam String sku,
            @RequestParam(required = false) String marketplaceid,
            @RequestParam(required = false, defaultValue = "90") int simulationDays) {
        return Result.success(service.simulateOne(sku, marketplaceid, simulationDays));
    }
}
