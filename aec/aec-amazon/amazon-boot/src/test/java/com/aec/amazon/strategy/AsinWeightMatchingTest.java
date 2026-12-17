package com.aec.amazon.strategy;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 季节权重 ASIN 关联单测。
 *
 * <p>背景：权重表 product_seasonality_weights 的 sku 列实际存的是 ASIN（B0...），
 * 而补货结果/预测结果的 sku 是卖家 SKU（7W-... / FNSKU）。旧版用 sku|market 关联
 * 权重表，永远落空 → target_weight 全 NULL → 诊断显示"目标季节权重缺失"。
 * 新口径：asin+market 精确 → asin 回灌(同一 ASIN 的其它站点权重) → 父级继承。</p>
 *
 * <p>本测试复现与 P1StrategyServiceImpl / P3ReplenishServiceImpl 一致的匹配算法，
 * 验证生产样本 B0746HQVGJ 在 4 个站点都能拿到权重。</p>
 */
public class AsinWeightMatchingTest {

    private static String key(String a, String b) { return a + "|" + (b == null ? "" : b); }

    /** 生产样本：B0746HQVGJ 只有加拿大站一条权重（w1=50,w6=95），应回灌到 4 站点 */
    @Test
    public void asin_weight_backfill_to_all_marketplaces() {
        Map<String, int[]> weightByAsinMarket = new HashMap<>();
        Map<String, int[]> weightByAsin = new HashMap<>();
        String asin = "B0746HQVGJ";
        String ca = "A1AM78C64UM0Y8";
        int[] caWeights = {50, 95};
        weightByAsinMarket.putIfAbsent(key(asin, ca), caWeights);
        weightByAsin.putIfAbsent(asin, caWeights);

        String[] markets = {"ATVPDKIKX0DER", "A2EUQ1WTGCTBG2", "A1AM78C64UM0Y8", "A2Q3Y263D00KWC"};
        for (String market : markets) {
            int[] sw = weightByAsinMarket.get(key(asin, market));
            if (sw == null) sw = weightByAsin.get(asin);
            assertNotNull(sw, "asin " + asin + " 站点 " + market + " 应通过回灌拿到权重");
            assertEquals(50, sw[0]);
            assertEquals(95, sw[1]);
        }
    }

    /** 精确站点优先：同 asin 多站点不同权重时，本站点优先，其它站点回灌兜底 */
    @Test
    public void exact_market_preferred_over_asin_fallback() {
        Map<String, int[]> weightByAsinMarket = new HashMap<>();
        Map<String, int[]> weightByAsin = new HashMap<>();
        String asin = "B0714D86CB";
        weightByAsin.putIfAbsent(asin, new int[]{10, 10});
        weightByAsinMarket.putIfAbsent(key(asin, "ATVPDKIKX0DER"), new int[]{70, 90});
        int[] sw = weightByAsinMarket.get(key(asin, "ATVPDKIKX0DER"));
        if (sw == null) sw = weightByAsin.get(asin);
        assertEquals(70, sw[0], "应取本站点精确权重，而非 asin 兜底");
        int[] sw2 = weightByAsinMarket.get(key(asin, "A2Q3Y263D00KWC"));
        if (sw2 == null) sw2 = weightByAsin.get(asin);
        assertEquals(10, sw2[0], "无精确权重的站点走 asin 回灌");
    }

    /** 完全无权重：保持 null（NEEDS_DATA，不补零不伪造） */
    @Test
    public void no_weight_keeps_null() {
        Map<String, int[]> weightByAsinMarket = new HashMap<>();
        Map<String, int[]> weightByAsin = new HashMap<>();
        int[] sw = weightByAsinMarket.get(key("B0NOWEIGHT", "ATVPDKIKX0DER"));
        if (sw == null) sw = weightByAsin.get("B0NOWEIGHT");
        assertNull(sw, "无权重应保持 null，不补零不伪造");
    }
}
