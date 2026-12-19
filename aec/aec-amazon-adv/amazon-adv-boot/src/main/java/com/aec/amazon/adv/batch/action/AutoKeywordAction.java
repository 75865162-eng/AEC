package com.aec.amazon.adv.batch.action;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;

import com.alibaba.fastjson.JSONObject;

/**
 * 自动加词动作策略（P3 动作层解耦）。
 *
 * 已落地加词动作：EXACT_ADD / PHRASE_ADD / BROAD_ADD（按匹配方式区分）；
 * 其余动作类型预留枚举与策略接口，不臆造未实现的行为——未实现的动作在 resolve 时明确抛出。
 */
public interface AutoKeywordAction {

    /** 动作类型编码 */
    String code();

    /** 把一条候选（view + 规则竞价）构建为写 Amazon 的关键词参数 */
    JSONObject buildKeyword(Map<String, Object> view, BigInteger campaignid,
                            BigInteger adgroupid, BigDecimal bid);

    /** 按 code 解析策略；未知/未实现动作抛出，不臆造 */
    static AutoKeywordAction resolve(String code) {
        String c = (code == null || code.trim().isEmpty()) ? "EXACT_ADD" : code.trim();
        if ("EXACT_ADD".equals(c)) return new ExactAddAction("EXACT");
        if ("PHRASE_ADD".equals(c)) return new ExactAddAction("PHRASE");
        if ("BROAD_ADD".equals(c)) return new ExactAddAction("BROAD");
        throw new IllegalArgumentException("未实现的动作类型：" + c);
    }

    /** 已支持的动作类型（供前端展示，不列举未实现的） */
    enum Type {
        EXACT_ADD("EXACT_ADD", "搜索词转精准加词"),
        PHRASE_ADD("PHRASE_ADD", "搜索词转词组加词"),
        BROAD_ADD("BROAD_ADD", "搜索词转广泛加词")
        // 预留（未实现，不启用）：ADJUST_BID, NEGATIVE, PAUSE_KEYWORD
        ;
        private final String code;
        private final String label;
        Type(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }
    }
}
