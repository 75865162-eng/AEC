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

    /**
     * D7 影子定时任务专用端点：调度框架 SchedulerApiUtil 统一用 HTTP GET 调用任务 path，
     * 而运维写库入口 recalculate 是 POST；为避免 GET 调用命中 405、也杜绝 GET 触发写库，
     * 单独提供只读 GET 端点：强制 dryRun=true（不接受调用方覆盖），仅跑影子重算、不写业务库。
     * 冻结口径 D7：影子模式只读取真实数据、记录结果与差异，不修改业务数据、不自动决策。
     */
    @ApiOperation("D7影子重算（强制dryRun只读，供调度框架GET调用，不写业务库）")
    @GetMapping("/recalculate-shadow")
    public Result<Map<String, Object>> recalculateShadow(
            @RequestParam(required = false) String calcVersion) {
        return Result.success(profitV2Service.recalculate(true, calcVersion));
    }

    @ApiOperation("定时重算统一利润v2（GET，强制写权威版本，供Quartz调度）")
    @GetMapping("/recalculate-scheduled")
    public Result<Map<String, Object>> recalculateScheduled() {
        // 强制写权威版本(v2.0.0-p0-needsdata)，与前端默认查询口径一致，原地 upsert 不产生重复版本行
        return Result.success(profitV2Service.recalculate(false, com.aec.amazon.profit.engine.UniformProfitEngine.CALC_VERSION));
    }

    @ApiOperation("合计毛利率（D2+D3，按站点+币种加权，剔除NEEDS_DATA，默认权威版本）")
    @GetMapping("/aggregate-margin")
    public Result<List<Map<String, Object>>> aggregateMargin(
            @RequestParam(required = false) String calcVersion) {
        return Result.success(profitV2Service.aggregateMargin(calcVersion));
    }
}
