package com.aec.amazon.adv.batch.service.impl;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import com.aec.amazon.adv.batch.dao.AdvBatchExecutionDetailMapper;
import com.aec.amazon.adv.batch.dao.AdvBatchExecutionMapper;
import com.aec.amazon.adv.batch.dao.AdvBatchItemMapper;
import com.aec.amazon.adv.batch.dao.AdvBatchTaskMapper;
import com.aec.amazon.adv.batch.dto.ApiResult;
import com.aec.amazon.adv.batch.dto.BatchConstants;
import com.aec.amazon.adv.batch.pojo.AdvBatchExecution;
import com.aec.amazon.adv.batch.pojo.AdvBatchExecutionDetail;
import com.aec.amazon.adv.batch.pojo.AdvBatchItem;
import com.aec.amazon.adv.batch.pojo.AdvBatchTask;
import com.aec.amazon.adv.batch.service.IAdChangeAuditService;
import com.aec.amazon.adv.batch.service.IAdChangeExecutionService;
import com.aec.amazon.adv.batch.service.IAmazonAdsApiAdapter;
import com.aec.amazon.adv.common.pojo.BaseException;

import jakarta.annotation.Resource;
import tk.mybatis.mapper.entity.Example;

/**
 * 执行引擎（第一期SP）：
 * - 幂等：不可重复batchNo + 任务状态抢占(PREVIEW→RUNNING) + 只执行selected且校验通过项；
 * - 并发控制：任务级内存锁（防同任务并发执行）；
 * - 授权复核 + 关键对象当前状态复核（执行前重读）；
 * - 限流：每批间隔；令牌过期/超时：重试前查询实际状态；
 * - 部分成功：逐条解析响应，成功记录不被重试覆盖；
 * - 失败重试：有限次数+退避。
 */
@Service
public class AdChangeExecutionServiceImpl implements IAdChangeExecutionService {

    @Resource private AdvBatchTaskMapper taskMapper;
    @Resource private AdvBatchItemMapper itemMapper;
    @Resource private AdvBatchExecutionMapper execMapper;
    @Resource private AdvBatchExecutionDetailMapper detailMapper;
    @Resource private IAmazonAdsApiAdapter apiAdapter;
    @Resource private IAdChangeAuditService auditService;

    /** 任务级内存锁，防同一任务并发执行 */
    private static final ConcurrentHashMap<BigInteger, Object> LOCKS = new ConcurrentHashMap<BigInteger, Object>();
    /** 每批之间的限流间隔（毫秒） */
    private static final long RATE_LIMIT_MS = 250L;
    /** 失败重试次数 */
    private static final int MAX_RETRY = 2;
    /** 分批大小 */
    private static final int BATCH_SIZE = 50;

    @Override
    public Map<String, Object> execute(BigInteger taskId, String user) {
        Object lock = LOCKS.putIfAbsent(taskId, new Object());
        if (lock == null) lock = LOCKS.get(taskId);
        synchronized (lock) {
            try {
                return doExecute(taskId, user);
            } finally {
                // 保留锁对象避免锁重建导致并发穿透；任务生命周期内复用
            }
        }
    }

