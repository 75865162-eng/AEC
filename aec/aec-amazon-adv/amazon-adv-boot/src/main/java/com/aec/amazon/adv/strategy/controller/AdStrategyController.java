package com.aec.amazon.adv.strategy.controller;

import com.aec.amazon.adv.strategy.pojo.dto.StrategyDecision;
import com.aec.amazon.adv.strategy.pojo.dto.StrategyInput;
import com.aec.amazon.adv.strategy.service.AdStrategyDecisionService;
import com.aec.amazon.adv.strategy.service.StrategyDataService;
import com.aec.common.result.Result;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * P2 AI 广告策略接口：四维策略矩阵 + 四层决策 + 三态 Draft。
 * 决策只产出草稿，绝不直接写亚马逊；confirm 走既有批量中心人工闭环。
 */
@Api(tags = "AI广告策略P2")
@RestController
@RequestMapping("/api/v1/strategy")
@RequiredArgsConstructor
public class AdStrategyController {

    @Resource
    private AdStrategyDecisionService decisionService;
    @Resource
    private StrategyDataService dataService;

    @ApiOperation("单条经营决策（接收P1标签+广告漏斗）")
    @PostMapping("/decide")
    public Result<StrategyDecision> decide(@RequestBody StrategyInput input) {
        return Result.success(decisionService.decide(input));
    }

    @ApiOperation("批量决策")
    @PostMapping("/decide/batch")
    public Result<List<StrategyDecision>> decideBatch(@RequestBody List<StrategyInput> inputs) {
        List<StrategyDecision> out = new ArrayList<>();
        if (inputs != null) {
            for (StrategyInput in : inputs) out.add(decisionService.decide(in));
        }
        return Result.success(out);
    }

    @ApiOperation("从真实广告漏斗数据加载并决策（已串接P1真实标签/库存/预测）")
    @GetMapping("/decide/funnel")
    public Result<Map<String, Object>> decideFromFunnel(
            @RequestParam(required = false, defaultValue = "50") int limit) {
        List<StrategyInput> inputs = dataService.loadAdFunnel(limit);
        List<StrategyDecision> decisions = new ArrayList<>();
        for (StrategyInput in : inputs) decisions.add(decisionService.decide(in));
        // 汇总三态
        Map<String, Integer> stateCount = new LinkedHashMap<>();
        for (StrategyDecision d : decisions) {
            stateCount.merge(d.getDecisionState(), 1, Integer::sum);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", decisions.size());
        result.put("stateCount", stateCount);
        result.put("decisions", decisions);
        result.put("note", "已串接P1真实标签(A/B/C/D/F)+库存健康+需求预测；缺标签如实BLOCKED不臆造；本接口不写亚马逊");
        return Result.success(result);
    }
}
