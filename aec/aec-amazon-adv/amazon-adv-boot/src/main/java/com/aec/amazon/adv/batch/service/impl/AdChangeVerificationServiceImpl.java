package com.aec.amazon.adv.batch.service.impl;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.aec.amazon.adv.batch.dao.AdvBatchExecutionDetailMapper;
import com.aec.amazon.adv.batch.dao.AdvBatchItemMapper;
import com.aec.amazon.adv.batch.dao.AdvBatchTaskMapper;
import com.aec.amazon.adv.batch.dto.BatchConstants;
import com.aec.amazon.adv.batch.pojo.AdvBatchExecutionDetail;
import com.aec.amazon.adv.batch.pojo.AdvBatchItem;
import com.aec.amazon.adv.batch.pojo.AdvBatchTask;
import com.aec.amazon.adv.batch.service.IAdChangeAuditService;
import com.aec.amazon.adv.batch.service.IAdChangeVerificationService;
import com.aec.amazon.adv.batch.service.IAmazonAdsApiAdapter;
import com.aec.amazon.adv.common.pojo.BaseException;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import jakarta.annotation.Resource;
import tk.mybatis.mapper.entity.Example;

/**
 * 结果核验（任务书第八条）：
 * API返回成功 != 最终成功。执行后重新读Amazon对象，对比目标状态/竞价/预算。
 * 五态：VERIFIED/FAILED/VERIFY_PENDING/VERIFY_MISMATCH/UNKNOWN。
 * 注意：区分"配置状态(state)"与"实际投放状态(servingStatus)"，本核验只对比配置状态。
 */
@Service
public class AdChangeVerificationServiceImpl implements IAdChangeVerificationService {

    @Resource private AdvBatchItemMapper itemMapper;
    @Resource private AdvBatchTaskMapper taskMapper;
    @Resource private AdvBatchExecutionDetailMapper detailMapper;
    @Resource private IAmazonAdsApiAdapter apiAdapter;
    @Resource private IAdChangeAuditService auditService;

    @Override
    public Map<String, Object> verifyExecution(BigInteger execId) {
        // 取该执行批次的所有成功明细对应item
        Example de = new Example(AdvBatchExecutionDetail.class);
        de.createCriteria().andEqualTo("execId", execId)
                .andEqualTo("execStatus", BatchConstants.EXEC_SUCCESS);
        List<AdvBatchExecutionDetail> details = detailMapper.selectByExample(de);
        if (details == null || details.isEmpty()) {
            throw new BaseException("该执行批次无成功项可核验");
        }
        BigInteger taskId = details.get(0).getTaskId();
        AdvBatchTask task = taskMapper.selectByPrimaryKey(taskId);
        BigInteger profileId = task == null ? null : task.getProfileid();

        int verified = 0, mismatch = 0, unknown = 0;
        for (AdvBatchExecutionDetail d : details) {
            String status = verifyItem(d.getItemId());
            if (BatchConstants.VERIFY_VERIFIED.equals(status)) verified++;
            else if (BatchConstants.VERIFY_MISMATCH.equals(status)) mismatch++;
            else unknown++;
        }
        // 更新任务核验状态
        if (task != null) {
            String overall;
            if (mismatch == 0 && unknown == 0) overall = BatchConstants.VERIFY_VERIFIED;
            else if (mismatch > 0) overall = BatchConstants.VERIFY_MISMATCH;
            else overall = BatchConstants.VERIFY_UNKNOWN;
            task.setVerifyStatus(overall);
            taskMapper.updateByPrimaryKeySelective(task);
        }
        auditService.log(taskId, "VERIFY", "system",
                "核验完成 VERIFIED=" + verified + " MISMATCH=" + mismatch + " UNKNOWN=" + unknown, null);

        Map<String, Object> result = new HashMap<String, Object>();
        result.put("verified", verified);
        result.put("mismatch", mismatch);
        result.put("unknown", unknown);
        return result;
    }

    @Override
    public String verifyItem(BigInteger itemId) {
        AdvBatchItem item = itemMapper.selectByPrimaryKey(itemId);
        if (item == null) return BatchConstants.VERIFY_UNKNOWN;
        if (!BatchConstants.EXEC_SUCCESS.equals(item.getExecStatus())) {
            return BatchConstants.VERIFY_FAILED;
        }
        // 账户来源：优先用明细行自身账户，任务级账户仅兜底（与执行引擎保持一致）
        AdvBatchTask task = taskMapper.selectByPrimaryKey(item.getTaskId());
        BigInteger taskProfileId = task == null ? null : task.getProfileid();
        BigInteger profileId = item.getProfileid() != null ? item.getProfileid() : taskProfileId;
        if (profileId == null) return BatchConstants.VERIFY_UNKNOWN;

        String readBack;
        try {
            readBack = apiAdapter.readBack(profileId, item);
        } catch (Exception e) {
            return BatchConstants.VERIFY_UNKNOWN;
        }
        if (readBack == null) return BatchConstants.VERIFY_UNKNOWN;

        String verifyStatus;
        try {
            JSONObject o = JSON.parseObject(readBack);
            verifyStatus = compareTarget(o, item) ? BatchConstants.VERIFY_VERIFIED : BatchConstants.VERIFY_MISMATCH;
        } catch (Exception e) {
            verifyStatus = BatchConstants.VERIFY_UNKNOWN;
        }
        item.setVerifyStatus(verifyStatus);
        itemMapper.updateByPrimaryKeySelective(item);
        return verifyStatus;
    }

    /** 对比读回对象是否达到目标值 */
    private boolean compareTarget(JSONObject o, AdvBatchItem item) {
        String field = item.getTargetField();
        if (field == null) return false;
        Object actual = o.get(field);
        if (actual == null) {
            // 兼容预算字段：读回对象可能是budget JSON字符串或dailyBudget
            if (BatchConstants.F_BUDGET.equals(field)) {
                actual = o.get("dailyBudget");
                if (actual == null) {
                    JSONObject b = o.getJSONObject("budget");
                    if (b != null) actual = b.get("budget");
                }
            }
        }
        if (actual == null) return false;
        if (BatchConstants.F_STATE.equals(field)) {
            return item.getTargetValue().equalsIgnoreCase(actual.toString());
        }
        // bid/budget/defaultBid 数值对比
        BigDecimal target = getTargetValue(item, field);
        if (target == null) return false;
        try {
            BigDecimal act = new BigDecimal(actual.toString());
            return act.compareTo(target) == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private BigDecimal getTargetValue(AdvBatchItem item, String field) {
        if (BatchConstants.F_BID.equals(field)) return item.getBidTarget();
        if (BatchConstants.F_BUDGET.equals(field)) return item.getBudgetTarget();
        if (BatchConstants.F_DEFAULTBID.equals(field)) return item.getDefaultbidTarget();
        try { return item.getTargetValue() == null ? null : new BigDecimal(item.getTargetValue()); }
        catch (Exception e) { return null; }
    }
}
