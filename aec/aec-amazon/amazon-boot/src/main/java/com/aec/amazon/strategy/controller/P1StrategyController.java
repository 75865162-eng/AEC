package com.aec.amazon.strategy.controller;

import com.aec.amazon.strategy.pojo.entity.ProductInventoryHealth;
import com.aec.amazon.strategy.pojo.entity.ProductStrategyTag;
import com.aec.amazon.strategy.pojo.entity.ProductDemandForecast;
import com.aec.amazon.strategy.pojo.entity.ProductSeasonalityWeights;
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
            @RequestParam(required = false) String marketplaceid,
            @RequestParam(required = false, defaultValue = "200") Integer limit) {
        return Result.success(p1StrategyService.queryHealth(sku, status, riskLevel, marketplaceid, limit));
    }

    @ApiOperation("查询经营标签")
    @GetMapping("/tags")
    public Result<List<ProductStrategyTag>> tags(
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) String asin,
            @RequestParam(required = false) String marketplaceid,
            @RequestParam(required = false) String dimension,
            @RequestParam(required = false, defaultValue = "500") Integer limit) {
        return Result.success(p1StrategyService.queryTags(sku, asin, marketplaceid, dimension, limit));
    }

    @ApiOperation("人工保存经营标签（A/B/C/F，落库并锁定防重算覆盖，写变化历史）")
    @PostMapping("/tag/save")
    public Result<Map<String, Object>> saveTag(@RequestBody ProductStrategyTag tag,
            @RequestParam(required = false) Long operator) {
        return Result.success(p1StrategyService.saveManualTag(tag, operator));
    }

    @ApiOperation("批量导入经营标签（逐行校验/幂等/锁定/写历史，单行失败不影响其它行，最多5000行）")
    @PostMapping("/tag/batch-import")
    public Result<Map<String, Object>> batchImportTags(@RequestBody List<ProductStrategyTag> rows,
            @RequestParam(required = false) Long operator) {
        return Result.success(p1StrategyService.batchImportTags(rows, operator));
    }

    @ApiOperation("查询经营主档（经营目标/负责人/最低利润）")
    @GetMapping("/profiles")
    public Result<List<Map<String, Object>>> profiles(
            @RequestParam(required = false) String sku,
            @RequestParam(required = false, defaultValue = "500") Integer limit) {
        return Result.success(p1StrategyService.queryProfiles(sku, limit));
    }

    @ApiOperation("保存经营主档（幂等，只更新非NULL字段）")
    @PostMapping("/profile/save")
    public Result<Map<String, Object>> saveProfile(@RequestBody Map<String, Object> profile) {
        return Result.success(p1StrategyService.saveProfile(profile));
    }

    @ApiOperation("从补货结果重算库存健康+标签（默认dryRun只算不写）")
    @PostMapping("/recalculate")
    public Result<Map<String, Object>> recalculate(
            @RequestParam(required = false, defaultValue = "true") boolean dryRun) {
        return Result.success(p1StrategyService.recalculate(dryRun));
    }

    @ApiOperation("定时重算库存健康+标签（GET，强制写库，供Quartz调度）")
    @GetMapping("/recalculate-scheduled")
    public Result<Map<String, Object>> recalculateScheduled() {
        return Result.success(p1StrategyService.recalculate(false));
    }

    @ApiOperation("查询需求预测")
    @GetMapping("/forecasts")
    public Result<List<ProductDemandForecast>> forecasts(
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) String confidence,
            @RequestParam(required = false) String marketplaceid,
            @RequestParam(required = false, defaultValue = "200") Integer limit) {
        return Result.success(p1StrategyService.queryForecasts(sku, confidence, marketplaceid, limit));
    }

    @ApiOperation("重算需求预测（默认dryRun只算不写；唯一口径 P0加权日均×30×权重比R）")
    @PostMapping("/forecast/recalculate")
    public Result<Map<String, Object>> recalcForecast(
            @RequestParam(required = false, defaultValue = "0") int targetMonth,
            @RequestParam(required = false, defaultValue = "true") boolean dryRun) {
        return Result.success(p1StrategyService.recalculateForecast(targetMonth, dryRun));
    }

    /**
     * 定时调度专用端点：调度框架 SchedulerApiUtil 统一用 HTTP GET 调用任务 path，
     * 而运维写库入口 /forecast/recalculate 是 POST（GET 会 405）。单独提供 GET 端点，
     * 强制 dryRun=false（不接受调用方覆盖），每天在补货主表重算之后重算需求预测表
     * product_demand_forecasts，使诊断弹窗读到的 sales_today / 权重随当日实时数据滚动更新。
     * targetMonth=0 表示取当前自然月。
     */
    @ApiOperation("定时重算需求预测（GET，强制写库，供Quartz调度）")
    @GetMapping("/forecast/recalculate-scheduled")
    public Result<Map<String, Object>> recalcForecastScheduled() {
        return Result.success(p1StrategyService.recalculateForecast(0, false));
    }

    @ApiOperation("查询季节权重")
    @GetMapping("/weights")
    public Result<List<ProductSeasonalityWeights>> weights() {
        return Result.success(p1StrategyService.queryWeights());
    }

    @ApiOperation("查询单个商品季节权重")
    @GetMapping("/weight")
    public Result<ProductSeasonalityWeights> weight(@RequestParam String sku,
            @RequestParam(required = false) String marketplaceid) {
        return Result.success(p1StrategyService.getWeight(sku, marketplaceid));
    }

    @ApiOperation("保存季节权重（10~100，变更留版本不自动动作）")
    @PostMapping("/weight/save")
    public Result<Map<String, Object>> saveWeight(@RequestBody ProductSeasonalityWeights w) {
        return Result.success(p1StrategyService.saveWeight(w));
    }

    @ApiOperation("批量导入淡旺季权重（AI提案/Excel/JSON统一入口；逐行校验/幂等/写历史；MANUAL锁定行默认不覆盖；最多5000行）")
    @PostMapping("/weight/batch-import")
    public Result<Map<String, Object>> batchImportWeights(@RequestBody List<ProductSeasonalityWeights> rows,
            @RequestParam(required = false) Long operator,
            @RequestParam(required = false, defaultValue = "true") boolean skipLocked) {
        return Result.success(p1StrategyService.batchImportWeights(rows, operator, skipLocked));
    }

    @ApiOperation("查询淡旺季权重变化历史（审计/回滚依据，按时间倒序）")
    @GetMapping("/weight/history")
    public Result<List<Map<String, Object>>> weightHistory(
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) String marketplaceid,
            @RequestParam(required = false, defaultValue = "50") Integer limit) {
        return Result.success(p1StrategyService.queryWeightHistory(sku, marketplaceid, limit));
    }

    @ApiOperation("回滚淡旺季权重到指定历史记录的旧值（形成新审计链）")
    @PostMapping("/weight/restore")
    public Result<Map<String, Object>> restoreWeight(@RequestParam Long historyId) {
        return Result.success(p1StrategyService.restoreWeightFromHistory(historyId));
    }

    @ApiOperation("全站复用：按 SKU 批量取产品图片可访问 URL（SKU 左侧图片默认规则）")
    @GetMapping("/product-images")
    public Result<Map<String, String>> productImages(@RequestParam List<String> skus) {
        return Result.success(p1StrategyService.queryProductImageUrls(skus));
    }

    @ApiOperation("产品导入导出合并用：按 SKU 列表批量取淡旺季权重与五维经营标签（erp 导出 Excel 一次建索引）")
    @PostMapping("/batch-query")
    public Result<Map<String, Object>> batchQueryForExport(@RequestBody List<String> skus) {
        return Result.success(p1StrategyService.batchQueryForExport(skus));
    }
}
