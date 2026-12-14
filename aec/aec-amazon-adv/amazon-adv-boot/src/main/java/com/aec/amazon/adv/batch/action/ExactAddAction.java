package com.aec.amazon.adv.batch.action;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;

import com.alibaba.fastjson.JSONObject;

/** 搜索词转精准（EXACT）加词动作：既有行为的策略化封装，语义不变 */
public class ExactAddAction implements AutoKeywordAction {

    @Override
    public String code() { return "EXACT_ADD"; }

    @Override
    public JSONObject buildKeyword(Map<String, Object> view, BigInteger campaignid,
                                   BigInteger adgroupid, BigDecimal bid) {
        JSONObject kw = new JSONObject();
        String keywordText = String.valueOf(view.get("queryText")).trim();
        kw.put("keywordtext", keywordText);
        kw.put("matchtype", "EXACT");
        kw.put("bid", bid);
        kw.put("campaignid", campaignid);
        kw.put("adgroupid", adgroupid);
        kw.put("state", "ENABLED");
        return kw;
    }
}
