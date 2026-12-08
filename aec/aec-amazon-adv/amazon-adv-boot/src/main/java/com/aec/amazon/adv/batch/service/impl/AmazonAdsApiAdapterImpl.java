package com.aec.amazon.adv.batch.service.impl;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.aec.amazon.adv.batch.dto.ApiResult;
import com.aec.amazon.adv.batch.dto.BatchConstants;
import com.aec.amazon.adv.batch.pojo.AdvBatchItem;
import com.aec.amazon.adv.batch.service.IAmazonAdsApiAdapter;
import com.aec.amazon.adv.common.pojo.AmzAdvProfile;
import com.aec.amazon.adv.common.pojo.BaseException;
import com.aec.amazon.adv.common.service.IAmzAdvAuthService;
import com.aec.amazon.adv.sp.pojo.AmzAdvAdgroups;
import com.aec.amazon.adv.sp.pojo.AmzAdvCampaigns;
import com.aec.amazon.adv.sp.pojo.AmzAdvKeywords;
import com.aec.amazon.adv.sp.service.IAmzAdvAdGroupService;
import com.aec.amazon.adv.sp.service.IAmzAdvCampaignService;
import com.aec.amazon.adv.sp.service.IAmzAdvKeywordsService;
import com.aec.common.GeneralUtil;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import jakarta.annotation.Resource;

/**
 * Amazon Ads API 适配器（第一期SP）。
 * 关键正确性：更新载荷要求"完整对象"，故先从DB取完整entity，只覆盖目标字段，再调现有update service。
 * 活动budget在DB存JSON字符串，改预算须保留结构只换budget数值，否则会清空预算。
 * 前端绝不直连Amazon API，均经此适配器。
 */
@Service
public class AmazonAdsApiAdapterImpl implements IAmazonAdsApiAdapter {

    @Resource private IAmzAdvAuthService authService;
    @Resource private IAmzAdvKeywordsService keywordService;
    @Resource private IAmzAdvAdGroupService adGroupService;
    @Resource private IAmzAdvCampaignService campaignService;

