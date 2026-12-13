package com.aec.amazon.p4agent.service.impl;

import com.aec.amazon.dq.gate.DqAgentGate;
import com.aec.amazon.p4agent.engine.EffectLearningEngine;
import com.aec.amazon.p4agent.engine.PriorityConflictResolver;
import com.aec.amazon.p4agent.mapper.P4AgentMapper;
import com.aec.amazon.p4agent.pojo.dto.DecisionContext;
import com.aec.amazon.p4agent.pojo.dto.ShadowDecision;
import com.aec.amazon.p4agent.pojo.entity.AgentDecisionEvidence;
import com.aec.amazon.p4agent.pojo.entity.AgentDecisionRecord;
import com.aec.amazon.p4agent.service.IP4AgentService;
import com.alibaba.fastjson.JSON;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * P4 Agent 影子决策服务实现。
 *
 * <p>每日编排：读 t_profit_result_v2 / product_strategy_tags / product_inventory_health /
 * product_demand_forecasts / product_replenish_scenarios / t_product_in_adv 真实源
 * → 按 sku|market 装配 DecisionContext → PriorityConflictResolver 五级优先级判定
 * → 幂等写 agent_decision_records + agent_decision_evidence。dryRun 默认只算不写。</p>
 *
 * <p>安全底线：全程只产出 SHADOW 草稿，不写亚马逊、不下采购单、不改经营规则。
 * 人工否决只改状态留痕，不触发规则自改。</p>
 */
@Service("p4AgentService")
@RequiredArgsConstructor
public class P4AgentServiceImpl implements IP4AgentService {

    @Resource private P4AgentMapper mapper;
    @Resource private PriorityConflictResolver resolver;
    @Resource private EffectLearningEngine learning;
    @Resource private DqAgentGate dqAgentGate;

    private static final String CALC_VERSION = "v1.0.0-p4-shadow";

    @Override
    public ShadowDecision decide(String sku, String marketplaceid, String period) {
        String p = period == null || period.isEmpty() ? today() : period;
        Map<String, Map<String, Object>> idx = buildIndex(5000);
        DecisionContext ctx = buildContext(sku, marketplaceid, p, indexed(idx, sku, marketplaceid), idx, funnelMap());
        // P0-6：注入 DHC 数据质量闸门（仅关联对象命中，影子决策保持不写库）
        applyDqGate(ctx, sku, marketplaceid, dqAgentGate.loadGateIndex());
        return resolver.resolve(ctx);
    }

