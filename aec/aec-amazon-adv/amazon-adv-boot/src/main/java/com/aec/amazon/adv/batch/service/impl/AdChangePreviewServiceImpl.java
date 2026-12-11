package com.aec.amazon.adv.batch.service.impl;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.aec.amazon.adv.batch.dao.AdvBatchItemErrorMapper;
import com.aec.amazon.adv.batch.dao.AdvBatchItemMapper;
import com.aec.amazon.adv.batch.dto.BatchConstants;
import com.aec.amazon.adv.batch.dto.ItemDraft;
import com.aec.amazon.adv.batch.dto.RawRow;
import com.aec.amazon.adv.batch.pojo.AdvBatchItem;
import com.aec.amazon.adv.batch.pojo.AdvBatchItemError;
import com.aec.amazon.adv.batch.service.IAdChangePreviewService;
import com.aec.amazon.adv.batch.service.IAdChangeValidationService;
import com.aec.amazon.adv.common.pojo.AmzAdvOperateLog;
import com.aec.amazon.adv.common.service.IAmzAdvOperateLogService;
import com.aec.amazon.adv.sp.pojo.AmzAdvKeywords;
import com.aec.amazon.adv.sp.pojo.AmzAdvAdgroups;
import com.aec.amazon.adv.sp.pojo.AmzAdvCampaigns;
import com.aec.amazon.adv.sp.service.IAmzAdvKeywordsService;
import com.aec.amazon.adv.sp.service.IAmzAdvAdGroupService;
import com.aec.amazon.adv.sp.service.IAmzAdvCampaignService;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import jakarta.annotation.Resource;
import tk.mybatis.mapper.entity.Example;

/**
 * 修改预览：由草稿构建明细落库、筛选、勾选、改值重校验。
 */
@Service
public class AdChangePreviewServiceImpl implements IAdChangePreviewService {

    @Resource private AdvBatchItemMapper itemMapper;
    @Resource private AdvBatchItemErrorMapper errorMapper;
    @Resource private IAdChangeValidationService validationService;
    @Resource private IAmzAdvOperateLogService operateLogService;
    @Resource private IAmzAdvKeywordsService keywordService;
    @Resource private IAmzAdvAdGroupService adGroupService;
    @Resource private IAmzAdvCampaignService campaignService;

