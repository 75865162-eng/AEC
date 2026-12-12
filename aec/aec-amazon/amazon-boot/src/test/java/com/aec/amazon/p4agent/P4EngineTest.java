package com.aec.amazon.p4agent;

import com.aec.amazon.p4agent.engine.EffectLearningEngine;
import com.aec.amazon.p4agent.engine.PriorityConflictResolver;
import com.aec.amazon.p4agent.pojo.dto.DecisionContext;
import com.aec.amazon.p4agent.pojo.dto.ShadowDecision;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** P4 五级优先级 + 冲突检测 + 效果学习核心口径单测（无 Spring 上下文，纯计算）。 */
public class P4EngineTest {

    private final PriorityConflictResolver resolver = new PriorityConflictResolver();
    private final EffectLearningEngine learning = new EffectLearningEngine();

    private DecisionContext ctx() {
        DecisionContext c = new DecisionContext();
        c.setSku("SKU-1"); c.setMarketplaceid("ATVPDKIKX0DER"); c.setDecisionPeriod("2026-12-11");
        c.setGrossMargin(new BigDecimal("0.25"));
        c.setForecast30(new BigDecimal("100"));
        c.setHealthStatus("S_OK");
        c.setForecastConfidence("HIGH");
        return c;
    }

    // ===== P0 门禁最高优先级 =====
    @Test
    public void p0_data_stale_blocks_everything() {
        DecisionContext c = ctx();
        c.setDataStale(true);
        c.setHealthStatus("S_OUT"); // 即使断货，P0 门禁也最高
        ShadowDecision d = resolver.resolve(c);
        assertEquals(PriorityConflictResolver.S_BLOCKED, d.getDecisionState());
        assertEquals(PriorityConflictResolver.P0, d.getPriority());
        assertTrue(d.getShadow());
    }

    @Test
    public void p0_manual_lock_blocks() {
        DecisionContext c = ctx();
        c.setManuallyLocked(true);
        ShadowDecision d = resolver.resolve(c);
        assertEquals(PriorityConflictResolver.S_BLOCKED, d.getDecisionState());
        assertTrue(d.getBlockedReason().contains("锁定"));
    }

    // ===== P1 断货覆盖 P4 扩量（核心纠偏）=====
    @Test
    public void p1_stockout_overrides_growth() {
        DecisionContext c = ctx();
        c.setLifecycleTag("A_GROWTH");
        c.setHealthStatus("S_OUT");
        ShadowDecision d = resolver.resolve(c);
        assertEquals(PriorityConflictResolver.P1, d.getPriority());
        assertEquals(PriorityConflictResolver.A_CONTROL_SALES, d.getAction());
        assertTrue(d.getAdGoal().contains("控制销售"));
    }

    @Test
    public void p1_ship_urgent_triggers_protection() {
        DecisionContext c = ctx();
        c.setFirstStockoutDay(5);
        ShadowDecision d = resolver.resolve(c);
        assertEquals(PriorityConflictResolver.P1, d.getPriority());
    }

    // ===== P2 清库存守利润底线 =====
    @Test
    public void p2_clear_stock_with_bad_acos_flags_conflict() {
        DecisionContext c = ctx();
        c.setStrategyTag("C_CLEAR_STOCK");
        c.setAcos7(new BigDecimal("0.9"));
        ShadowDecision d = resolver.resolve(c);
        assertEquals(PriorityConflictResolver.P2, d.getPriority());
        assertEquals(PriorityConflictResolver.A_CLEAR_STOCK, d.getAction());
        assertTrue(d.getConflicts().stream().anyMatch(x -> x.contains("ACOS严重亏损")));
    }

    // ===== P3 控成本 =====
    @Test
    public void p3_negative_margin_protects_profit() {
        DecisionContext c = ctx();
        c.setGrossMargin(new BigDecimal("-0.1"));
        ShadowDecision d = resolver.resolve(c);
        assertEquals(PriorityConflictResolver.P3, d.getPriority());
        assertEquals(PriorityConflictResolver.A_PROTECT_PROFIT, d.getAction());
    }

    // ===== P4 扩量 =====
    @Test
    public void p4_growth_produces_executable_draft_when_no_conflict() {
        DecisionContext c = ctx();
        c.setLifecycleTag("A_MATURE");
        ShadowDecision d = resolver.resolve(c);
        assertEquals(PriorityConflictResolver.P4, d.getPriority());
        // 无冲突 + 数据充分 → EXECUTABLE_DRAFT（仍是草稿，非自动执行）
        assertEquals(PriorityConflictResolver.S_EXECUTABLE, d.getDecisionState());
        assertTrue(d.getShadow());
    }