    private Map<String, Object> doExecute(BigInteger taskId, String user) {
        AdvBatchTask task = taskMapper.selectByPrimaryKey(taskId);
        if (task == null) throw new BaseException("任务不存在");
        // 幂等/状态抢占：仅PREVIEW或PARTIAL可进入执行
        if (!BatchConstants.TASK_PREVIEW.equals(task.getTaskStatus())
                && !BatchConstants.TASK_PARTIAL.equals(task.getTaskStatus())) {
            throw new BaseException("任务当前状态不允许执行：" + task.getTaskStatus());
        }
        // 取已勾选、校验通过、匹配成功、尚未成功执行的目标项
        Example ie = new Example(AdvBatchItem.class);
        ie.createCriteria().andEqualTo("taskId", taskId)
                .andEqualTo("selected", 1)
                .andEqualTo("validStatus", BatchConstants.VALID)
                .andEqualTo("matchStatus", BatchConstants.MATCHED)
                .andNotEqualTo("execStatus", BatchConstants.EXEC_SUCCESS);
        ie.setOrderByClause("id asc");
        List<AdvBatchItem> targets = itemMapper.selectByExample(ie);
        if (targets.isEmpty()) throw new BaseException("没有可执行的修改项");

        // 账户来源：优先用每行明细自身的 profileid，任务级 profileid 仅作明细缺失时的兜底。
        // 修复：任务级账户为空不再拦截——Draft 每行自带账户，混账户任务必须逐行按各自账户执行，避免串账户。
        BigInteger taskProfileId = task.getProfileid();
        for (AdvBatchItem it : targets) {
            BigInteger pid = it.getProfileid() != null ? it.getProfileid() : taskProfileId;
            if (pid == null) throw new BaseException("第" + it.getRowNo() + "行未指定广告账户");
            // 执行前逐账户复核授权（同一账户只校验一次由checkAuth内部兜底，重复校验无副作用）
            if (!apiAdapter.checkAuth(pid)) {
                throw new BaseException("广告账户(" + pid + ")授权已失效，请重新授权后再执行");
            }
        }

        // 抢占任务状态
        task.setTaskStatus(BatchConstants.TASK_RUNNING);
        task.setUpdateTime(new Date());
        taskMapper.updateByPrimaryKeySelective(task);
        auditService.log(taskId, "EXECUTE_START", user,
                "开始执行，目标项" + targets.size() + "条", null);

        // 生成不可重复批次ID
        String batchNo = "BATCH-" + taskId + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        AdvBatchExecution exec = new AdvBatchExecution();
        exec.setTaskId(taskId);
        exec.setBatchNo(batchNo);
        exec.setExecutor(user);
        exec.setExecTime(new Date());
        exec.setAuthChecked(1);
        exec.setTotal(targets.size());
        exec.setExecStatus("RUNNING");
        exec.setCreateTime(new Date());
        execMapper.insertSelective(exec);
        BigInteger execId = exec.getId();

        int success = 0, failed = 0;
        // 按对象类型分组（活动→广告组→关键词 顺序）；每行用自身账户执行
        List<AdvBatchItem> campaigns = filterType(targets, BatchConstants.ENTITY_CAMPAIGN);
        List<AdvBatchItem> adgroups = filterType(targets, BatchConstants.ENTITY_ADGROUP);
        List<AdvBatchItem> keywords = filterType(targets, BatchConstants.ENTITY_KEYWORD);
        success += execGroup(execId, taskId, taskProfileId, campaigns);
        success += execGroup(execId, taskId, taskProfileId, adgroups);
        success += execGroup(execId, taskId, taskProfileId, keywords);
        failed = targets.size() - success;

        // 更新执行记录
        exec.setSuccess(success);
        exec.setFailed(failed);
        exec.setExecStatus(failed == 0 ? "DONE" : (success > 0 ? "PARTIAL" : "FAILED"));
        execMapper.updateByPrimaryKeySelective(exec);

        // 更新任务状态与统计
        refreshTaskStats(taskId);
        AdvBatchTask t2 = taskMapper.selectByPrimaryKey(taskId);
        t2.setTaskStatus(failed == 0 ? BatchConstants.TASK_DONE :
                (success > 0 ? BatchConstants.TASK_PARTIAL : BatchConstants.TASK_PREVIEW));
        if (failed == 0) t2.setVerifyStatus(BatchConstants.VERIFY_PENDING);
        t2.setUpdateTime(new Date());
        taskMapper.updateByPrimaryKeySelective(t2);
        auditService.log(taskId, "EXECUTE_END", user,
                "执行完成 成功" + success + " 失败" + failed, null);

        Map<String, Object> result = new HashMap<String, Object>();
        result.put("execId", execId);
        result.put("batchNo", batchNo);
        result.put("total", targets.size());
        result.put("success", success);
        result.put("failed", failed);
        return result;
    }

