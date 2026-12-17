package com.aec.amazon.profit.fact;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.aec.common.result.Result;

import lombok.RequiredArgsConstructor;

/**
 * 销售利润手册口径事实层接口：重建（回填/日更）、对账 12 条、店铺级 G3 汇总。
 */
@RestController
@RequestMapping("/api/v1/profit/fact")
@RequiredArgsConstructor
public class ProfitFactController {

    private final ProfitFactService profitFactService;

    /** 运维/回填：全量重建（默认 2025-11-01 ~ 今天）。 */
    @PostMapping("/rebuild")
    public Result<Map<String, Object>> rebuild(@RequestParam(required = false) String begin,
                                               @RequestParam(required = false) String end) {
        return Result.success(profitFactService.rebuild(begin, end));
    }

    /** 调度专用 GET（t_sys_quartz_task 用 HTTP GET 调用）：默认全量重建，幂等。 */
    @GetMapping("/rebuild-scheduled")
    public Result<Map<String, Object>> rebuildScheduled() {
        return Result.success(profitFactService.rebuild(null, LocalDate.now().toString()));
    }

    /** 对账 12 条结果（读取最近一次 runRecon 落库结果）。 */
    @GetMapping("/recon")
    public Result<List<Map<String, Object>>> recon(@RequestParam String begin, @RequestParam String end) {
        List<Map<String, Object>> rows = profitFactService.queryRecon(begin, end);
        if (rows.isEmpty()) rows = profitFactService.runRecon(begin, end);
        return Result.success(rows);
    }

    /** 主动跑一次对账并落库。 */
    @PostMapping("/recon/run")
    public Result<List<Map<String, Object>>> runRecon(@RequestParam String begin, @RequestParam String end) {
        return Result.success(profitFactService.runRecon(begin, end));
    }

    /** 店铺级（G3：月租、服务费、未归因广告费等）汇总。 */
    @GetMapping("/shop")
    public Result<List<Map<String, Object>>> shop(@RequestParam String begin, @RequestParam String end) {
        return Result.success(profitFactService.shopSummary(begin, end));
    }
}
