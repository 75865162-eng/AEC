package com.aec.amazon.replenish3;

import com.aec.amazon.replenish3.engine.*;
import com.aec.amazon.replenish3.pojo.entity.ProductReplenishScenario;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** P3 三引擎核心口径单测（无 Spring 上下文，纯计算）。 */
public class P3EngineTest {

    private final ReplenishScenarioEngine scenarioEngine = new ReplenishScenarioEngine();
    private final InventorySimulationEngine simEngine = new InventorySimulationEngine();
    private final ReplenishAdviceEngine adviceEngine = new ReplenishAdviceEngine();

    // ===== 三场景 =====
    private void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期望 " + expected + " 实际 " + actual);
    }

    @Test
    public void scenario_base_equals_natural_plus_ad() {
        ProductReplenishScenario s = row("BASE");
        scenarioEngine.evaluate(s, bd("300"), bd("50"), "HIGH", false);
        assertMoney("350", s.getForecast30());
        assertMoney("300", s.getNaturalForecast30());
        assertMoney("50", s.getAdIncremental30());
    }

    @Test
    public void scenario_conservative_zero_ad_and_lower_demand() {
        ProductReplenishScenario s = row("CONSERVATIVE");
        scenarioEngine.evaluate(s, bd("300"), bd("50"), "HIGH", false);
        assertMoney("255", s.getForecast30()); // 300*0.85 + 0
        assertEquals(BigDecimal.ZERO.compareTo(s.getAdIncremental30()), 0);
    }

    @Test
    public void scenario_growth_no_repeat_ad() {
        ProductReplenishScenario s = row("GROWTH");
        // 总需求 = 自然*1.15 + 广告增量*1.15 = 345+57.5=402.5，不是 历史总销量+广告归因
        scenarioEngine.evaluate(s, bd("300"), bd("50"), "HIGH", false);
        assertMoney("345", s.getNaturalForecast30());
        assertMoney("57.5", s.getAdIncremental30());
        assertMoney("402.5", s.getForecast30());
        // 恒等式：总需求 = 自然 + 广告增量（无重复计算）
        assertEquals(0, s.getForecast30().compareTo(s.getNaturalForecast30().add(s.getAdIncremental30())));
    }

    @Test
    public void scenario_low_confidence_growth_degrades_no_amplify() {
        ProductReplenishScenario g = row("GROWTH");
        scenarioEngine.evaluate(g, bd("300"), bd("50"), "LOW", true);
        ProductReplenishScenario b = row("BASE");
        scenarioEngine.evaluate(b, bd("300"), bd("50"), "LOW", true);
        // 低置信度：增长退化为基础，不放大
        assertEquals(0, b.getForecast30().compareTo(g.getForecast30()));
        assertMoney("300", g.getNaturalForecast30()); // 系数=1
        assertMoney("50", g.getAdIncremental30());    // 广告增量不提升
    }

    @Test
    public void scenario_needs_data_no_zero() {
        ProductReplenishScenario s = row("BASE");
        scenarioEngine.evaluate(s, null, bd("50"), "HIGH", false);
        assertNull(s.getForecast30());
        assertEquals("NEEDS_DATA", s.getAlertType());
    }

    // ===== 逐日模拟 =====
    @Test
    public void simulation_detects_stockout_day() {
        // 可售 100，日均 10，模拟60天：第10天库存=0，第11天=-10 → 首次为负第11天
        InventorySimulationEngine.SimResult r = simEngine.simulate(100, bd("300"), null, 60, bd("3"));
        assertEquals(Integer.valueOf(11), r.firstStockoutDay);
        assertEquals("STOCKOUT", r.alertType);
        assertTrue(r.minProjectedQty < 0);
    }

    @Test
    public void simulation_arrival_later_than_stockout_not_deducted_early() {
        // 可售 10，日均 10，第1天卖10=0，第2天=-10；到货在第20天 → 第2天仍断货，不因晚到货提前抵扣
        Map<Integer,Integer> arrivals = new HashMap<>();
        arrivals.put(20, 1000);
        InventorySimulationEngine.SimResult r = simEngine.simulate(10, bd("300"), arrivals, 60, bd("3"));
        assertEquals(Integer.valueOf(2), r.firstStockoutDay);
        assertEquals("STOCKOUT", r.alertType);
    }

    @Test
    public void simulation_arrival_before_stockout_prevents_stockout() {
        // 可售 10，日均10；第2天到货1000 → 不断货
        Map<Integer,Integer> arrivals = new HashMap<>();
        arrivals.put(2, 1000);
        InventorySimulationEngine.SimResult r = simEngine.simulate(10, bd("300"), arrivals, 60, bd("3"));
        assertNull(r.firstStockoutDay);
    }

    @Test
    public void simulation_overstock_alert() {
        // 可售极高，需求低 → 期末远超目标 → OVERSTOCK
        InventorySimulationEngine.SimResult r = simEngine.simulate(100000, bd("300"), null, 90, bd("3"));
        assertEquals("OVERSTOCK", r.alertType);
    }

    @Test
    public void simulation_no_demand_needs_data() {
        InventorySimulationEngine.SimResult r = simEngine.simulate(100, null, null, 90, bd("3"));
        assertEquals("NEEDS_DATA", r.alertType);
    }

    // ===== 建议：最晚发货 + 旺季 + 补货量 =====
    @Test
    public void advice_suggest_qty_and_latest_ship_date() {
        ProductReplenishScenario s = row("BASE");
        // v1.1.0 统一口径：目标=日均×(补货周期+覆盖天数+安全天数)=10×(33+30+10)=730；position=150 → suggest=580
        adviceEngine.fillAdvice(s, bd("10"), 100, 50, 33, 30, 10);
        assertEquals(Integer.valueOf(580), s.getSuggestQty());
        Date stockout = date(2027, 2, 1);
        adviceEngine.fillLatestShipDate(s, stockout, 33, "采购3+国内2+头程25+FBA3");
        assertEquals(33, s.getTotalLeadDays());
        assertNotNull(s.getLatestShipDate());
    }

    @Test
    public void advice_zero_demand_returns_null_qty() {
        ProductReplenishScenario s = row("BASE");
        adviceEngine.fillAdvice(s, null, 100, 50, 33, 30, 10);
        assertNull(s.getSuggestQty());
        assertNull(s.getTargetStock());
    }

    @Test
    public void advice_season_phases() {
        // 5月目标：4月=60,5月=70,6月=90 → 当前旺季 IN_SEASON
        assertEquals(ReplenishAdviceEngine.PH_IN, adviceEngine.seasonPhase(5, m -> m==4?60:(m==5?70:(m==6?90:100))));
        // 4月目标：3月=60,4月=60,5月=90 → 下月旺季 PRE_SEASON
        assertEquals(ReplenishAdviceEngine.PH_PRE, adviceEngine.seasonPhase(4, m -> m==5?90:60));
        // 9月目标：8月=90,9月=50 → 上月旺季回落 POST_SEASON
        assertEquals(ReplenishAdviceEngine.PH_POST, adviceEngine.seasonPhase(9, m -> m==8?90:50));
    }

    @Test
    public void advice_season_needs_data() {
        assertEquals(ReplenishAdviceEngine.PH_NEEDS_DATA, adviceEngine.seasonPhase(5, m -> null));
    }

    // helpers
    private ProductReplenishScenario row(String scenario) {
        ProductReplenishScenario s = new ProductReplenishScenario();
        s.setSku("TEST-SKU"); s.setScenario(scenario);
        return s;
    }
    private BigDecimal bd(String v) { return new BigDecimal(v); }
    private Date date(int y, int m, int d) {
        Calendar c = Calendar.getInstance(); c.clear(); c.set(y, m-1, d); return c.getTime();
    }

    @Test
    public void scenario_missing_natural_is_NEEDS_DATA_confidence() {
        ProductReplenishScenario s = new ProductReplenishScenario();
        s.setScenario(ReplenishScenarioEngine.S_BASE);
        scenarioEngine.evaluate(s, null, bd("50"), "LOW", true);
        assertEquals("NEEDS_DATA", s.getAlertType());
        assertEquals("NEEDS_DATA", s.getConfidence());
        assertNull(s.getForecast30());
    }
}