    @Override
    public List<AdvBatchItem> buildItems(BigInteger taskId, List<ItemDraft> drafts) {
        List<AdvBatchItem> items = new ArrayList<AdvBatchItem>();
        for (ItemDraft d : drafts) {
            RawRow row = d.getRow();
            AdvBatchItem it = new AdvBatchItem();
            it.setTaskId(taskId);
            it.setFileId(row.getFileId() == null ? null : BigInteger.valueOf(row.getFileId()));
            it.setSheetId(row.getSheetId() == null ? null : BigInteger.valueOf(row.getSheetId()));
            it.setFileName(row.getFileName());
            it.setSheetName(row.getSheetName());
            it.setRowNo(row.getRowNo());
            // profile/marketplace
            String profile = row.get(BatchConstants.F_PROFILE);
            if (profile != null && !profile.trim().isEmpty()) {
                try { it.setProfileid(new BigInteger(profile.trim())); } catch (Exception ignored) {}
            }
            it.setMarketplace(row.get(BatchConstants.F_MARKETPLACE));
            // 对象层级字段（原始输入）
            it.setCampaignName(row.get(BatchConstants.F_CAMPAIGN_NAME));
            it.setAdgroupName(row.get(BatchConstants.F_ADGROUP_NAME));
            it.setKeywordText(row.get(BatchConstants.F_KEYWORD_TEXT));
            it.setMatchType(row.get(BatchConstants.F_MATCH_TYPE));
            it.setTargetId(row.get(BatchConstants.F_TARGET_ID));
            String op = row.get(BatchConstants.F_OPERATION);
            it.setOperation(op == null ? "UPDATE" : op.trim().toUpperCase());
            // 当前值：表格显式列优先；表格未填时用匹配到的真实对象当前值回填
            it.setStateBefore(firstNotBlank(row.get(BatchConstants.F_STATE + "_before"),
                    d.getMatch() != null ? d.getMatch().getStateBefore() : null));
            it.setBidBefore(row.decimal(BatchConstants.F_BID + "_before") != null
                    ? row.decimal(BatchConstants.F_BID + "_before")
                    : toDecimal(d.getMatch() != null ? d.getMatch().getBidBefore() : null));
            it.setBudgetBefore(row.decimal(BatchConstants.F_BUDGET + "_before") != null
                    ? row.decimal(BatchConstants.F_BUDGET + "_before")
                    : toDecimal(d.getMatch() != null ? d.getMatch().getBudgetBefore() : null));
            it.setDefaultbidBefore(row.decimal(BatchConstants.F_DEFAULTBID + "_before") != null
                    ? row.decimal(BatchConstants.F_DEFAULTBID + "_before")
                    : toDecimal(d.getMatch() != null ? d.getMatch().getDefaultbidBefore() : null));
            // 备注/原因：表格「备注」列 -> 前端「原因」列(绑 exec_msg)展示
            String remark = row.get(BatchConstants.F_REMARK);
            if (remark != null && !remark.trim().isEmpty()) it.setExecMsg(remark);
            // 匹配结果（固化ID）
            if (d.getMatch() != null) {
                it.setMatchStatus(d.getMatch().getStatus());
                it.setCampaignId(d.getMatch().getCampaignId());
                it.setAdgroupId(d.getMatch().getAdgroupId());
                it.setKeywordId(d.getMatch().getKeywordId());
            }
            // 校验结果（目标值）
            if (d.getValidation() != null) {
                it.setValidStatus(d.getValidation().getStatus());
                String tf = d.getValidation().getTargetField();
                String tv = d.getValidation().getTargetValue();
                it.setTargetFields(tf);
                it.setTargetField(tf);
                it.setTargetValue(tv);
                applyTarget(it, tf, tv);
            }
            // entityType 存到 targetFields 之外：借用 operation 之外无字段，用 match_type 无法；改存到remark无字段。
            // 采用：entityType 由 campaignId/adgroupId/keywordId 推断，执行时再判。为避免歧义，写入 item 的 targetFields 前缀
            it.setEntityType(inferEntity(d, row));
            it.setSelected(1);
            it.setExecStatus(BatchConstants.EXEC_PENDING);
            it.setVerifyStatus(BatchConstants.VERIFY_PENDING);
            it.setCreateTime(new Date());
            itemMapper.insertSelective(it);

            // 异常行落 error 表
            if (d.getMatch() != null && !d.getMatch().isMatched()) {
                saveError(taskId, it.getId(), d.getMatch().getStatus(), d.getMatch().getMsg());
            }
            if (d.getValidation() != null && !d.getValidation().isValid()) {
                saveError(taskId, it.getId(), d.getValidation().getErrorType(), d.getValidation().getMsg());
            }
            items.add(it);
        }
        return items;
    }

    /** entityType：优先原始字段，否则按固化ID推断 */
    private String inferEntity(ItemDraft d, RawRow row) {
        String explicit = row.get(BatchConstants.F_ENTITY_TYPE);
        if (explicit != null && !explicit.trim().isEmpty()) {
            String e = explicit.trim().toUpperCase();
            if (e.startsWith("CAMPAIGN")) return BatchConstants.ENTITY_CAMPAIGN;
            if (e.startsWith("ADGROUP")) return BatchConstants.ENTITY_ADGROUP;
            if (e.startsWith("KEYWORD")) return BatchConstants.ENTITY_KEYWORD;
        }
        if (d.getMatch() != null) {
            if (d.getMatch().getKeywordId() != null) return BatchConstants.ENTITY_KEYWORD;
            if (d.getMatch().getAdgroupId() != null) return BatchConstants.ENTITY_ADGROUP;
            if (d.getMatch().getCampaignId() != null) return BatchConstants.ENTITY_CAMPAIGN;
        }
        return null;
    }

    private void applyTarget(AdvBatchItem it, String field, String value) {
        if (field == null || value == null) return;
        BigDecimal v = null;
        try { v = new BigDecimal(value); } catch (Exception ignored) {}
        if (BatchConstants.F_STATE.equals(field)) it.setStateTarget(value);
        else if (BatchConstants.F_BID.equals(field)) it.setBidTarget(v);
        else if (BatchConstants.F_BUDGET.equals(field)) it.setBudgetTarget(v);
        else if (BatchConstants.F_DEFAULTBID.equals(field)) it.setDefaultbidTarget(v);
        it.setTargetValue(value);
    }

    private void saveError(BigInteger taskId, BigInteger itemId, String type, String msg) {
        AdvBatchItemError err = new AdvBatchItemError();
        err.setTaskId(taskId);
        err.setItemId(itemId);
        err.setErrorType(type);
        err.setErrorMsg(msg);
        err.setCreateTime(new Date());
        errorMapper.insertSelective(err);
    }

