package com.aec.amazon.strategy;

import com.aec.amazon.strategy.engine.DemandForecastEngine;
import com.aec.amazon.strategy.pojo.entity.ProductDemandForecast;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 置信度纳入"去年同窗口销量"单测（2026-12-17 用户定稿口径）：
 *   - 当前窗口齐备 + 历史同窗口三月齐全 → HIGH
 *   - 历史缺任一月 / 未取得 → MEDIUM（不报 NEEDS_DATA、不改 forecast）
 *   - 低基数 / 无目标权重仍优先 LOW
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
    public void low_base_takes_precedence_over_history() {
        ProductDemandForecast f = base();
        f.setSalesMonth(10); // < 30 → 低基数
        engine.evaluate(f, null, 11, false, false, BigDecimal.ZERO, true); // 即使历史齐全
        assertEquals(DemandForecastEngine.CONF_LOW, f.getConfidence(),
                "低基数优先于历史完整性 → LOW");
        assertTrue(Boolean.TRUE.equals(f.getLowBaseRisk()));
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
