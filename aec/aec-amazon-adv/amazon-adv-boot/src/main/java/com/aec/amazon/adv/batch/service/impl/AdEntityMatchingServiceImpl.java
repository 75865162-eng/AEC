package com.aec.amazon.adv.batch.service.impl;

import java.math.BigInteger;
import java.util.List;

import org.springframework.stereotype.Service;

import com.aec.amazon.adv.batch.dto.BatchConstants;
import com.aec.amazon.adv.batch.dto.MatchResult;
import com.aec.amazon.adv.batch.dto.RawRow;
import com.aec.amazon.adv.batch.service.IAdEntityMatchingService;
import com.aec.amazon.adv.sp.pojo.AmzAdvCampaigns;
import com.aec.amazon.adv.sp.pojo.AmzAdvAdgroups;
import com.aec.amazon.adv.sp.pojo.AmzAdvKeywords;
import com.aec.amazon.adv.sp.service.IAmzAdvCampaignService;
import com.aec.amazon.adv.sp.service.IAmzAdvAdGroupService;
import com.aec.amazon.adv.sp.service.IAmzAdvKeywordsService;

import jakarta.annotation.Resource;
import tk.mybatis.mapper.entity.Example;

/**
 * 广告对象匹配（第一期SP）。
 * 策略：①有Amazon ID则精确匹配；②无ID用组合字段反查（profile+层级名称+关键词+匹配类型）；
 * ③命中0=NOT_FOUND，命中>1=AMBIGUOUS（绝不自动选取），命中1=MATCHED并固化ID。
 */
@Service
public class AdEntityMatchingServiceImpl implements IAdEntityMatchingService {

    @Resource private IAmzAdvCampaignService campaignService;
    @Resource private IAmzAdvAdGroupService adGroupService;
    @Resource private IAmzAdvKeywordsService keywordService;

    @Override
    public MatchResult match(RawRow row) {
        String entity = detectEntity(row);
        if (entity == null) {
            return MatchResult.fail(BatchConstants.MATCH_NOT_FOUND, "无法识别对象类型(需填对象类型或关键词/广告组/活动字段)");
        }
        try {
            if (BatchConstants.ENTITY_CAMPAIGN.equals(entity)) return matchCampaign(row);
            if (BatchConstants.ENTITY_ADGROUP.equals(entity))  return matchAdGroup(row);
            if (BatchConstants.ENTITY_KEYWORD.equals(entity))   return matchKeyword(row);
        } catch (NumberFormatException e) {
            return MatchResult.fail(BatchConstants.MATCH_NOT_FOUND, "ID格式非法：" + e.getMessage());
        } catch (Exception e) {
            return MatchResult.fail(BatchConstants.MATCH_NOT_FOUND, "匹配异常：" + e.getMessage());
        }
        return MatchResult.fail(BatchConstants.MATCH_NOT_FOUND, "不支持的对象类型");
    }

    /** 推断对象类型：显式字段优先，否则按最细粒度字段推断 */
    private String detectEntity(RawRow row) {
        String explicit = upper(row.get(BatchConstants.F_ENTITY_TYPE));
        if ("CAMPAIGN".equals(explicit) || "活动".equals(explicit)) return BatchConstants.ENTITY_CAMPAIGN;
        if ("ADGROUP".equals(explicit) || "广告组".equals(explicit)) return BatchConstants.ENTITY_ADGROUP;
        if ("KEYWORD".equals(explicit) || "KEYWORD_TARGET".equals(explicit) || "关键词".equals(explicit))
            return BatchConstants.ENTITY_KEYWORD;
        // 按字段推断（优先级：关键词 > 广告组 > 活动）
        if (row.has(BatchConstants.F_KEYWORD_ID) || row.has(BatchConstants.F_KEYWORD_TEXT)) {
            return BatchConstants.ENTITY_KEYWORD;
        }
        if (row.has(BatchConstants.F_ADGROUP_ID) || row.has(BatchConstants.F_ADGROUP_NAME)) {
            return BatchConstants.ENTITY_ADGROUP;
        }
        if (row.has(BatchConstants.F_CAMPAIGN_ID) || row.has(BatchConstants.F_CAMPAIGN_NAME)) {
            return BatchConstants.ENTITY_CAMPAIGN;
        }
        return null;
    }