    @Override
    public List<AdvBatchItem> queryPreview(BigInteger taskId, Map<String, Object> filters) {
        Example e = new Example(AdvBatchItem.class);
        Example.Criteria c = e.createCriteria().andEqualTo("taskId", taskId);
        if (filters != null) {
            if (notBlank(filters.get("profileid"))) c.andEqualTo("profileid", new BigInteger(filters.get("profileid").toString()));
            if (notBlank(filters.get("campaignName"))) c.andLike("campaignName", "%" + filters.get("campaignName") + "%");
            if (notBlank(filters.get("entityType"))) c.andEqualTo("entityType", filters.get("entityType"));
            if (notBlank(filters.get("fileName"))) c.andEqualTo("fileName", filters.get("fileName"));
            if (notBlank(filters.get("errorType"))) {
                // 异常类型筛选：查error表itemId集合
                Example ee = new Example(AdvBatchItemError.class);
                ee.createCriteria().andEqualTo("taskId", taskId).andEqualTo("errorType", filters.get("errorType"));
                List<AdvBatchItemError> errs = errorMapper.selectByExample(ee);
                List<Object> ids = new ArrayList<Object>();
                for (AdvBatchItemError er : errs) ids.add(er.getItemId());
                if (ids.isEmpty()) return new ArrayList<AdvBatchItem>();
                c.andIn("id", ids);
            }
            if (notBlank(filters.get("validStatus"))) c.andEqualTo("validStatus", filters.get("validStatus"));
        }
        e.setOrderByClause("id asc");
        return itemMapper.selectByExample(e);
    }

    @Override
    public void updateSelection(BigInteger taskId, List<Map<String, Object>> selections) {
        if (selections == null) return;
        for (Map<String, Object> s : selections) {
            Object id = s.get("itemId");
            Object sel = s.get("selected");
            if (id == null) continue;
            AdvBatchItem it = itemMapper.selectByPrimaryKey(new BigInteger(id.toString()));
            if (it == null || !taskId.equals(it.getTaskId())) continue;
            // 异常行禁止勾选
            if (!BatchConstants.VALID.equals(it.getValidStatus())
                    || !BatchConstants.MATCHED.equals(it.getMatchStatus())) {
                it.setSelected(0);
            } else {
                it.setSelected(sel != null && (Boolean.TRUE.equals(sel) || "1".equals(sel.toString()) || "true".equalsIgnoreCase(sel.toString())) ? 1 : 0);
            }
            itemMapper.updateByPrimaryKeySelective(it);
        }
    }

    @Override
    public void revalidateItem(BigInteger itemId, String targetField, String targetValue) {
        AdvBatchItem it = itemMapper.selectByPrimaryKey(itemId);
        if (it == null) throw new com.aec.amazon.adv.common.pojo.BaseException("明细不存在");
        com.aec.amazon.adv.batch.dto.ValidationResult vr =
                validationService.revalidate(it.getEntityType(), targetField, targetValue);
        it.setValidStatus(vr.getStatus());
        if (vr.isValid()) {
            it.setTargetField(targetField);
            it.setTargetValue(vr.getTargetValue());
            applyTarget(it, targetField, vr.getTargetValue());
            // 清除该行的校验类异常
            Example ee = new Example(AdvBatchItemError.class);
            java.util.List<String> validationErrors = java.util.Arrays.asList(
                    "INVALID_FIELD", "INVALID_VALUE", "INVALID_STATE",
                    "FORBIDDEN_STATE", "NO_TARGET", "FORBIDDEN_OPERATION", "INVALID_OPERATION");
            ee.createCriteria().andEqualTo("itemId", itemId)
                    .andIn("errorType", validationErrors);
            errorMapper.deleteByExample(ee);
        }
        itemMapper.updateByPrimaryKeySelective(it);
    }