    @Override
    public boolean checkAuth(BigInteger profileId) {
        if (profileId == null) return false;
        try {
            AmzAdvProfile profile = authService.getAmzAdvProfileByKey(profileId);
            return profile != null;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public ApiResult apply(BigInteger profileId, AdvBatchItem item) {
        UserInfo user = UserInfoContext.get();
        try {
            String reqJson = buildRequestLog(item);
            if (BatchConstants.ENTITY_KEYWORD.equals(item.getEntityType())) {
                return applyKeyword(user, profileId, item, reqJson);
            } else if (BatchConstants.ENTITY_ADGROUP.equals(item.getEntityType())) {
                return applyAdGroup(user, profileId, item, reqJson);
            } else if (BatchConstants.ENTITY_CAMPAIGN.equals(item.getEntityType())) {
                return applyCampaign(user, profileId, item, reqJson);
            }
            return ApiResult.fail(reqJson, null, "不支持的对象类型：" + item.getEntityType());
        } catch (Exception e) {
            return ApiResult.fail(null, null, "API调用异常：" + e.getMessage());
        }
    }

    private ApiResult applyKeyword(UserInfo user, BigInteger profileId, AdvBatchItem item, String reqJson) {
        AmzAdvKeywords k = keywordService.selectByKey(new BigInteger(item.getKeywordId()));
        if (k == null) return ApiResult.fail(reqJson, null, "关键词对象不存在");
        // 只覆盖目标字段，其余完整保留
        if (BatchConstants.F_STATE.equals(item.getTargetField())) k.setState(item.getTargetValue());
        else if (BatchConstants.F_BID.equals(item.getTargetField())) k.setBid(item.getBidTarget());

        List<AmzAdvKeywords> list = new ArrayList<AmzAdvKeywords>();
        list.add(k);
        List<AmzAdvKeywords> resp = keywordService.amzUpdateKeywords(user, profileId, list);
        return ApiResult.ok(reqJson, JSON.toJSONString(resp));
    }

    private ApiResult applyAdGroup(UserInfo user, BigInteger profileId, AdvBatchItem item, String reqJson) {
        AmzAdvAdgroups g = adGroupService.selectByKey(new BigInteger(item.getAdgroupId()));
        if (g == null) return ApiResult.fail(reqJson, null, "广告组对象不存在");
        if (BatchConstants.F_STATE.equals(item.getTargetField())) g.setState(item.getTargetValue());
        else if (BatchConstants.F_DEFAULTBID.equals(item.getTargetField())) g.setDefaultbid(item.getDefaultbidTarget());

        List<AmzAdvAdgroups> list = new ArrayList<AmzAdvAdgroups>();
        list.add(g);
        List<AmzAdvAdgroups> resp = adGroupService.amzUpdateAdGroups(user, profileId, list);
        return ApiResult.ok(reqJson, JSON.toJSONString(resp));
    }

    private ApiResult applyCampaign(UserInfo user, BigInteger profileId, AdvBatchItem item, String reqJson) {
        AmzAdvCampaigns c = campaignService.selectByKey(new BigInteger(item.getCampaignId()));
        if (c == null) return ApiResult.fail(reqJson, null, "活动对象不存在");
        if (BatchConstants.F_STATE.equals(item.getTargetField())) {
            c.setState(item.getTargetValue());
        } else if (BatchConstants.F_BUDGET.equals(item.getTargetField())) {
            // budget字段存JSON字符串，须保留结构只换budget数值
            JSONObject b;
            try {
                b = GeneralUtil.getJsonObject(c.getBudget());
            } catch (Exception e) {
                b = new JSONObject();
            }
            if (b == null) b = new JSONObject();
            b.put("budget", item.getBudgetTarget());
            c.setBudget(b.getString("budget"), b);
        }
        List<AmzAdvCampaigns> list = new ArrayList<AmzAdvCampaigns>();
        list.add(c);
        List<AmzAdvCampaigns> resp = campaignService.amzUpdateSpCampaigns(user, profileId, list);
        return ApiResult.ok(reqJson, JSON.toJSONString(resp));
    }

    /**
     * 重读对象用于核验（任务书第七章/9.1）：
     * 必须调用 Amazon Ads 读取 API 取实时对象，禁止用本地库值冒充二次核验。
     * 本地库在 update 成功后已被 updateNotNull 回写，若从这里读会形成"自证循环"，
     * 无法发现 Amazon 端未生效或异步最终一致问题。故此处一律走真实读取接口按 ID 过滤。
     */
    @Override
    public String readBack(BigInteger profileId, AdvBatchItem item) {
        UserInfo user = UserInfoContext.get();
        try {
            if (BatchConstants.ENTITY_KEYWORD.equals(item.getEntityType())) {
                if (item.getKeywordId() == null) return null;
                JSONObject param = new JSONObject();
                JSONObject idFilter = new JSONObject();
                idFilter.put("include", java.util.Collections.singletonList(item.getKeywordId()));
                param.put("keywordIdFilter", idFilter);
                param.put("includeExtendedDataFields", false);
                List<AmzAdvKeywords> list = keywordService.amzGetKeywords(user, profileId, param);
                return firstOrNull(list);
            } else if (BatchConstants.ENTITY_ADGROUP.equals(item.getEntityType())) {
                if (item.getAdgroupId() == null) return null;
                JSONObject param = new JSONObject();
                JSONObject idFilter = new JSONObject();
                idFilter.put("include", java.util.Collections.singletonList(item.getAdgroupId()));
                param.put("adGroupIdFilter", idFilter);
                param.put("includeExtendedDataFields", false);
                List<AmzAdvAdgroups> list = adGroupService.amzListAdGroups(profileId, param);
                return firstOrNull(list);
            } else if (BatchConstants.ENTITY_CAMPAIGN.equals(item.getEntityType())) {
                if (item.getCampaignId() == null) return null;
                JSONObject param = new JSONObject();
                JSONObject idFilter = new JSONObject();
                idFilter.put("include", java.util.Collections.singletonList(item.getCampaignId()));
                param.put("campaignIdFilter", idFilter);
                param.put("includeExtendedDataFields", false);
                List<AmzAdvCampaigns> list = campaignService.amzListCampaigns(user, profileId, param);
                return firstOrNull(list);
            }
        } catch (Exception e) {
            return null; // 读取异常 → 核验 UNKNOWN，不误判为 VERIFIED
        }
        return null;
    }

    /** 取 Amazon 读取结果首条转 JSON；空列表返回 null（核验转 UNKNOWN） */
    private String firstOrNull(List<?> list) {
        return (list == null || list.isEmpty()) ? null : JSON.toJSONString(list.get(0));
    }

    private String buildRequestLog(AdvBatchItem item) {
        JSONObject o = new JSONObject();
        o.put("entityType", item.getEntityType());
        o.put("campaignId", item.getCampaignId());
        o.put("adgroupId", item.getAdgroupId());
        o.put("keywordId", item.getKeywordId());
        o.put("targetField", item.getTargetField());
        o.put("targetValue", item.getTargetValue());
        return o.toJSONString();
    }
}
