package com.aec.amazon.strategy;

import com.aec.amazon.strategy.engine.DemandForecastEngine;
import com.aec.amazon.strategy.pojo.entity.ProductDemandForecast;
import com.aec.amazon.replenish3.engine.ReplenishScenarioEngine;
import com.aec.amazon.replenish3.pojo.entity.ProductReplenishScenario;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * D6/任务书 3.6 冻结口径单测：forecast60/90 沿用 forecast30，不做 ×2/×3 线性放大。
 *
 * <p>改动动因：旧版引擎把 30 天需求 ×2/×3 当作 60/90 天"真实需求"，会误导补货决策；
 * 真正跨月需求由 P3 InventorySimulationEngine 的 simulationDays(90~180) 逐日模拟驱动，
 * 与 forecast60/90 字段无关（全仓确认无 get 消费者）。</p>
 */
public class ForecastNoAmplifyTest {

    private final DemandForecastEngine demand = new DemandForecastEngine();
    private final ReplenishScenarioEngine scenario = new ReplenishScenarioEngine();

    private static int cmp(String a, BigDecimal b) {
        return new BigDecimal(a).compareTo(b);
    }

    /** P1 需求预测：正常销量非低基数，60/90 必须等于 30，不得为 ×2/×3 */
    @Test
    public void demand_60_90_equal_30_no_amplify() {
        ProductDemandForecast f = new ProductDemandForecast();
        f.setSalesToday(20);
        f.setSalesSeven(210);   // 日均30
        f.setSalesFifteen(450); // 日均30
        f.setSalesMonth(900);   // 非低基数(>=30)
        f.setMode(DemandForecastEngine.MODE_BASE_MONTH);
        // 无季节权重 → factor=1，natural=baseDemand
        demand.evaluate(f, null, 1, false, false, BigDecimal.ZERO, null);

        assertNotNull(f.getForecast30());
        assertEquals(0, cmp("1", BigDecimal.ONE)); // sanity
        assertEquals(0, f.getForecast60().compareTo(f.getForecast30()),
                "forecast60 必须等于 forecast30（不放大）");
        assertEquals(0, f.getForecast90().compareTo(f.getForecast30()),
                "forecast90 必须等于 forecast30（不放大）");
        assertTrue(DemandForecastEngine.CALC_VERSION.startsWith("v1.1.0")
                        || DemandForecastEngine.CALC_VERSION.startsWith("v1.2.0")
                        || DemandForecastEngine.CALC_VERSION.startsWith("v1.3.0")
                        || DemandForecastEngine.CALC_VERSION.startsWith("v1.4.0"),
                "版本应为 v1.1.0+（冻结不放大口径），v1.3.0 置信度与低基数解耦，v1.4.0 权重比1~10倍");
    }

    /** P1 需求预测：带广告增量时，60/90 同样沿用含广告的 30 日总需求 */
    @Test
    public void demand_60_90_include_ad_once() {
        ProductDemandForecast f = new ProductDemandForecast();
        f.setSalesMonth(900);
        f.setMode(DemandForecastEngine.MODE_BASE_MONTH);
        demand.evaluate(f, null, 1, false, false, new BigDecimal("50"), null);

        assertEquals(0, f.getForecast60().compareTo(f.getForecast30()));
        assertEquals(0, f.getForecast90().compareTo(f.getForecast30()));
        // 总需求 = 自然 + 广告增量，广告增量只计一次
        assertEquals(0, f.getForecast30().compareTo(
                f.getNaturalForecast().add(f.getAdIncremental())));
    }

    /** P3 三场景：BASE 场景 60/90 沿用 30，不放大 */
    @Test
    public void scenario_60_90_equal_30_no_amplify() {
        ProductReplenishScenario s = new ProductReplenishScenario();
        s.setScenario(ReplenishScenarioEngine.S_BASE);
        scenario.evaluate(s, new BigDecimal("300"), new BigDecimal("50"), "HIGH", false);

        assertEquals(0, s.getForecast60().compareTo(s.getForecast30()));
        assertEquals(0, s.getForecast90().compareTo(s.getForecast30()));
        assertTrue(ReplenishScenarioEngine.CALC_VERSION.startsWith("v1.1.0"));
    }

    /** P3 增长场景：系数放大只作用于 30 日基准，60/90 仍沿用放大后的 30 日值，不再二次×2/×3 */
    @Test
    public void scenario_growth_60_90_no_second_amplify() {
        ProductReplenishScenario s = new ProductReplenishScenario();
        s.setScenario(ReplenishScenarioEngine.S_GROWTH);
        scenario.evaluate(s, new BigDecimal("300"), new BigDecimal("50"), "HIGH", false);

        // 30日 = 300*1.15 + 50*1.15 = 402.5
        assertEquals(0, cmp("402.5", s.getForecast30()));
        // 若为旧口径，60日=805、90日=1207.5；新口径必须沿用 402.5
        assertEquals(0, cmp("402.5", s.getForecast60()));
        assertEquals(0, cmp("402.5", s.getForecast90()));
    }
}
