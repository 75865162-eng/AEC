package com.aec.amazon.adv.batch.dto;

/** 广告对象匹配结果。 */
public class MatchResult {
    private boolean matched;
    private String status;      // MATCHED/NOT_FOUND/AMBIGUOUS
    private String objectId;    // 固化Amazon对象ID
    private String msg;
    private String campaignId;
    private String adgroupId;
    private String keywordId;
    private String campaignName;
    /** 匹配到的真实对象当前值，用于回填「当前状态/当前竞价/当前预算/当前默认竞价」 */
    private String stateBefore;
    private String bidBefore;
    private String budgetBefore;
    private String defaultbidBefore;

    public static MatchResult ok(String objectId) {
        MatchResult r = new MatchResult();
        r.matched = true; r.status = BatchConstants.MATCHED; r.objectId = objectId;
        return r;
    }
    public static MatchResult fail(String status, String msg) {
        MatchResult r = new MatchResult();
        r.matched = false; r.status = status; r.msg = msg;
        return r;
    }
    public boolean isMatched() { return matched; }
    public void setMatched(boolean matched) { this.matched = matched; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getObjectId() { return objectId; }
    public void setObjectId(String objectId) { this.objectId = objectId; }
    public String getMsg() { return msg; }
    public void setMsg(String msg) { this.msg = msg; }
    public String getCampaignId() { return campaignId; }
    public void setCampaignId(String campaignId) { this.campaignId = campaignId; }
    public String getAdgroupId() { return adgroupId; }
    public void setAdgroupId(String adgroupId) { this.adgroupId = adgroupId; }
    public String getKeywordId() { return keywordId; }
    public void setKeywordId(String keywordId) { this.keywordId = keywordId; }
    public String getCampaignName() { return campaignName; }
    public void setCampaignName(String campaignName) { this.campaignName = campaignName; }
    public String getStateBefore() { return stateBefore; }
    public void setStateBefore(String stateBefore) { this.stateBefore = stateBefore; }
    public String getBidBefore() { return bidBefore; }
    public void setBidBefore(String bidBefore) { this.bidBefore = bidBefore; }
    public String getBudgetBefore() { return budgetBefore; }
    public void setBudgetBefore(String budgetBefore) { this.budgetBefore = budgetBefore; }
    public String getDefaultbidBefore() { return defaultbidBefore; }
    public void setDefaultbidBefore(String defaultbidBefore) { this.defaultbidBefore = defaultbidBefore; }
}
