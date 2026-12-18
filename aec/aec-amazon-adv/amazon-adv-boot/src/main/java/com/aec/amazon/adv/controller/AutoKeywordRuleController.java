package com.aec.amazon.adv.controller;

import java.util.List;
import java.util.Map;

import jakarta.annotation.Resource;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.aec.amazon.adv.batch.pojo.AutoKeywordRule;
import com.aec.amazon.adv.batch.service.IAutoKeywordService;
import com.aec.common.result.Result;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;

/**
 * 自动加词（搜索词转精准加投）规则配置与执行 API。
 * 路由前缀 /api/v1/autoKeyword，网关加 /amazonadv。
 */
@RestController
@RequestMapping("/api/v1/autoKeyword")
public class AutoKeywordRuleController {

    @Resource private IAutoKeywordService service;

    private UserInfo currentUser() {
        return UserInfoContext.get();
    }

    // ---------- 规则 CRUD ----------
    @GetMapping("/list")
    public Result<List<AutoKeywordRule>> list(@RequestParam(required = false) String profileid,
                                              @RequestParam(required = false) String ruleState) {
        return Result.success(service.listRules(profileid, ruleState));
    }

    @GetMapping("/get")
    public Result<AutoKeywordRule> get(@RequestParam Long id) {
        return Result.success(service.getRule(id));
    }

    @PostMapping("/save")
    public Result<AutoKeywordRule> save(@RequestBody AutoKeywordRule rule) {
        return Result.success(service.saveRule(rule, currentUser()));
    }

    @PostMapping("/delete")
    public Result<?> delete(@RequestParam Long id) {
        service.deleteRule(id);
        return Result.success();
    }

    // ---------- 执行 ----------
    /** 手动执行单条规则（保留原有批量扫描入口） */
    @PostMapping("/execute")
    public Result<Map<String, Object>> execute(@RequestParam Long ruleId) {
        return Result.success(service.executeRule(ruleId, currentUser()));
    }

    /** 只读扫描：生成候选清单，不写亚马逊 */
    @PostMapping("/preview")
    public Result<Map<String, Object>> preview(@RequestParam Long ruleId) {
        return Result.success(service.previewRule(ruleId, currentUser()));
    }

    /** 手动执行候选清单中选中的词 */
    @SuppressWarnings("unchecked")
    @PostMapping("/executeCandidates")
    public Result<Map<String, Object>> executeCandidates(@RequestBody Map<String, Object> body) {
        Object rid = body == null ? null : body.get("ruleId");
        Long ruleId = rid instanceof Number ? ((Number) rid).longValue()
                : (rid == null ? null : Long.valueOf(String.valueOf(rid)));
        Object keysObj = body == null ? null : body.get("candidateKeys");
        List<String> keys = keysObj instanceof List ? (List<String>) keysObj : new java.util.ArrayList<String>();
        return Result.success(service.executeCandidates(ruleId, keys, currentUser()));
    }

    /** 手动再次执行选中的失败日志（失败告警/执行日志里勾选后调用） */
    @PostMapping("/retryFailed")
    public Result<Map<String, Object>> retryFailed(@RequestBody Map<String, Object> body) {
        Object idsObj = body == null ? null : body.get("logIds");
        List<Long> ids = new java.util.ArrayList<Long>();
        if (idsObj instanceof List) {
            for (Object o : (List<?>) idsObj) {
                if (o == null) continue;
                try {
                    ids.add(o instanceof Number ? ((Number) o).longValue() : Long.valueOf(String.valueOf(o)));
                } catch (Exception ignore) {}
            }
        }
        return Result.success(service.retryFailed(ids, currentUser()));
    }

    /** 定时总入口：Quartz jobPath 指向此接口，无登录态；service 内部用系统身份 */
    @GetMapping("/executeAll")
    public Result<Map<String, Object>> executeAll() {
        return Result.success(service.executeAll());
    }

    // ---------- 日志 ----------
    @GetMapping("/logs")
    public Result<List<Map<String, Object>>> logs(@RequestParam(required = false) Long ruleId,
                                                  @RequestParam(required = false) String profileid,
                                                  @RequestParam(required = false) String action,
                                                  @RequestParam(required = false) Integer limit) {
        return Result.success(service.queryLogs(ruleId, profileid, action, limit));
    }
}
