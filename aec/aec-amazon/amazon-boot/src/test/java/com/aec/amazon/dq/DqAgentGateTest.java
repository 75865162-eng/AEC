package com.aec.amazon.dq;

import com.aec.amazon.dq.gate.DqAgentGate;
import com.aec.amazon.p4agent.engine.PriorityConflictResolver;
import com.aec.amazon.p4agent.pojo.dto.DecisionContext;
import com.aec.amazon.p4agent.pojo.dto.ShadowDecision;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P0-6 DHC→Agent 三态闸门单测：P0 阻断 / P1 复核 / 对象隔离 / 未接入检测向后兼容。
 */
public class DqAgentGateTest {

    private final PriorityConflictResolver resolver = new PriorityConflictResolver();
    private final DqAgentGate gate = new DqAgentGate();

    /** 无 DQ 数据（闸门字段为 null）时不改变既有判定，保持向后兼容。 */
    @Test
    public void nullGateKeepsLegacyBehavior() {
        DecisionContext in = baseContext();
        ShadowDecision d = resolver.resolve(in);
        // 无任何优先级命中 → 兜底 BLOCKED（NEEDS_DATA），关键是不因闸门字段 null 抛错或误判
        assertNotNull(d.getDecisionState());
        assertTrue(d.getEvidence().containsKey("dqOpenP0Count"));
        assertNull(d.getEvidence().get("dqOpenP0Count"));
    }

    /** 未闭环 P0 问题 → BLOCKED，且优先于其它所有优先级。 */
    @Test
    public void openP0Blocks() {
        DecisionContext in = growthContext(); // 本应命中 P4 扩量
        in.setDqOpenP0Count(1);
        in.setDqOpenP1Count(3);
        in.setDqGateEvidence("PROFIT_COST_MISSING@abc");
        ShadowDecision d = resolver.resolve(in);
        assertEquals(PriorityConflictResolver.S_BLOCKED, d.getDecisionState());
        assertEquals(PriorityConflictResolver.P0, d.getPriority());
        assertTrue(d.getBlockedReason().contains("P0"));
        assertTrue(d.getConflicts().stream().anyMatch(c -> c.contains("DQ")));
        assertTrue(d.getEvidence().get("dqGateEvidence").equals("PROFIT_COST_MISSING@abc"));
    }

    /** 未闭环 P1 问题 → 即使业务命中扩量，也降为 NEEDS_REVIEW（不整站阻断）。 */
    @Test
    public void openP1DowngradesToReview() {
        DecisionContext in = growthContext(); // 无冲突的扩量 → 正常应 EXECUTABLE_DRAFT
        assertEquals(PriorityConflictResolver.S_EXECUTABLE, resolver.resolve(in).getDecisionState());

        in.setDqOpenP1Count(2);
        ShadowDecision d = resolver.resolve(in);
        assertEquals(PriorityConflictResolver.S_REVIEW, d.getDecisionState());
        assertTrue(d.getConflicts().stream().anyMatch(c -> c.contains("P1")));
    }

    /** 闸门只影响关联对象：find 按 sku|marketplace 精确匹配，sku 键兜底，无关 sku 不命中。 */
    @Test
    public void gateIsObjectScoped() {
        Map<String, DqAgentGate.GateVerdict> idx = new HashMap<>();
        idx.put("SKU-A|US", new DqAgentGate.GateVerdict(1, 0, "r@1"));
        idx.put("SKU-B", new DqAgentGate.GateVerdict(0, 2, "r@2"));

        assertNotNull(gate.find(idx, "SKU-A", "US"));     // 站点精确命中
        assertEquals(1, gate.find(idx, "SKU-A", "US").getOpenP0());
        assertNotNull(gate.find(idx, "SKU-B", "DE"));     // sku 键兜底
        assertNull(gate.find(idx, "SKU-C", "US"));        // 无关对象不命中
        assertNull(gate.find(null, "SKU-A", "US"));       // 无索引不命中
    }

    /** 一个能命中 P4 扩量且无业务冲突的最小上下文。 */
    private DecisionContext growthContext() {
        DecisionContext c = baseContext();
        c.setLifecycleTag("A_GROWTH");
        c.setHealthStatus("S_OK");
        c.setHealthTag("B_HEALTHY");
        c.setForecast30(new java.math.BigDecimal("100"));
        c.setGrossMargin(new java.math.BigDecimal("0.2"));
        c.setAdReportFresh(Boolean.TRUE);
        return c;
    }

    private DecisionContext baseContext() {
        DecisionContext c = new DecisionContext();
        c.setSku("TEST-SKU");
        c.setMarketplaceid("US");
        c.setDecisionPeriod("2026-12-13");
        return c;
    }
}