    /**
     * 从本地数据补齐执行前值(before)：已执行项取操作日志beforeobject(执行瞬间快照)，
     * 未执行项取实体表当前值(尚未被改)。仅补空值，不覆盖已有真实值，不调用亚马逊API。
     */
    @Override
    public int backfillBeforeFromLocal(BigInteger taskId) {
        Example ie = new Example(AdvBatchItem.class);
        ie.createCriteria().andEqualTo("taskId", taskId);
        List<AdvBatchItem> items = itemMapper.selectByExample(ie);
        if (items == null || items.isEmpty()) return 0;

        // 按实体类型收集需补的ID与profile
        Set<String> kwIds = new HashSet<String>();
        Set<String> agIds = new HashSet<String>();
        Set<String> cpIds = new HashSet<String>();
        Set<BigInteger> profiles = new HashSet<BigInteger>();
        Date minTime = null;
        for (AdvBatchItem it : items) {
            if (it.getProfileid() != null) profiles.add(it.getProfileid());
            if (it.getCreateTime() != null && (minTime == null || it.getCreateTime().before(minTime))) minTime = it.getCreateTime();
            String et = it.getEntityType();
            if (BatchConstants.ENTITY_KEYWORD.equals(et) && it.getKeywordId() != null && needsBefore(it))
                kwIds.add(it.getKeywordId());
            else if (BatchConstants.ENTITY_ADGROUP.equals(et) && it.getAdgroupId() != null && needsBefore(it))
                agIds.add(it.getAdgroupId());
            else if (BatchConstants.ENTITY_CAMPAIGN.equals(et) && it.getCampaignId() != null && needsBefore(it))
                cpIds.add(it.getCampaignId());
        }
        if (kwIds.isEmpty() && agIds.isEmpty() && cpIds.isEmpty()) return 0;

        // 执行前快照：操作日志 beforeobject(按beanClasz分类，opttime升序遍历，同一实体取最早一条)
        Map<String, JSONObject> kwBefore = loadBeforeMap("AmzAdvKeywords", "keywordid", profiles, minTime);
        Map<String, JSONObject> agBefore = loadBeforeMap("AmzAdvAdgroups", "adGroupId", profiles, minTime);
        Map<String, JSONObject> cpBefore = loadBeforeMap("AmzAdvCampaigns", "campaignId", profiles, minTime);

        // 本地实体表当前值(未执行项的改前值)
        Map<String, AmzAdvKeywords> kwNow = loadKeywords(kwIds);
        Map<String, AmzAdvAdgroups> agNow = loadAdgroups(agIds);
        Map<String, AmzAdvCampaigns> cpNow = loadCampaigns(cpIds);

        int filled = 0;
        for (AdvBatchItem it : items) {
            if (!needsBefore(it)) continue;
            String et = it.getEntityType();
            String tf = it.getTargetField();
            boolean changed = false;
            if (BatchConstants.ENTITY_KEYWORD.equals(et) && it.getKeywordId() != null) {
                JSONObject b = kwBefore.get(it.getKeywordId());
                AmzAdvKeywords n = kwNow.get(it.getKeywordId());
                BigDecimal bid = b != null ? b.getBigDecimal("bid") : (n != null ? n.getBid() : null);
                String state = b != null ? b.getString("state") : (n != null ? n.getState() : null);
                if (BatchConstants.F_BID.equals(tf) && it.getBidBefore() == null && bid != null) { it.setBidBefore(bid); changed = true; }
                if (BatchConstants.F_STATE.equals(tf) && it.getStateBefore() == null && state != null) { it.setStateBefore(state); changed = true; }
            } else if (BatchConstants.ENTITY_ADGROUP.equals(et) && it.getAdgroupId() != null) {
                JSONObject b = agBefore.get(it.getAdgroupId());
                AmzAdvAdgroups n = agNow.get(it.getAdgroupId());
                BigDecimal db = b != null ? b.getBigDecimal("defaultBid") : (n != null ? n.getDefaultbid() : null);
                String state = b != null ? b.getString("state") : (n != null ? n.getState() : null);
                if (BatchConstants.F_DEFAULTBID.equals(tf) && it.getDefaultbidBefore() == null && db != null) { it.setDefaultbidBefore(db); changed = true; }
                if (BatchConstants.F_STATE.equals(tf) && it.getStateBefore() == null && state != null) { it.setStateBefore(state); changed = true; }
            } else if (BatchConstants.ENTITY_CAMPAIGN.equals(et) && it.getCampaignId() != null) {
                JSONObject b = cpBefore.get(it.getCampaignId());
                AmzAdvCampaigns n = cpNow.get(it.getCampaignId());
                BigDecimal bud = b != null ? b.getBigDecimal("dailyBudget") : (n != null ? n.getDailybudget() : null);
                String state = b != null ? b.getString("state") : (n != null ? n.getState() : null);
                if (BatchConstants.F_BUDGET.equals(tf) && it.getBudgetBefore() == null && bud != null) { it.setBudgetBefore(bud); changed = true; }
                if (BatchConstants.F_STATE.equals(tf) && it.getStateBefore() == null && state != null) { it.setStateBefore(state); changed = true; }
            }
            if (changed) { itemMapper.updateByPrimaryKeySelective(it); filled++; }
        }
        return filled;
    }

