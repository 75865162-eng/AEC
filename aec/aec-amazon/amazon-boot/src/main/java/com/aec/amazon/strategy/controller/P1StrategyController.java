package com.aec.amazon.strategy.controller;

import com.aec.amazon.strategy.pojo.entity.ProductInventoryHealth;
import com.aec.amazon.strategy.pojo.entity.ProductStrategyTag;
import com.aec.amazon.strategy.service.IP1StrategyService;
import com.aec.common.result.Result;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.List;
import java.util.Map;

/**
 * P1 商品经营策略接口：库存健康 + 经营标签。
 */
@Api(tags = "商品经营策略P1")
@RestController
@RequestMapping("/api/v1/strategy")
@RequiredArgsConstructor
public class P1StrategyController {

    @Resource
    private IP1StrategyService p1StrategyService;

    @ApiOperation("查询库存健康度")
    @GetMapping("/health")
    public Result<List<ProductInventoryHealth>> health(
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer riskLevel,
            @RequestParam(required = false, defaultValue = "200") Integer limit) {
        return Result.success(p1StrategyService.queryHealth(sku, status, riskLevel, limit));
    }

    @ApiOperation("查询经营标签")
    @GetMapping("/tags")
    public Result<List<ProductStrategyTag>> tags(
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) String dimension,
            @RequestParam(required = false, defaultValue = "500") Integer limit) {
        return Result.success(p1StrategyService.queryTags(sku, dimension, limit));
    }

    @ApiOperation("从补货结果重算库存健康+标签（默认dryRun只算不写）")
    @PostMapping("/recalculate")
    public Result<Map<String, Object>> recalculate(
            @RequestParam(required = false, defaultValue = "true") boolean dryRun) {
        return Result.success(p1StrategyService.recalculate(dryRun));
    }
}