    @Override
    public Map<String, Object> runDaily(boolean dryRun, String period, Integer limit) {
        long t0 = System.currentTimeMillis();
        String p = period == null || period.isEmpty() ? today() : period;
        int lim = limit == null || limit <= 0 ? 200 : Math.min(limit, 2000);

        // ---- 读真实源并建索引（一次读全，避免 N+1）----
        Map<String, Map<String, Object>> idx = buildIndex(lim);
        Map<String, Map<String, Object>> adv = funnelMap();
        // P0-6：DHC 闸门索引一次加载，按对象注入（避免逐 SKU 查询数据库）
        Map<String, DqAgentGate.GateVerdict> dqGate = dqAgentGate.loadGateIndex();

        int scanned = 0, written = 0, exec = 0, review = 0, blocked = 0;
        Map<String, Integer> priorityCount = new LinkedHashMap<>();

        for (Map<String, Object> base : mapper.selectDecisionSource(lim)) {
            String sku = str(base.get("sku"));
            if (sku.isEmpty()) continue;
            String market = str(base.get("marketplaceid"));
            scanned++;

            DecisionContext ctx = buildContext(sku, market, p, base, idx, adv);
            applyDqGate(ctx, sku, market, dqGate);
            ShadowDecision d = resolver.resolve(ctx);

            switch (d.getDecisionState() == null ? "" : d.getDecisionState()) {
                case PriorityConflictResolver.S_EXECUTABLE: exec++; break;
                case PriorityConflictResolver.S_REVIEW: review++; break;
                default: blocked++; break;
            }
            priorityCount.merge(d.getPriority(), 1, Integer::sum);

            if (!dryRun) {
                writeRecord(d, ctx);
                writeEvidence(d, ctx);
                written++;
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("shadow", true);
        out.put("dryRun", dryRun);
        out.put("period", p);
        out.put("scanned", scanned);
        out.put("written", written);
        out.put("executableDraft", exec);
        out.put("needsReview", review);
        out.put("blocked", blocked);
        out.put("priorityCount", priorityCount);
        out.put("note", "影子模式：只产出草稿与留痕，不写亚马逊、不下采购单、不改经营规则；全面启用须另行授权");
        out.put("costMs", System.currentTimeMillis() - t0);
        return out;
    }

    @Override
    public List<AgentDecisionRecord> queryRecords(String state, String priority, String period, Integer limit) {
        int lim = limit == null || limit <= 0 ? 200 : Math.min(limit, 1000);
        return mapper.selectRecords(state, priority, period, lim);
    }

    @Override
    public Map<String, Object> kpi(String period) {
        String p = period == null || period.isEmpty() ? today() : period;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("period", p);
        out.put("byState", mapper.kpiByState(p));
        out.put("byPriority", mapper.kpiByPriority(p));
        // 今日提醒：从决策记录取断货保护/扩量/旺季机会计数
        out.put("alerts", buildAlerts(p));
        out.put("note", "KPI 来自影子决策留痕；非'改了多少次广告'指标");
        return out;
    }

    @Override
    public Map<String, Object> reject(String decisionId, String reason) {
        int n = mapper.rejectDecision(decisionId, reason == null ? "" : reason);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decisionId", decisionId);
        out.put("updated", n);
        out.put("note", "人工否决只改状态留痕，反馈用于优化但不改经营规则");
        return out;
    }

    @Override
    public Map<String, Object> learning(Integer limit) {
        int lim = limit == null || limit <= 0 ? 500 : Math.min(limit, 5000);
        List<Map<String, Object>> samples = mapper.selectFeedbackSamples(lim);
        List<BigDecimal> fc = new ArrayList<>(), ac = new ArrayList<>();
        for (Map<String, Object> s : samples) {
            BigDecimal f = toDec(s.get("forecastValue")), a = toDec(s.get("actualValue"));
            if (f != null && a != null) { fc.add(f); ac.add(a); }
        }
        Map<String, Object> bias = learning.forecastBias(fc, ac);
        // 权重校准建议：仅在有偏差时给出候选，不自动生效
        Map<String, Object> calib = learning.weightCalibration(
                100, (BigDecimal) bias.get("meanBias"),
                bias.get("sampleCount") == null ? 0 : (Integer) bias.get("sampleCount"), false);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("forecastBias", bias);
        out.put("weightCalibration", calib);
        out.put("sampleRows", samples.size());
        out.put("autoApplied", false);
        out.put("note", "效果学习只产出建议并保留历史版本，不自动改规则、不放大预算/采购");
        return out;
    }

    // ===== P0-6 DQ 数据质量闸门 =====
    /**
     * 将监测中心未闭环问题投影到决策上下文。无命中时字段保持 null（不触发门禁，向后兼容）；
     * 命中时仅作用于该对象，P0→BLOCKED、P1→NEEDS_REVIEW，由 PriorityConflictResolver 判定。
     */
    private void applyDqGate(DecisionContext ctx, String sku, String market,
                             Map<String, DqAgentGate.GateVerdict> gateIndex) {
        DqAgentGate.GateVerdict v = dqAgentGate.find(gateIndex, sku, market);
        if (v == null) return;
        ctx.setDqOpenP0Count(v.getOpenP0());
        ctx.setDqOpenP1Count(v.getOpenP1());
        ctx.setDqGateEvidence(v.getEvidence());
    }

    // ===== 数据装配 =====
    /** 按 sku|market 合并行字段：已存在的字段不覆盖（保留 SQL 排序的第一条真实值） */
    private void mergeRows(Map<String, Map<String, Object>> idx, List<Map<String, Object>> rows) {
        for (Map<String, Object> row : rows) {
            String k = key(str(row.get("sku")), str(row.get("marketplaceid")));
            if (k.equals("|")) continue;
            Map<String, Object> exist = idx.computeIfAbsent(k, x -> new LinkedHashMap<>());
            for (Map.Entry<String, Object> e : row.entrySet()) exist.putIfAbsent(e.getKey(), e.getValue());
        }
    }

    /** 读多张真实源表，按 sku|market 建索引 */
    private Map<String, Map<String, Object>> buildIndex(int limit) {
        Map<String, Map<String, Object>> idx = new HashMap<>();
        // 统一 merge：每个源按 sku|market 合并字段，字段已存在则不覆盖（SQL 已按最新排序，取第一条真实值）
        mergeRows(idx, mapper.selectProfitSource());   // P0 利润
        mergeRows(idx, mapper.selectHealthSource());   // P1 库存健康
        mergeRows(idx, mapper.selectForecastSource()); // P1 需求预测
        // 标签：一个 sku|market|dimension 多行，聚合成 tag_A / tag_B / tag_C ...（同维度取第一条）
        for (Map<String, Object> t : mapper.selectTags()) {
            String k = key(str(t.get("sku")), str(t.get("marketplaceid")));
            Map<String, Object> row = idx.computeIfAbsent(k, x -> new LinkedHashMap<>());
            row.putIfAbsent("tag_" + str(t.get("dimension")), str(t.get("tagCode")));
            if (isTrue(t.get("locked"))) row.put("tagLocked", Boolean.TRUE);
        }
        return idx;
    }

    private DecisionContext buildContext(String sku, String market, String period,
                                         Map<String, Object> base,
                                         Map<String, Map<String, Object>> idx,
                                         Map<String, Map<String, Object>> adv) {
        DecisionContext c = new DecisionContext();
        c.setSku(sku);
        c.setMarketplaceid(market);
        c.setDecisionPeriod(period);
        Map<String, Object> row = base == null ? new LinkedHashMap<>() : base;
        // 合并索引行（不覆盖已有非空 base 值）
        Map<String, Object> ix = idx.get(key(sku, market));
        if (ix != null) for (Map.Entry<String, Object> e : ix.entrySet()) {
            if (row.get(e.getKey()) == null) row.put(e.getKey(), e.getValue());
        }

        c.setAsin(str(row.get("asin")));
        c.setShopid(parseLong(row.get("shopid")));
        c.setSellerAccountId(parseLong(row.get("sellerAccountId")));
        // P0 利润
        c.setGrossMargin(toDec(row.get("grossMargin")));
        c.setProfitCompleteness(toDec(row.get("profitCompleteness")));
        BigDecimal profit = toDec(row.get("grossProfit"));
        c.setUnitContributionProfit(profit);
        // P1 标签/健康/预测
        c.setLifecycleTag(str(row.get("tag_A")));
        c.setHealthTag(str(row.get("tag_B")));
        c.setStrategyTag(str(row.get("tag_C")));
        c.setHealthStatus(str(row.get("healthStatus")));
        c.setForecastConfidence(str(row.get("forecastConfidence")));
        c.setLowBaseRisk(isTrue(row.get("lowBaseRisk")));
        c.setForecast30(toDec(row.get("forecast30")));
        c.setReplenishAlert(str(row.get("replenishAlert")));
        c.setFirstStockoutDay(toInt(row.get("firstStockoutDay")));
        c.setSeasonPhase(str(row.get("seasonPhase")));
        // 断货紧迫：最晚发货日已过期 / 首次断货≤7天
        boolean shipUrgent = (toInt(row.get("firstStockoutDay")) != null && toInt(row.get("firstStockoutDay")) <= 7)
                || isPastDate(row.get("latestShipDate"));
        c.setShipUrgent(shipUrgent);
        // 人工锁定
        c.setManuallyLocked(isTrue(row.get("tagLocked")));
        // 数据门禁 P0 仅针对"明确过期/无权限"；数据不足走引擎 NEEDS_DATA 降级，不误伤为 BLOCKED。
        // 当前源表无明确过期时间戳信号，保持 false；广告报表新鲜度单独由 adReportFresh 控制。
        c.setDataStale(Boolean.FALSE);
        // P2 广告漏斗
        Map<String, Object> fm = adv.get(sku);
        if (fm != null) {
            c.setAcos7(toDec(fm.get("acos7")));
            c.setCtr7(toDec(fm.get("ctr7")));
            c.setAdSpend7(toDec(fm.get("adSpend7")));
            c.setAdImpressions7(toLong(fm.get("adImpressions7")));
            // 漏斗表无独立订单数字段，按数据真实性红线保持 null，不拿销售额冒充订单数
            c.setAdOrders7(null);
            c.setAdReportFresh(isFresh(fm.get("lastupdate")));
        } else {
            c.setAdReportFresh(Boolean.FALSE); // 无广告数据视为未更新，暂停广告动作
        }
        // CVR 无独立字段，不臆造，保持 null
        return c;
    }

    private Map<String, Map<String, Object>> funnelMap() {
        Map<String, Map<String, Object>> m = new HashMap<>();
        for (Map<String, Object> f : mapper.selectAdvFunnel()) {
            m.put(str(f.get("sku")), f);
        }
        return m;
    }

    private Map<String, Object> indexed(Map<String, Map<String, Object>> idx, String sku, String market) {
        return idx.get(key(sku, market));
    }

    private List<Map<String, Object>> buildAlerts(String period) {
        // 今日提醒：基于已落库影子决策分布（断货保护/扩量/旺季）
        List<Map<String, Object>> alerts = new ArrayList<>();
        List<AgentDecisionRecord> recs = mapper.selectRecords(null, null, period, 2000);
        int stockout = 0, expand = 0, season = 0;
        for (AgentDecisionRecord r : recs) {
            if (PriorityConflictResolver.P1.equals(r.getPriority())) stockout++;
            if (PriorityConflictResolver.P4.equals(r.getPriority())) expand++;
            if (r.getAnalysisNote() != null && r.getAnalysisNote().contains("旺季")) season++;
        }
        alerts.add(kv("type", "断货风险数", "count", stockout));
        alerts.add(kv("type", "扩量机会数", "count", expand));
        alerts.add(kv("type", "旺季备货临近数", "count", season));
        return alerts;
    }

    private void writeRecord(ShadowDecision d, DecisionContext c) {
        AgentDecisionRecord r = new AgentDecisionRecord();
        r.setDecisionId(d.getDecisionId());
        r.setSellerAccountId(c.getSellerAccountId());
        r.setShopid(c.getShopid());
        r.setGroupid(null);
        r.setMarketplaceid(d.getMarketplaceid());
        r.setSku(d.getSku());
        r.setAsin(d.getAsin());
        r.setDecisionPeriod(d.getDecisionPeriod());
        r.setShadow(true);
        r.setDecisionState(d.getDecisionState());
        r.setPriority(d.getPriority());
        r.setPriorityReason(d.getPriorityReason());
        r.setAction(d.getAction());
        r.setAdGoal(d.getAdGoal());
        r.setReplenishGoal(d.getReplenishGoal());
        r.setConflictsJson(JSON.toJSONString(d.getConflicts()));
        r.setBlockedReason(d.getBlockedReason());
        r.setAnalysisNote(d.getAnalysisNote());
        r.setDraftActionsJson(JSON.toJSONString(d.getDraftActions()));
        r.setRuleVersion(d.getRuleVersion());
        r.setCalcVersion(CALC_VERSION);
        r.setCalcTime(d.getCalcTime());
        r.setReviewStatus("PENDING"); // 影子草稿默认待人工审核
        mapper.upsertRecord(r);
    }

    private void writeEvidence(ShadowDecision d, DecisionContext c) {
        AgentDecisionEvidence e = new AgentDecisionEvidence();
        e.setDecisionId(d.getDecisionId());
        e.setSku(d.getSku());
        e.setMarketplaceid(d.getMarketplaceid());
        e.setDataScope((String) d.getEvidence().get("dataScope"));
        e.setDataDate(d.getDecisionPeriod());
        e.setWeightVersion("N/A"); // 季节权重表为空，按红线不臆造
        e.setInventorySnapshot(JSON.toJSONString(kv("healthStatus", c.getHealthStatus(), "replenishAlert", c.getReplenishAlert())));
        e.setArrivalBatches(null); // 无明细不臆造
        e.setForecastVersion("v1.0.0-p1-forecast");
        e.setForecastConfidence(c.getForecastConfidence());
        e.setRuleVersion(d.getRuleVersion());
        e.setCalcVersion(CALC_VERSION);
        e.setEvidenceJson(JSON.toJSONString(d.getEvidence()));
        e.setShadow(true);
        mapper.upsertEvidence(e);
    }

    // ===== 工具 =====
    private String key(String sku, String market) { return sku + "|" + (market == null ? "" : market); }
    private String str(Object o) { return o == null ? "" : o.toString().trim(); }
    private Long parseLong(Object o) { try { return o == null ? null : Long.parseLong(o.toString().trim()); } catch (Exception e) { return null; } }
    private Integer toInt(Object o) { try { return o == null ? null : ((Number) o).intValue(); } catch (Exception e) { return null; } }
    private Long toLong(Object o) { try { return o == null ? null : ((Number) o).longValue(); } catch (Exception e) { return null; } }
    private BigDecimal toDec(Object o) { if (o == null) return null; try { return new BigDecimal(o.toString()); } catch (Exception e) { return null; } }
    /** tinyint(1)/bit(1) 映射为 Boolean/Number/String 统一判定 */
    private boolean isTrue(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Number) return ((Number) o).intValue() != 0;
        return "1".equals(o.toString().trim()) || "true".equalsIgnoreCase(o.toString().trim());
    }
    private boolean isPastDate(Object o) {
        if (o == null) return false;
        try {
            java.sql.Date d = (o instanceof java.util.Date) ? new java.sql.Date(((java.util.Date) o).getTime())
                    : java.sql.Date.valueOf(o.toString().trim().substring(0, 10));
            return d.before(new java.sql.Date(System.currentTimeMillis()));
        } catch (Exception e) { return false; }
    }
    private boolean isFresh(Object o) {
        if (o == null) return false;
        try {
            java.util.Date d = (java.util.Date) o;
            long days = (System.currentTimeMillis() - d.getTime()) / 86400000L;
            return days <= 3; // 广告报表 3 天内算新鲜
        } catch (Exception e) { return false; }
    }
    private String today() { return new SimpleDateFormat("yyyy-MM-dd").format(new Date()); }
    private Map<String, Object> kv(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put(String.valueOf(pairs[i]), pairs[i + 1]);
        return m;
    }
}
