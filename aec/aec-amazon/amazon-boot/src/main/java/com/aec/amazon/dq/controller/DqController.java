package com.aec.amazon.dq.controller;

import com.aec.amazon.dq.pojo.entity.DqIssue;
import com.aec.amazon.dq.pojo.entity.DqRule;
import com.aec.amazon.dq.service.IDqService;
import com.aec.amazon.dq.service.DqRepairService;
import com.aec.common.result.Result;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 全站数据质量与状态监测中心（Data Health Center）接口。
 * 第一阶段：只读扫描 + 问题工作台；状态流转仅改问题自身状态，不改任何业务数据。
 */
@Api(tags = "数据质量与状态监测中心")
@RestController
@RequestMapping("/api/v1/dq")
public class DqController {

    @Resource
    private IDqService dqService;
    @Resource
    private DqRepairService dqRepairService;
    @Resource
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @ApiOperation("全站健康总览")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        return Result.success(dqService.overview());
    }

    @ApiOperation("问题工作台（多条件筛选）")
    @GetMapping("/issues")
    public Result<List<DqIssue>> issues(
            @RequestParam(required = false) String sellerAccountId,
            @RequestParam(required = false) String marketplace,
            @RequestParam(required = false) String domainCode,
            @RequestParam(required = false) String issueType,
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) String issueStatus,
            @RequestParam(required = false) String assignedUserId,
            @RequestParam(required = false) String asin,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String timeFrom,
            @RequestParam(required = false) String timeTo,
            @RequestParam(required = false, defaultValue = "500") Integer limit) {
        Map<String, Object> q = new HashMap<>();
        q.put("sellerAccountId", sellerAccountId);
        q.put("marketplace", marketplace);
        q.put("domainCode", domainCode);
        q.put("issueType", issueType);
        q.put("severity", severity);
        q.put("issueStatus", issueStatus);
        q.put("assignedUserId", assignedUserId);
        q.put("asin", asin);
        q.put("keyword", keyword);
        q.put("timeFrom", timeFrom);
        q.put("timeTo", timeTo);
        q.put("limit", limit);
        return Result.success(dqService.queryIssues(q));
    }

    @ApiOperation("问题工作台-服务端分页（返回 total + rows，与 total 同筛选口径）")
    @GetMapping("/issues/page")
    public Result<Map<String, Object>> issuesPage(
            @RequestParam(required = false) String sellerAccountId,
            @RequestParam(required = false) String marketplace,
            @RequestParam(required = false) String domainCode,
            @RequestParam(required = false) String issueType,
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) String issueStatus,
            @RequestParam(required = false) String assignedUserId,
            @RequestParam(required = false) String ruleCode,
            @RequestParam(required = false) String asin,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String timeFrom,
            @RequestParam(required = false) String timeTo,
            @RequestParam(required = false, defaultValue = "1") Integer page,
            @RequestParam(required = false, defaultValue = "100") Integer pageSize) {
        Map<String, Object> q = new HashMap<>();
        q.put("sellerAccountId", sellerAccountId);
        q.put("marketplace", marketplace);
        q.put("domainCode", domainCode);
        q.put("issueType", issueType);
        q.put("severity", severity);
        q.put("issueStatus", issueStatus);
        q.put("assignedUserId", assignedUserId);
        q.put("ruleCode", ruleCode);
        q.put("asin", asin);
        q.put("keyword", keyword);
        q.put("timeFrom", timeFrom);
        q.put("timeTo", timeTo);
        q.put("page", page);
        q.put("pageSize", pageSize);
        return Result.success(dqService.queryIssuesPage(q));
    }

    @ApiOperation("问题证据明细（可追溯到源头）")
    @GetMapping("/issues/{issueKey}/evidence")
    public Result<List<Map<String, Object>>> evidence(@PathVariable String issueKey) {
        return Result.success(dqService.queryEvidence(issueKey));
    }

    @ApiOperation("检测规则清单")
    @GetMapping("/rules")
    public Result<List<DqRule>> rules(
            @RequestParam(required = false) String domainCode,
            @RequestParam(required = false) Integer enabled) {
        return Result.success(dqService.queryRules(domainCode, enabled));
    }

    @ApiOperation("触发检测（人工/定时；只读扫描）")
    @GetMapping("/scan")
    public Result<Map<String, Object>> scan(
            @RequestParam(required = false, defaultValue = "MANUAL") String scanType,
            @RequestParam(required = false) String ruleCode) {
        return Result.success(dqService.runScan(scanType, ruleCode));
    }

    /**
     * P0-7a 定时全量扫描专用只读端点（供 Quartz 调度 GET 调用）。
     * 强制 scanType=TIMER、全规则、不传 ruleCode，避免定时任务漏扫；扫描只读不改业务数据。
     */
    @ApiOperation("定时全量扫描-调度专用只读端点")
    @GetMapping("/scan-scheduled")
    public Result<Map<String, Object>> scanScheduled() {
        return Result.success(dqService.runScan("TIMER", null));
    }

    @ApiOperation("公式与指标字典")
    @GetMapping("/formulas")
    public Result<List<Map<String, Object>>> formulas(@RequestParam(required = false) String domainCode) {
        return Result.success(dqService.queryFormulas(domainCode));
    }

    @ApiOperation("API到数据库链路监测")
    @GetMapping("/sync-chain")
    public Result<List<Map<String, Object>>> syncChain(
            @RequestParam(required = false) String taskName,
            @RequestParam(required = false, defaultValue = "100") Integer limit) {
        return Result.success(dqService.querySyncChain(taskName, limit));
    }

    @ApiOperation("P0-7b 从真实报表请求记录派生链路快照（分段计数不可确认保持NULL）")
    @PostMapping("/sync-chain/refresh")
    public Result<Map<String, Object>> refreshSyncChain(
            @RequestParam(required = false, defaultValue = "500") Integer limit) {
        return doRefreshSyncChain(limit);
    }

    /**
     * Phase0：定时任务专用 GET 端点。调度器 SchedulerApiUtil 只发 GET，
     * 原任务指向 POST /sync-chain/refresh 每日必然 405（链路快照停更 12-13）。
     */
    @ApiOperation("定时链路快照派生-调度专用只读端点(GET)")
    @GetMapping("/sync-chain/refresh-scheduled")
    public Result<Map<String, Object>> refreshSyncChainScheduled() {
        return doRefreshSyncChain(500);
    }

    private Result<Map<String, Object>> doRefreshSyncChain(Integer limit) {
        int n = dqService.refreshSyncChain(limit);
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("refreshed", n);
        out.put("note", "来自 t_report_requestrecord 真实字段；无分段计数则保持NULL，不反推、不补0");
        return Result.success(out);
    }

    @ApiOperation("Phase0 看门狗：扫描停更>26h 生成SCAN_STALE P0问题，恢复自动闭环")
    @GetMapping("/watchdog")
    public Result<Map<String, Object>> watchdog() {
        return Result.success(dqService.runWatchdog());
    }

    @ApiOperation("问题状态流转（修复任务；仅改问题状态，不改业务数据）")
    @PostMapping("/issues/{issueKey}/status")
    public Result<Integer> updateStatus(
            @PathVariable String issueKey,
            @RequestParam String status,
            @RequestParam(required = false) String assignedUserId) {
        return Result.success(dqService.updateIssueStatus(issueKey, status, assignedUserId));
    }

    @ApiOperation("补录能力：某规则码是否支持首页补录、可补字段、目标表")
    @GetMapping("/repair-capability")
    public Result<Map<String, Object>> repairCapability(@RequestParam String ruleCode) {
        return Result.success(dqRepairService.repairCapability(ruleCode));
    }

    @ApiOperation("补录预检：按问题定位真实记录，带出已有字段并标注真正缺失项（只读）")
    @GetMapping("/repair-preview")
    public Result<Map<String, Object>> repairPreview(@RequestParam String issueKey) {
        return Result.success(dqRepairService.repairPreview(issueKey));
    }

    /**
     * 首页补录闭环：按 issueKey 定位真实问题对象，把值补录到真实源表，写审计留痕。
     * 前端不能伪造对象/租户/站点；操作人记录留痕。未知规则或无源表定位一律拒绝。
     */
    @ApiOperation("首页补录缺失内容（写真实源表 + 审计留痕）")
    @PostMapping("/repair")
    public Result<Map<String, Object>> repair(
            @RequestParam String issueKey,
            @RequestBody(required = false) Map<String, Object> values,
            @RequestParam(required = false) String operator) {
        // 操作人优先取网关签名校验后的登录态（X-USERINFO → UserInfoContext），前端参数仅在无登录态时兜底，
        // 防止前端伪造审计留痕人。
        String loginOp = currentOperator();
        String op = (loginOp != null && !loginOp.isEmpty()) ? loginOp : operator;
        return Result.success(dqRepairService.repair(issueKey, values, op));
    }

    private String currentOperator() {
        try {
            com.aec.common.user.UserInfo u = com.aec.common.user.UserInfoContext.get();
            if (u != null) {
                if (u.getUserinfo() != null) {
                    Object n = u.getUserinfo().get("name");
                    if (n != null && !String.valueOf(n).trim().isEmpty()) return String.valueOf(n).trim();
                }
                if (u.getAccount() != null && !u.getAccount().trim().isEmpty()) return u.getAccount().trim();
                if (u.getId() != null && !u.getId().trim().isEmpty()) return u.getId().trim();
            }
        } catch (Exception ignore) {
            // 取不到登录态不阻断补录
        }
        return null;
    }

    @ApiOperation("补录审计留痕（按问题）")
    @GetMapping("/repair-log")
    public Result<List<Map<String, Object>>> repairLog(@RequestParam String issueKey) {
        return Result.success(jdbcTemplate.queryForList(
                "SELECT * FROM db_amazon.t_dq_repair_log WHERE issue_key=? ORDER BY created_at DESC, id DESC", issueKey));
    }
}
