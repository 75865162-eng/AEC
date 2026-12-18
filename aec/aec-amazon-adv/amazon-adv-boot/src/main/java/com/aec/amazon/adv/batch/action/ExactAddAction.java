package com.aec.amazon.adv.batch.action;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;

import com.alibaba.fastjson.JSONObject;

/** 搜索词加词动作（精准 EXACT / 词组 PHRASE / 广泛 BROAD 共用，匹配方式由构造参数决定） */
public class ExactAddAction implements AutoKeywordAction {

    private final String matchType;

    public ExactAddAction() { this("EXACT"); }

    public ExactAddAction(String matchType) {
        String mt = matchType == null ? "" : matchType.trim().toUpperCase();
        this.matchType = ("PHRASE".equals(mt) || "BROAD".equals(mt)) ? mt : "EXACT";
    }

    @Override
    public String code() { return matchType + "_ADD"; }

    @Override
    public JSONObject buildKeyword(Map<String, Object> view, BigInteger campaignid,
                                   BigInteger adgroupid, BigDecimal bid) {
        JSONObject kw = new JSONObject();
        String keywordText = String.valueOf(view.get("queryText")).trim();
        kw.put("keywordtext", keywordText);
        kw.put("matchtype", matchType);
        kw.put("bid", bid);
        kw.put("campaignid", campaignid);
        kw.put("adgroupid", adgroupid);
        kw.put("state", "ENABLED");
        return kw;
    }
}