    /** 执行一组（同对象类型），分批+限流+逐条回执；每行按自身账户执行，taskProfileId仅兜底 */
    private int execGroup(BigInteger execId, BigInteger taskId, BigInteger taskProfileId, List<AdvBatchItem> group) {
        int success = 0;
        for (int start = 0; start < group.size(); start += BATCH_SIZE) {
            int end = Math.min(start + BATCH_SIZE, group.size());
            for (int i = start; i < end; i++) {
                AdvBatchItem item = group.get(i);
                BigInteger pid = item.getProfileid() != null ? item.getProfileid() : taskProfileId;
                // 执行前再次读取关键对象当前状态（在adapter.apply内部取完整对象实现）
                ApiResult api = applyWithRetry(pid, item, execId, taskId);
                if (api.isSuccess()) {
                    item.setExecStatus(BatchConstants.EXEC_SUCCESS);
                    item.setExecMsg("SUCCESS");
                    success++;
                } else {
                    item.setExecStatus(BatchConstants.EXEC_FAILED);
                    item.setExecMsg(truncate(api.getErrorMsg(), 500));
                }
                itemMapper.updateByPrimaryKeySelective(item);
                saveDetail(execId, taskId, item, api);
            }
            // 限流：每批之间休眠
            if (end < group.size()) {
                try { Thread.sleep(RATE_LIMIT_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
        return success;
    }

    /** 失败重试：有限次数+退避；超时类先由adapter查询实际状态（readBack判断） */
    private ApiResult applyWithRetry(BigInteger profileId, AdvBatchItem item, BigInteger execId, BigInteger taskId) {
        ApiResult last = null;
        for (int attempt = 0; attempt <= MAX_RETRY; attempt++) {
            last = apiAdapter.apply(profileId, item);
            if (last.isSuccess()) return last;
            // 超时类：先查询实际状态，若已变更为目标值则视为成功（幂等）
            if (last.isTimeout()) {
                String readBack = apiAdapter.readBack(profileId, item);
                if (readBack != null && matchesTarget(readBack, item)) {
                    return ApiResult.ok(last.getRequestJson(), readBack);
                }
            }
            if (attempt < MAX_RETRY) {
                try { Thread.sleep((attempt + 1) * 500L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
        return last;
    }

    /** 读回JSON是否已达目标值（用于超时幂等判定） */
    private boolean matchesTarget(String readBackJson, AdvBatchItem item) {
        try {
            com.alibaba.fastjson.JSONObject o = com.alibaba.fastjson.JSON.parseObject(readBackJson);
            Object val = o.get(item.getTargetField());
            if (val == null) return false;
            if (BatchConstants.F_STATE.equals(item.getTargetField())) {
                return item.getTargetValue().equalsIgnoreCase(val.toString());
            }
            return new java.math.BigDecimal(val.toString()).compareTo(new java.math.BigDecimal(item.getTargetValue())) == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private void saveDetail(BigInteger execId, BigInteger taskId, AdvBatchItem item, ApiResult api) {
        AdvBatchExecutionDetail d = new AdvBatchExecutionDetail();
        d.setExecId(execId);
        d.setTaskId(taskId);
        d.setItemId(item.getId());
        d.setRequestJson(truncate(api.getRequestJson(), 4000));
        d.setResponseJson(truncate(api.getResponseJson(), 4000));
        d.setExecStatus(api.isSuccess() ? BatchConstants.EXEC_SUCCESS :
                (api.isTimeout() ? BatchConstants.EXEC_TIMEOUT : BatchConstants.EXEC_FAILED));
        d.setErrorMsg(truncate(api.getErrorMsg(), 500));
        d.setRetryCount(api.isSuccess() ? 0 : MAX_RETRY);
        d.setCreateTime(new Date());
        detailMapper.insertSelective(d);
    }

    private List<AdvBatchItem> filterType(List<AdvBatchItem> all, String type) {
        List<AdvBatchItem> out = new ArrayList<AdvBatchItem>();
        for (AdvBatchItem it : all) if (type.equals(it.getEntityType())) out.add(it);
        return out;
    }

    private void refreshTaskStats(BigInteger taskId) {
        List<AdvBatchItem> items = itemMapper.selectByExample(itemExample(taskId));
        int ok = 0, fail = 0;
        for (AdvBatchItem it : items) {
            if (BatchConstants.EXEC_SUCCESS.equals(it.getExecStatus())) ok++;
            else if (BatchConstants.EXEC_FAILED.equals(it.getExecStatus())) fail++;
        }
        AdvBatchTask t = taskMapper.selectByPrimaryKey(taskId);
        t.setSuccessRows(ok);
        t.setFailedRows(fail);
        t.setUpdateTime(new Date());
        taskMapper.updateByPrimaryKeySelective(t);
    }

    private Example itemExample(BigInteger taskId) {
        Example e = new Example(AdvBatchItem.class);
        e.createCriteria().andEqualTo("taskId", taskId);
        return e;
    }

    @Override
    public void cancel(BigInteger taskId, String user) {
        AdvBatchTask t = taskMapper.selectByPrimaryKey(taskId);
        if (t == null) throw new BaseException("任务不存在");
        if (BatchConstants.TASK_DONE.equals(t.getTaskStatus())) {
            throw new BaseException("已完成任务不可取消");
        }
        t.setTaskStatus(BatchConstants.TASK_CANCELLED);
        t.setUpdateTime(new Date());
        taskMapper.updateByPrimaryKeySelective(t);
        auditService.log(taskId, "CANCEL", user, "取消任务", null);
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}