    private MatchResult matchCampaign(RawRow row) {
        String id = row.get(BatchConstants.F_CAMPAIGN_ID);
        Example ex = new Example(AmzAdvCampaigns.class);
        Example.Criteria c = ex.createCriteria();
        if (notBlank(id)) {
            c.andEqualTo("campaignid", new BigInteger(id.trim()));
        } else {
            String name = row.get(BatchConstants.F_CAMPAIGN_NAME);
            if (!notBlank(name)) return MatchResult.fail(BatchConstants.MATCH_NOT_FOUND, "缺少活动ID或活动名称");
            c.andEqualTo("name", name.trim());
        }
        if (notBlank(row.get(BatchConstants.F_PROFILE))) {
            c.andEqualTo("profileid", new BigInteger(row.get(BatchConstants.F_PROFILE).trim()));
        }
        List<AmzAdvCampaigns> list = campaignService.selectByExample(ex);
        MatchResult r = resolve(list.size(),
                list.size() == 1 && list.get(0).getCampaignid() != null ? list.get(0).getCampaignid().toString() : null,
                "广告活动", id);
        if (r.isMatched()) {
            AmzAdvCampaigns camp = list.get(0);
            r.setCampaignId(r.getObjectId());
            r.setCampaignName(camp.getName());
            // 回填真实当前值（表格未填「当前状态/当前预算」时供预览展示）
            r.setStateBefore(camp.getState());
            if (camp.getDailybudget() != null) r.setBudgetBefore(camp.getDailybudget().toString());
        }
        return r;
    }

    private MatchResult matchAdGroup(RawRow row) {
        String id = row.get(BatchConstants.F_ADGROUP_ID);
        Example ex = new Example(AmzAdvAdgroups.class);
        Example.Criteria c = ex.createCriteria();
        if (notBlank(id)) {
            c.andEqualTo("adgroupid", new BigInteger(id.trim()));
        } else {
            String name = row.get(BatchConstants.F_ADGROUP_NAME);
            String campaignName = row.get(BatchConstants.F_CAMPAIGN_NAME);
            if (!notBlank(name)) return MatchResult.fail(BatchConstants.MATCH_NOT_FOUND, "缺少广告组ID或广告组名称");
            c.andEqualTo("name", name.trim());
            if (notBlank(campaignName)) {
                // 通过活动名反查campaignid再缩小范围
                List<AmzAdvCampaigns> cs = campaignService.selectByExample(campaignExampleByName(campaignName, row));
                if (cs.size() == 1) c.andEqualTo("campaignid", cs.get(0).getCampaignid());
                else if (cs.size() > 1) return MatchResult.fail(BatchConstants.MATCH_AMBIGUOUS, "活动名称命中多条：" + campaignName);
            }
        }
        if (notBlank(row.get(BatchConstants.F_PROFILE))) {
            c.andEqualTo("profileid", new BigInteger(row.get(BatchConstants.F_PROFILE).trim()));
        }
        List<AmzAdvAdgroups> list = adGroupService.selectByExample(ex);
        MatchResult r = resolve(list.size(),
                list.size() == 1 && list.get(0).getAdgroupid() != null ? list.get(0).getAdgroupid().toString() : null,
                "广告组", id);
        if (r.isMatched()) {
            AmzAdvAdgroups ag = list.get(0);
            r.setAdgroupId(r.getObjectId());
            if (ag.getCampaignid() != null) r.setCampaignId(ag.getCampaignid().toString());
            r.setMsg(ag.getName()); // 借msg回传广告组名，供预览展示
            // 回填真实当前值
            r.setStateBefore(ag.getState());
            if (ag.getDefaultbid() != null) r.setDefaultbidBefore(ag.getDefaultbid().toString());
        }
        return r;
    }

