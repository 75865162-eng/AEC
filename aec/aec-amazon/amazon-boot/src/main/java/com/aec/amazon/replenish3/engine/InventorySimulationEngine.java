package com.aec.amazon.replenish3.engine;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * P3 逐日库存模拟引擎（无状态纯计算，可单测）。
 *
 * <p>口径（P0-P4 规划 7.6 / 5.4）：</p>
 * <ol>
 *   <li>按天分配销量（日均 = 30天预测/30），按每批预计到货日加入库存，模拟 90~180 天。</li>
 *   <li>在途按到货时间计算：晚于需求发生时间的在途不得提前抵扣（只有到货日<=当日才加入）。</li>
 *   <li>提前发现：首次断货日、模拟期最低预计库存、缺口量；双向预警（断货/冗余）。</li>
 *   <li>覆盖口径分离：FBA可售覆盖 vs 总供给覆盖，不混用。</li>
 *   <li>无有效销量 → NEEDS_DATA，不除零、不补零。</li>
 * </ol>
 */
@Component
public class InventorySimulationEngine {

    public static final String CALC_VERSION = "v1.0.0-p3-simulation";

    public static final String A_STOCKOUT = "STOCKOUT";
    public static final String A_OVERSTOCK = "OVERSTOCK";
    public static final String A_NONE = "NONE";
    public static final String A_NEEDS_DATA = "NEEDS_DATA";

    // 冗余判定：模拟期末库存仍 > 目标月数对应需求 → 冗余
    static final BigDecimal OVERSTOCK_MONTHS = new BigDecimal("3.5");

    /**
     * 逐日模拟结果。
     */
    public static class SimResult {
        public Integer firstStockoutDay;   // 距今天数（第几天开始为负），null=不断货
        public Integer minProjectedQty;    // 期内最低预计库存（可为负）
        public Integer endQty;             // 期末预计库存
        public BigDecimal gapQty;          // 缺口量（目标覆盖内短缺，正数）
        public String alertType;           // STOCKOUT/OVERSTOCK/NONE/NEEDS_DATA
        public String reason;
        public String simulationJson;      // 逐日明细 JSON
        public BigDecimal dailySales;
    }

    /**
     * 逐日模拟。
     *
     * @param fbaAvailable 当前 FBA 可售
     * @param forecast30   30 天需求预测（作为日均基准 = forecast30/30）
     * @param arrivals     到货批次：Map&lt;到货距今天数, 数量&gt;（key=第几天到货，<=当日即加入）
     * @param days         模拟天数（90~180）
     * @param targetMonths 目标覆盖月数（用于冗余判定与缺口量）
     */
    public SimResult simulate(Integer fbaAvailable, BigDecimal forecast30,
                              Map<Integer, Integer> arrivals, int days, BigDecimal targetMonths) {
        SimResult r = new SimResult();
        if (days < 1) days = 90;
        int simDays = Math.min(days, 180);

        // 无有效需求 → NEEDS_DATA，不除零
        if (forecast30 == null || forecast30.compareTo(BigDecimal.ZERO) <= 0) {
            r.alertType = A_NEEDS_DATA;
            r.reason = "NEEDS_DATA: 无有效需求预测,无法模拟";
            r.simulationJson = "[]";
            return r;
        }

        BigDecimal daily = forecast30.divide(BigDecimal.valueOf(30), 4, RoundingMode.HALF_UP);
        r.dailySales = daily;
        int qty = fbaAvailable == null ? 0 : fbaAvailable;
        int minQty = qty;
        Integer firstOutDay = null;
        StringBuilder json = new StringBuilder("[");
        // 目标覆盖总量 = 日均 × 30 × 目标月数
        BigDecimal targetQty = daily.multiply(BigDecimal.valueOf(30)).multiply(targetMonths);

        for (int d = 1; d <= simDays; d++) {
            // 到货：仅当到货日 <= 当日才加入（晚于需求日的在途不提前抵扣）
            if (arrivals != null) {
                Integer in = arrivals.get(d);
                if (in != null) qty += in;
            }
            // 当日销量扣减（四舍五入到件，模拟用整数库存）
            int sell = daily.setScale(0, RoundingMode.HALF_UP).intValue();
            qty -= sell;
            if (qty < minQty) minQty = qty;
            if (qty < 0 && firstOutDay == null) firstOutDay = d;
            if (d > 1) json.append(",");
            json.append("{\"day\":").append(d)
                .append(",\"arrive\":").append(arrivals == null || arrivals.get(d) == null ? 0 : arrivals.get(d))
                .append(",\"sell\":").append(sell)
                .append(",\"qty\":").append(qty).append("}");
        }
        json.append("]");

        r.firstStockoutDay = firstOutDay;
        r.minProjectedQty = minQty;
        r.endQty = qty;
        r.simulationJson = json.toString();

        // 缺口量：目标覆盖内短缺（最低点相对目标）
        BigDecimal minBd = BigDecimal.valueOf(Math.min(minQty, qty));
        if (minBd.compareTo(targetQty) < 0) {
            r.gapQty = targetQty.subtract(minBd).setScale(0, RoundingMode.HALF_UP);
        } else {
            r.gapQty = BigDecimal.ZERO;
        }

        // 双向预警：断货优先；否则期末库存远超目标 → 冗余
        if (firstOutDay != null) {
            r.alertType = A_STOCKOUT;
            r.reason = "逐日模拟第" + firstOutDay + "天预计断货,最低库存" + minQty;
        } else if (BigDecimal.valueOf(qty).compareTo(targetQty.multiply(OVERSTOCK_MONTHS)) > 0) {
            r.alertType = A_OVERSTOCK;
            r.reason = "模拟期末库存" + qty + "远超目标覆盖" + targetQty.setScale(0, RoundingMode.HALF_UP) + ",冗余风险";
        } else {
            r.alertType = A_NONE;
            r.reason = "模拟期内库存健康,最低库存" + minQty;
        }
        return r;
    }

    /** 把「到货日期」列表转成 到货天数->数量 映射（晚于模拟期的批次自动排除） */
    public Map<Integer, Integer> buildArrivals(Date today, List<Arrival> arrivalList) {
        Map<Integer, Integer> map = new HashMap<>();
        if (arrivalList == null) return map;
        long todayMs = today.getTime();
        for (Arrival a : arrivalList) {
            if (a == null || a.date == null || a.qty == null || a.qty <= 0) continue;
            int day = (int) ((a.date.getTime() - todayMs) / 86400000L);
            if (day < 1) continue; // 已到货的在 FBA可售 里，避免重复
            map.merge(day, a.qty, Integer::sum);
        }
        return map;
    }

    /** 到货批次 */
    public static class Arrival {
        public Date date;
        public Integer qty;
        public Arrival(Date date, Integer qty) { this.date = date; this.qty = qty; }
    }
}
