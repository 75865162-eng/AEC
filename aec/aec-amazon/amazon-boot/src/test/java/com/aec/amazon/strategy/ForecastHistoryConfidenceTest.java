package com.aec.amazon.strategy;

import com.aec.amazon.strategy.engine.DemandForecastEngine;
import com.aec.amazon.strategy.pojo.entity.ProductDemandForecast;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 需求预测置信度单测（v1.3.0 口径：只衡量输入数据完备度）：
 *   - 当前窗口齐备 + 历史同窗口三月齐全 → HIGH
 *   - 历史缺任一月 / 未取得 → MEDIUM（不报 NEEDS_DATA、不改 forecast）
 *   - 无目标权重 → LOW；低基数只标 lowBaseRisk（权重系数仍按 1~10 倍），不再把置信度打成 LOW
 *   - 无有效月销量基准 → NEEDS_DATA（没有预测，不是低置信度）
 */
public class ForecastHistoryConfidenceTest {

    private final DemandForecastEngine engine = new DemandForecastEngine();

    /** 构造当前窗口齐备、非低基数的输入 */
    private ProductDemandForecast base() {
        ProductDemandForecast f = new ProductDemandForecast();
        f.setSalesToday(30);
        f.setSalesSeven(210);
        f.setSalesFifteen(450);
        f.setSalesMonth(900); // 日均30 >= 30，非低基数
        f.setMode(DemandForecastEngine.MODE_BASE_MONTH);
        f.setTargetWeight(BigDecimal.valueOf(100)); // 有目标权重，非 noTargetWeight
        return f;
    }

    @Test
    public void all_present_with_history_complete_is_HIGH() {
        ProductDemandForecast f = base();
        engine.evaluate(f, null, 11, false, false, BigDecimal.ZERO, true);
        assertEquals(DemandForecastEngine.CONF_HIGH, f.getConfidence(),
                "当前窗口齐备且历史同窗口齐全 → HIGH");
        assertNotNull(f.getForecast30(), "缺历史不应报错/NEEDS_DATA，forecast 必须仍在");
    }

    @Test
    public void history_missing_degrades_to_MEDIUM() {
        ProductDemandForecast f = base();
        engine.evaluate(f, null, 11, false, false, BigDecimal.ZERO, false);
        assertEquals(DemandForecastEngine.CONF_MEDIUM, f.getConfidence(),
                "历史同窗口缺任一月 → MEDIUM");
        assertNotNull(f.getForecast30(), "降级不影响预测数值，只降置信度");
    }

    @Test
    public void history_null_degrades_to_MEDIUM() {
        ProductDemandForecast f = base();
        engine.evaluate(f, null, 11, false, false, BigDecimal.ZERO, null);
        assertEquals(DemandForecastEngine.CONF_MEDIUM, f.getConfidence(),
                "未取得历史同窗口数据(null) → 最多 MEDIUM");
    }

    @Test
    public void low_base_is_risk_flag_not_low_confidence() {
        ProductDemandForecast f = base();
        f.setSalesMonth(10); // < 30 → 低基数
        engine.evaluate(f, null, 11, false, false, BigDecimal.ZERO, true); // 历史齐全
        assertEquals(DemandForecastEngine.CONF_HIGH, f.getConfidence(),
                "低基数是独立风险标记，数据完备仍应 HIGH");
        assertTrue(Boolean.TRUE.equals(f.getLowBaseRisk()));
        // 权重用法统一：低基数不拦截权重系数，targetWeight/baseWeight 仍按 1~10 倍计算
        ProductDemandForecast g = new ProductDemandForecast();
        g.setSalesMonth(10);
        g.setMode(DemandForecastEngine.MODE_BASE_MONTH);
        g.setTargetWeight(BigDecimal.valueOf(50));
        g.setBaseWeight(BigDecimal.valueOf(10));
        engine.evaluate(g, null, 11, false, false, BigDecimal.ZERO, true);
        assertEquals(0, g.getNaturalForecast().compareTo(new BigDecimal("50.00")),
                "低基数时权重仍按 50÷10=5 倍计算：基准需求10×5=50");
    }

    @Test
    public void low_base_with_missing_history_is_MEDIUM() {
        ProductDemandForecast f = base();
        f.setSalesMonth(10);
        engine.evaluate(f, null, 11, false, false, BigDecimal.ZERO, false);
        assertEquals(DemandForecastEngine.CONF_MEDIUM, f.getConfidence(),
                "低基数 + 历史缺失 → 数据完备度降为 MEDIUM");
        assertTrue(Boolean.TRUE.equals(f.getLowBaseRisk()));
    }

    @Test
    public void no_month_sales_is_NEEDS_DATA_not_LOW() {
        ProductDemandForecast f = base();
        f.setSalesMonth(0);
        engine.evaluate(f, null, 11, false, false, BigDecimal.ZERO, true);
        assertEquals(DemandForecastEngine.CONF_NEEDS_DATA, f.getConfidence(),
                "无月销量基准 → NEEDS_DATA（没有预测，不是低置信度）");
        assertNull(f.getForecast30());
    }

    @Test
    public void no_target_weight_takes_precedence_over_history() {
        ProductDemandForecast f = base();
        engine.evaluate(f, null, 11, false, false, BigDecimal.ZERO, true); // 历史齐全但下面清掉权重
        // 用无权重输入重算：sw=null 且 f.targetWeight 未设
        ProductDemandForecast g = base();
        g.setTargetWeight(null);
        engine.evaluate(g, null, 11, false, false, BigDecimal.ZERO, true);
        assertEquals(DemandForecastEngine.CONF_LOW, g.getConfidence(),
                "无目标权重优先于历史完整性 → LOW");
    }
}
