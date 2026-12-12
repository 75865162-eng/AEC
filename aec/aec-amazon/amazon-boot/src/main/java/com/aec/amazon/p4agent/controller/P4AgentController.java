package com.aec.amazon.p4agent.controller;

import com.aec.amazon.p4agent.pojo.dto.ShadowDecision;
import com.aec.amazon.p4agent.pojo.entity.AgentDecisionRecord;
import com.aec.amazon.p4agent.service.IP4AgentService;
import com.aec.common.result.Result;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.List;
import java.util.Map;

/**
 * P4 Agent 影子决策接口（商品经营决策驾驶舱数据）。
 *
 * <p>安全底线：所有接口只产出 SHADOW 草稿与留痕，不写亚马逊、不下采购单、不改经营规则。
 * 全面启用须另行授权并通过影子运行门禁。</p>
 */
@Api(tags = "P4经营决策Agent(影子)")
@RestController
@RequestMapping("/api/v1/agent")
public class P4AgentController {

    @Resource
    private IP4AgentService service;

    @ApiOperation("单 SKU 影子决策（不写库）")
    @GetMapping("/decide")
    public Result<ShadowDecision> decide(@RequestParam String sku,
                                         @RequestParam(required = false) String marketplaceid,
                                         @RequestParam(required = false) String period) {
        return Result.success(service.decide(sku, marketplaceid, period));
    }

    @ApiOperation("每日影子决策编排（默认 dryRun 只算不写）")
    @PostMapping("/daily")
    public Result<Map<String, Object>> daily(
            @RequestParam(required = false, defaultValue = "true") boolean dryRun,
            @RequestParam(required = false) String period,
            @RequestParam(required = false, defaultValue = "200") Integer limit) {
        return Result.success(service.runDaily(dryRun, period, limit));
    }

    /**
     * P4 每日定时影子决策任务专用只读端点。
     *
     * <p>调度框架 SchedulerApiUtil 用 HTTP GET 调用 path（daily 本体是 POST，GET 会 405），
     * 故提供专用 GET 端点。强制 dryRun=true：只读真实数据、运行影子引擎、返回结果，
     * 不写决策库、不写亚马逊、不下采购单、不改经营规则（G-SHADOW / G-NO-FAKE）。
     * 与 D7 recalculate-shadow 端点同一模式，配合受控 migration 013 注册每日低峰任务。</p>
     */
    @ApiOperation("每日影子决策-定时任务专用只读端点（强制dryRun，GET供调度调用）")
    @GetMapping("/daily-shadow")
    public Result<Map<String, Object>> dailyShadow(
            @RequestParam(required = false) String period,
            @RequestParam(required = false, defaultValue = "200") Integer limit) {
        return Result.success(service.runDaily(true, period, limit));
    }

    @ApiOperation("查询决策记录")
    @GetMapping("/records")
    public Result<List<AgentDecisionRecord>> records(
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) String period,
            @RequestParam(required = false, defaultValue = "200") Integer limit) {
        return Result.success(service.queryRecords(state, priority, period, limit));
    }

    @ApiOperation("经营驾驶舱 KPI")
    @GetMapping("/kpi")
    public Result<Map<String, Object>> kpi(@RequestParam(required = false) String period) {
        return Result.success(service.kpi(period));
    }

    @ApiOperation("人工否决（只留痕不改规则）")
    @PostMapping("/reject")
    public Result<Map<String, Object>> reject(@RequestParam String decisionId,
                                              @RequestParam String reason) {
        return Result.success(service.reject(decisionId, reason));
    }

    @ApiOperation("效果学习（只出建议不改库）")
    @GetMapping("/learning")
    public Result<Map<String, Object>> learning(@RequestParam(required = false, defaultValue = "500") Integer limit) {
        return Result.success(service.learning(limit));
    }
}