    /** before是否仍需要补：目标字段对应的before为空 */
    private boolean needsBefore(AdvBatchItem it) {
        String tf = it.getTargetField();
        if (tf == null) return false;
        if (BatchConstants.F_BID.equals(tf)) return it.getBidBefore() == null;
        if (BatchConstants.F_DEFAULTBID.equals(tf)) return it.getDefaultbidBefore() == null;
        if (BatchConstants.F_BUDGET.equals(tf)) return it.getBudgetBefore() == null;
        if (BatchConstants.F_STATE.equals(tf)) return it.getStateBefore() == null;
        return false;
    }

    private Map<String, JSONObject> loadBeforeMap(String beanClasz, String idKey, Set<BigInteger> profiles, Date since) {
        Map<String, JSONObject> map = new HashMap<String, JSONObject>();
        if (profiles.isEmpty()) return map;
        Example e = new Example(AmzAdvOperateLog.class);
        Example.Criteria c = e.createCriteria().andEqualTo("beanclasz", beanClasz).andIn("profileid", profiles);
        if (since != null) c.andGreaterThanOrEqualTo("opttime", since);
        e.setOrderByClause("opttime asc, id asc");
        List<AmzAdvOperateLog> logs = operateLogService.selectByExample(e);
        if (logs == null) return map;
        for (AmzAdvOperateLog log : logs) {
            String bo = log.getBeforeobject();
            if (bo == null || bo.trim().isEmpty()) continue;
            try {
                JSONObject o = JSON.parseObject(bo);
                String id = o.getString(idKey);
                if (id != null && !map.containsKey(id)) map.put(id, o); // 升序，保留最早快照
            } catch (Exception ignored) {}
        }
        return map;
    }

    private Map<String, AmzAdvKeywords> loadKeywords(Set<String> ids) {
        Map<String, AmzAdvKeywords> map = new HashMap<String, AmzAdvKeywords>();
        if (ids.isEmpty()) return map;
        Set<BigInteger> nums = toBigInt(ids);
        if (nums.isEmpty()) return map;
        Example e = new Example(AmzAdvKeywords.class);
        e.createCriteria().andIn("keywordid", nums);
        List<AmzAdvKeywords> list = keywordService.selectByExample(e);
        if (list != null) for (AmzAdvKeywords k : list) map.put(String.valueOf(k.getKeywordid()), k);
        return map;
    }

    private Map<String, AmzAdvAdgroups> loadAdgroups(Set<String> ids) {
        Map<String, AmzAdvAdgroups> map = new HashMap<String, AmzAdvAdgroups>();
        if (ids.isEmpty()) return map;
        Set<BigInteger> nums = toBigInt(ids);
        if (nums.isEmpty()) return map;
        Example e = new Example(AmzAdvAdgroups.class);
        e.createCriteria().andIn("adgroupid", nums);
        List<AmzAdvAdgroups> list = adGroupService.selectByExample(e);
        if (list != null) for (AmzAdvAdgroups g : list) map.put(String.valueOf(g.getAdgroupid()), g);
        return map;
    }

    private Map<String, AmzAdvCampaigns> loadCampaigns(Set<String> ids) {
        Map<String, AmzAdvCampaigns> map = new HashMap<String, AmzAdvCampaigns>();
        if (ids.isEmpty()) return map;
        Set<BigInteger> nums = toBigInt(ids);
        if (nums.isEmpty()) return map;
        Example e = new Example(AmzAdvCampaigns.class);
        e.createCriteria().andIn("campaignid", nums);
        List<AmzAdvCampaigns> list = campaignService.selectByExample(e);
        if (list != null) for (AmzAdvCampaigns c : list) map.put(String.valueOf(c.getCampaignid()), c);
        return map;
    }

    private Set<BigInteger> toBigInt(Set<String> ids) {
        Set<BigInteger> nums = new HashSet<BigInteger>();
        for (String id : ids) {
            try { nums.add(new BigInteger(id.trim())); } catch (Exception ignored) {}
        }
        return nums;
    }

    private boolean notBlank(Object o) {
        return o != null && !o.toString().trim().isEmpty();
    }

    /** 返回第一个非空字符串，均空返回 null */
    private String firstNotBlank(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a;
        if (b != null && !b.trim().isEmpty()) return b;
        return null;
    }

    /** 字符串转 BigDecimal，非法/空返回 null */
    private BigDecimal toDecimal(String v) {
        if (v == null || v.trim().isEmpty()) return null;
        try { return new BigDecimal(v.trim()); } catch (NumberFormatException e) { return null; }
    }
}