    @Test
    public void p4_low_base_conflict_downgrades_to_review() {
        DecisionContext c = ctx();
        c.setLifecycleTag("A_MATURE");
        c.setLowBaseRisk(true); // E04 低基数冲突
        ShadowDecision d = resolver.resolve(c);
        assertEquals(PriorityConflictResolver.S_REVIEW, d.getDecisionState());
        assertTrue(d.getConflicts().stream().anyMatch(x -> x.contains("低基数")));
    }

    // ===== 数据真实性：全缺失 BLOCKED，不臆造 =====
    @Test
    public void all_key_data_missing_blocks_without_fabrication() {
        DecisionContext c = new DecisionContext();
        c.setSku("SKU-X"); c.setDecisionPeriod("2026-12-11");
        ShadowDecision d = resolver.resolve(c);
        assertEquals(PriorityConflictResolver.S_BLOCKED, d.getDecisionState());
        assertNull(d.getAdGoal());
        assertNull(d.getReplenishGoal());
        assertEquals(0, d.getDraftActions().size());
    }

    // ===== 决策 ID 稳定防重复（E14）=====
    @Test
    public void decision_id_stable_for_same_context() {
        DecisionContext a = ctx();
        DecisionContext b = ctx();
        assertEquals(resolver.buildDecisionId(a), resolver.buildDecisionId(b));
        b.setDecisionPeriod("2026-12-12");
        assertNotEquals(resolver.buildDecisionId(a), resolver.buildDecisionId(b));
    }

    @Test
    public void decision_id_differs_by_rule_version_scope() {
        DecisionContext a = ctx();
        DecisionContext b = ctx();
        b.setMarketplaceid("A1PA6795UKMFR9");
        assertNotEquals(resolver.buildDecisionId(a), resolver.buildDecisionId(b));
    }

    // ===== 效果学习：小样本保护 + 偏差方向 + 不放大 =====
    @Test
    public void learning_small_sample_returns_needs_data() {
        Map<String, Object> r = learning.forecastBias(
                Arrays.asList(new BigDecimal("100"), new BigDecimal("100")),
                Arrays.asList(new BigDecimal("110"), new BigDecimal("90")));
        assertEquals(Boolean.TRUE, r.get("needsData"));
    }

    @Test
    public void learning_detects_systematic_underestimate() {
        List<BigDecimal> f = new ArrayList<>(), a = new ArrayList<>();
        for (int i = 0; i < 10; i++) { f.add(new BigDecimal("100")); a.add(new BigDecimal("120")); }
        Map<String, Object> r = learning.forecastBias(f, a);
        assertEquals(Boolean.FALSE, r.get("needsData"));
        assertEquals(0, new BigDecimal("0.2").compareTo((BigDecimal) r.get("meanBias")));
    }

    @Test
    public void learning_weight_calibration_never_auto_applies() {
        Map<String, Object> r = learning.weightCalibration(50, new BigDecimal("0.5"), 10, false);
        assertEquals(Boolean.FALSE, r.get("autoApplied"));
        assertEquals(Boolean.TRUE, r.get("keepHistoryVersion"));
        assertEquals(Boolean.TRUE, r.get("needsReview"));
        int sw = (Integer) r.get("suggestWeight");
        assertTrue(sw > 50 && sw <= 65, "单次调整≤30%，上限65，实际=" + sw); // 50*1.3=65
    }

    @Test
    public void learning_low_base_never_amplifies_weight() {
        Map<String, Object> r = learning.weightCalibration(20, new BigDecimal("2.0"), 100, true);
        assertEquals(20, r.get("suggestWeight")); // 低基数保持原值
        assertTrue(((String) r.get("reason")).contains("禁止权重放大"));
    }

    @Test
    public void learning_zero_forecast_skipped_no_divide_by_zero() {
        Map<String, Object> r = learning.forecastBias(
                Arrays.asList(new BigDecimal("0"), new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("100")),
                Arrays.asList(new BigDecimal("50"), new BigDecimal("110"), new BigDecimal("90"), new BigDecimal("105"), new BigDecimal("95"), new BigDecimal("100")));
        assertEquals(Boolean.FALSE, r.get("needsData"));
        assertEquals(5, r.get("sampleCount")); // 预测为0的样本被跳过
    }
}
