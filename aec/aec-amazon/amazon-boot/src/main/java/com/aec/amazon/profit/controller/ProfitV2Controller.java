package com.aec.amazon.profit.controller;

import com.aec.amazon.profit.pojo.entity.ProfitResultV2;
import com.aec.amazon.profit.service.IProfitV2Service;
import com.aec.common.result.Result;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.List;
import java.util.Map;

/**
 * 统一利润引擎 v2 接口（P0）。
 *
 * <p>查询走 t_profit_result_v2（同源展示）；重算从源表取数并调用唯一引擎 UniformProfitEngine。
 * 重算默认 dryRun=true 只算不写，写库须显式传 dryRun=false（运维动作，谨慎）。</p>
 */
@Api(tags = "统一利润引擎v2")
@RestController
@RequestMapping("/api/v1/profit/v2")
@RequiredArgsConstructor
public class ProfitV2Controller {

    @Resource
    private IProfitV2Service profitV2Service;

    @ApiOperation("查询统一利润结果v2（默认排除已判假的 backfill 版本）")
    @GetMapping("/query")
    public Result<List<ProfitResultV2>> query(
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) String marketplace,
            @RequestParam(required = false) String periodStart,
            @RequestParam(required = false) String periodEnd,
            @RequestParam(required = false) String calcVersion,
            @RequestParam(required = false, defaultValue = "200") Integer limit) {
        return Result.success(profitV2Service.query(sku, marketplace, periodStart, periodEnd, calcVersion, limit));
    }

    @ApiOperation("从源表重算并写入v2（默认dryRun只算不写）")
    @PostMapping("/recalculate")
    public Result<Map<String, Object>> recalculate(
            @RequestParam(required = false, defaultValue = "true") boolean dryRun,
            @RequestParam(required = false) String calcVersion) {
        return Result.success(profitV2Service.recalculate(dryRun, calcVersion));
    }

    @ApiOperation("合计毛利率（D2+D3，按站点+币种加权，剔除NEEDS_DATA，默认权威版本）")
    @GetMapping("/aggregate-margin")
    public Result<List<Map<String, Object>>> aggregateMargin(
            @RequestParam(required = false) String calcVersion) {
        return Result.success(profitV2Service.aggregateMargin(calcVersion));
    }
}