    private MatchResult matchKeyword(RawRow row) {
        String id = row.get(BatchConstants.F_KEYWORD_ID);
        Example ex = new Example(AmzAdvKeywords.class);
        Example.Criteria c = ex.createCriteria();
        if (notBlank(id)) {
            c.andEqualTo("keywordid", new BigInteger(id.trim()));
        } else {
            String text = row.get(BatchConstants.F_KEYWORD_TEXT);
            if (!notBlank(text)) return MatchResult.fail(BatchConstants.MATCH_NOT_FOUND, "缺少关键词ID或关键词文本");
            c.andEqualTo("keywordtext", text.trim());
            String mt = row.get(BatchConstants.F_MATCH_TYPE);
            if (notBlank(mt)) c.andEqualTo("matchtype", normalizeMatchType(mt));
            // 层级路径消歧：活动名+广告组名
            String agName = row.get(BatchConstants.F_ADGROUP_NAME);
            if (notBlank(agName)) {
                List<AmzAdvAdgroups> ags = adGroupService.selectByExample(adgroupExampleByName(agName, row));
                if (ags.size() == 1) c.andEqualTo("adgroupid", ags.get(0).getAdgroupid());
                else if (ags.size() > 1) return MatchResult.fail(BatchConstants.MATCH_AMBIGUOUS, "广告组名称命中多条：" + agName);
            }
        }
        if (notBlank(row.get(BatchConstants.F_PROFILE))) {
            c.andEqualTo("profileid", new BigInteger(row.get(BatchConstants.F_PROFILE).trim()));
        }
        List<AmzAdvKeywords> list = keywordService.selectByExample(ex);
        MatchResult r = resolve(list.size(),
                list.size() == 1 && list.get(0).getKeywordid() != null ? list.get(0).getKeywordid().toString() : null,
                "关键词", id);
        if (r.isMatched()) {
            AmzAdvKeywords kw = list.get(0);
            r.setKeywordId(r.getObjectId());
            if (kw.getAdgroupid() != null) r.setAdgroupId(kw.getAdgroupid().toString());
            if (kw.getCampaignid() != null) r.setCampaignId(kw.getCampaignid().toString());
            // 回填真实当前值——核心：表格没填「当前竞价/当前状态」也能在预览显示
            r.setStateBefore(kw.getState());
            if (kw.getBid() != null) r.setBidBefore(kw.getBid().toString());
        }
        return r;
    }

    private Example campaignExampleByName(String name, RawRow row) {
        Example ex = new Example(AmzAdvCampaigns.class);
        Example.Criteria c = ex.createCriteria().andEqualTo("name", name.trim());
        if (notBlank(row.get(BatchConstants.F_PROFILE))) {
            c.andEqualTo("profileid", new BigInteger(row.get(BatchConstants.F_PROFILE).trim()));
        }
        return ex;
    }

    private Example adgroupExampleByName(String name, RawRow row) {
        Example ex = new Example(AmzAdvAdgroups.class);
        Example.Criteria c = ex.createCriteria().andEqualTo("name", name.trim());
        if (notBlank(row.get(BatchConstants.F_PROFILE))) {
            c.andEqualTo("profileid", new BigInteger(row.get(BatchConstants.F_PROFILE).trim()));
        }
        return ex;
    }

    /** 命中数判定：0=NOT_FOUND，1=MATCHED(固化ID)，>1=AMBIGUOUS */
    private MatchResult resolve(int count, String objectId, String label, String usedId) {
        if (count == 0) return MatchResult.fail(BatchConstants.MATCH_NOT_FOUND, label + "未找到匹配对象");
        if (count > 1) return MatchResult.fail(BatchConstants.MATCH_AMBIGUOUS, label + "命中" + count + "条，不自动选取，请补充ID");
        if (objectId == null) return MatchResult.fail(BatchConstants.MATCH_NOT_FOUND, label + "匹配对象ID为空");
        return MatchResult.ok(objectId);
    }

    private String normalizeMatchType(String raw) {
        String v = raw.trim().toUpperCase();
        if (v.contains("精准") || "EXACT".equals(v)) return "exact";
        if (v.contains("词组") || v.contains("短语") || "PHRASE".equals(v)) return "phrase";
        return "broad";
    }

    private boolean notBlank(String s) { return s != null && !s.trim().isEmpty(); }
    private String upper(String s) { return s == null ? "" : s.trim().toUpperCase(); }
}
