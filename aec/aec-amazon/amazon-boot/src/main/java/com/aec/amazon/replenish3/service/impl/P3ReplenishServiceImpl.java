package com.aec.amazon.replenish3.service.impl;

import com.aec.amazon.replenish3.engine.InventorySimulationEngine;
import com.aec.amazon.replenish3.engine.ReplenishAdviceEngine;
import com.aec.amazon.replenish3.engine.ReplenishScenarioEngine;
import com.aec.amazon.replenish3.mapper.P3ReplenishMapper;
import com.aec.amazon.replenish3.pojo.entity.ProductReplenishScenario;
import com.aec.amazon.replenish3.service.IP3ReplenishService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * P3 智能补货服务实现。
 *
 * <p>重算流程：读 t_replenish_result + product_demand_forecasts + seasonality_weights 真实源
 * → 对每 SKU 生成三场景（保守/基准/增长）→ 逐日库存模拟（在途按到货日）→ 最晚发货日 + 旺季联动
 * → 幂等写 product_replenish_scenarios。全程新旧并存，dryRun 默认只算不写。</p>
 */
@Service("p3ReplenishService")
@RequiredArgsConstructor
public class P3ReplenishServiceImpl implements IP3ReplenishService {

    @Resource
    private P3ReplenishMapper mapper;
    @Resource
    private ReplenishScenarioEngine scenarioEngine;
    @Resource
    private InventorySimulationEngine simEngine;
    @Resource
    private ReplenishAdviceEngine adviceEngine;

    private static final String[] SCENARIOS = {
            ReplenishScenarioEngine.S_CONSERVATIVE,
            ReplenishScenarioEngine.S_BASE,
            ReplenishScenarioEngine.S_GROWTH
    };

    @Override
    public List<ProductReplenishScenario> queryScenarios(String sku, String scenario, String alertType, Integer limit) {
        int lim = limit == null || limit <= 0 ? 200 : Math.min(limit, 1000);
        return mapper.selectScenarios(sku, scenario, alertType, lim);
    }

    @Override
    public List<Map<String, Object>> countByAlert() {
        return mapper.countByAlert();
    }

    @Override
    public Map<String, Object> recalculate(boolean dryRun, int simulationDays, BigDecimal targetMonths) {
        long t0 = System.currentTimeMillis();
        int simDays = simulationDays < 30 ? 90 : Math.min(simulationDays, 180);
        BigDecimal targetM = targetMonths == null || targetMonths.compareTo(BigDecimal.ZERO) <= 0
                ? BigDecimal.valueOf(3) : targetMonths;
        int targetMonth = java.time.LocalDate.now().getMonthValue();

        // ---- 读真实源 ----
        List<Map<String, Object>> replenish = mapper.selectReplenishSource();
        Map<String, Map<String, Object>> forecastMap = new HashMap<>();
        for (Map<String, Object> f : mapper.selectForecastSource()) {
            forecastMap.put(key(str(f.get("sku")), str(f.get("marketplaceid"))), f);
        }
        // 季节权重索引（按 ASIN 关联）：权重表 sku 实为 ASIN，补货结果 sku 是卖家 SKU，
        // 用 sku 关联永远落空。策略：asin+站点精确 → asin 回灌(同 asin 其它站点) → 父级。
        Map<String, Map<String, Object>> weightByAsinMarket = new HashMap<>();
        Map<String, Map<String, Object>> weightByAsin = new HashMap<>();
        Map<String, Map<String, Object>> parentWeightMap = new HashMap<>();
        for (Map<String, Object> w : mapper.selectWeights()) {
            String asin = str(w.get("asin"));
            String wSku = str(w.get("sku"));
            String keyAsin = asin.isEmpty() ? wSku : asin;
            weightByAsinMarket.putIfAbsent(key(keyAsin, str(w.get("marketplaceid"))), w);
            weightByAsin.putIfAbsent(keyAsin, w);
            if (isTrue(w.get("isParent"))) {
                parentWeightMap.put(keyAsin, w);
            }
        }
        // 到货批次索引：sku+market -> [ (到货日, 数量) ]
        Map<String, List<InventorySimulationEngine.Arrival>> arrivalMap = new HashMap<>();
        Date today = new Date();
        for (Map<String, Object> a : mapper.selectArrivals()) {
            java.sql.Date d = toDate(a.get("arriveDate"));
            Integer q = toInt(a.get("qty"));
            if (d == null || q == null || q <= 0) continue;
            String k = key(str(a.get("sku")), str(a.get("marketplaceid")));
            arrivalMap.computeIfAbsent(k, x -> new ArrayList<>()).add(new InventorySimulationEngine.Arrival(d, q));
        }

        int scanned = 0, written = 0, needsData = 0, stockout = 0, overstock = 0;
        Map<String, Integer> scenarioCount = new LinkedHashMap<>();

        for (Map<String, Object> r : replenish) {
            String sku = str(r.get("sku"));
            if (sku.isEmpty()) continue;
            String market = str(r.get("marketplaceid"));
            scanned++;

            Map<String, Object> fc = forecastMap.get(key(sku, market));
            BigDecimal natural = fc == null ? null : toDec(fc.get("naturalForecast"));
            BigDecimal adInc = fc == null ? null : toDec(fc.get("adIncremental"));
            String confidence = fc == null ? "LOW" : str(fc.get("confidence"));
            boolean lowBase = fc != null && isTrue(fc.get("lowBaseRisk"));

            // 季节权重：asin+站点精确 → asin 回灌 → 父级继承 → 阶段判定 lambda
            String asin = str(r.get("asin"));
            String keyAsin = asin.isEmpty() ? sku : asin;
            Map<String, Object> w = weightByAsinMarket.get(key(keyAsin, market));
            if (w == null) w = weightByAsin.get(keyAsin);
            if (w == null) w = parentWeightMap.get(keyAsin);
            final Map<String, Object> fw = w;
            java.util.function.IntFunction<Integer> weightOf = m -> fw == null ? null : toInt(fw.get("w" + m));
            String phase = adviceEngine.seasonPhase(targetMonth, weightOf);
            Integer targetWeight = weightOf.apply(targetMonth);

            // 到货批次（晚于需求日不提前抵扣，由引擎按天过滤）
            List<InventorySimulationEngine.Arrival> arrivals = arrivalMap.get(key(sku, market));
            Map<Integer, Integer> arrivalByDay = simEngine.buildArrivals(today, arrivals);
            Integer fba = toInt(r.get("fbaAvailable"));
            Integer leadDays = toInt(r.get("leadDays"));
            String leadDetail = str(r.get("leadDetail"));
            java.sql.Date stockoutDate = toDate(r.get("stockoutDate"));
            // 有效在途（确认在途：shipped + received + working，按到货日已进入模拟，此处仅用于补货量扣减）
            Integer inbound = nzInt(r.get("fbaInboundShipped")) + nzInt(r.get("fbaInboundReceived")) + nzInt(r.get("fbaInboundWorking"));

            for (String scenario : SCENARIOS) {
                ProductReplenishScenario s = new ProductReplenishScenario();
                s.setSku(sku); s.setAsin(str(r.get("asin"))); s.setMarketplaceid(market);
                s.setShopid(parseLong(r.get("shopid"))); s.setGroupid(parseLong(r.get("groupid")));
                s.setScenario(scenario);
                s.setSeasonPhase(phase);
                s.setTargetMonth(targetMonth);
                s.setTargetWeight(targetWeight);
                s.setSimulationDays(simDays);
                s.setCalcTime(new Date());

                // 1) 三场景需求
                scenarioEngine.evaluate(s, natural, adInc, confidence, lowBase);
                scenarioCount.merge(scenario, 1, Integer::sum);

                // 2) 逐日模拟（用场景 forecast30 作为日均基准）
                // P2：叠加历史同期系数（复用生产主引擎写入结果表的 hist_coef，口径一致、不重复计算）
                BigDecimal daily = s.getForecast30();
                double histCoef = toDouble(r.get("histCoef"));
                if (histCoef > 0 && Math.abs(histCoef - 1.0) > 1e-9 && daily != null) {
                    daily = daily.multiply(BigDecimal.valueOf(histCoef)).setScale(4, java.math.RoundingMode.HALF_UP);
                    String prev = s.getReason();
                    s.setReason((prev == null ? "" : prev + " / ") + "历史同期叠加系数×" + histCoef);
                }
                InventorySimulationEngine.SimResult sim = simEngine.simulate(
                        fba, daily, arrivalByDay, simDays, targetM);
                s.setFirstStockoutDay(sim.firstStockoutDay);
                s.setFirstStockoutDate(sim.firstStockoutDay == null ? null
                        : plusDays(today, sim.firstStockoutDay));
                s.setMinProjectedQty(sim.minProjectedQty);
                s.setGapQty(sim.gapQty);
                s.setDailySales(sim.dailySales);
                s.setSimulationJson(sim.simulationJson);

                // 预警：引擎报警优先；NEEDS_DATA 场景保留引擎结果
                if (!"NEEDS_DATA".equals(sim.alertType)) {
                    s.setAlertType(sim.alertType);
                    String prev = s.getReason();
                    s.setReason(prev == null || prev.contains("NEEDS_DATA") ? sim.reason : prev + " / " + sim.reason);
                }

                // 3) 补货量 + 最晚发货日（断货日取模拟结果优先，其次源断货日）
                adviceEngine.fillAdvice(s, sim.dailySales, fba, inbound, targetM, 7);
                Date effectiveStockout = sim.firstStockoutDay == null ? stockoutDate : s.getFirstStockoutDate();
                adviceEngine.fillLatestShipDate(s, effectiveStockout, leadDays, leadDetail);

                boolean nd = "NEEDS_DATA".equals(s.getAlertType()) || "NEEDS_DATA".equals(sim.alertType);
                if (nd) needsData++;
                if (InventorySimulationEngine.A_STOCKOUT.equals(s.getAlertType())) stockout++;
                if (InventorySimulationEngine.A_OVERSTOCK.equals(s.getAlertType())) overstock++;

                if (!dryRun) {
                    mapper.upsertScenario(s);
                    written++;
                }
            }
        }

        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("dryRun", dryRun);
        stat.put("simulationDays", simDays);
        stat.put("targetMonths", targetM);
        stat.put("scenarioVersion", ReplenishScenarioEngine.CALC_VERSION);
        stat.put("simulationVersion", InventorySimulationEngine.CALC_VERSION);
        stat.put("adviceVersion", ReplenishAdviceEngine.CALC_VERSION);
        stat.put("scanned", scanned);
        stat.put("written", written);
        stat.put("needsData", needsData);
        stat.put("stockout", stockout);
        stat.put("overstock", overstock);
        stat.put("scenarioCount", scenarioCount);
        stat.put("elapsedMs", System.currentTimeMillis() - t0);
        return stat;
    }

    @Override
    public Map<String, Object> simulateOne(String sku, String marketplaceid, int simulationDays) {
        List<Map<String, Object>> replenish = mapper.selectReplenishSource();
        Map<String, Object> hit = null;
        for (Map<String, Object> r : replenish) {
            if (sku.equals(str(r.get("sku"))) && (marketplaceid == null || marketplaceid.isEmpty()
                    || marketplaceid.equals(str(r.get("marketplaceid"))))) { hit = r; break; }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (hit == null) { out.put("found", false); return out; }
        out.put("found", true);
        out.put("sku", sku);

        // 精确匹配 sku+market；market 为空则按 sku 匹配任意站点，优先取有有效 natural 的行
        Map<String, Object> fc = null;
        boolean exact = marketplaceid != null && !marketplaceid.isEmpty();
        for (Map<String, Object> f : mapper.selectForecastSource()) {
            if (!sku.equals(str(f.get("sku")))) continue;
            if (exact && !marketplaceid.equals(str(f.get("marketplaceid")))) continue;
            fc = f;
            if (toDec(f.get("naturalForecast")) != null) break; // 取到有效值即停
        }
        BigDecimal natural = fc == null ? null : toDec(fc.get("naturalForecast"));
        BigDecimal ad = fc == null ? BigDecimal.ZERO : toDec(fc.get("adIncremental"));
        BigDecimal base = natural == null ? null : natural.add(ad == null ? BigDecimal.ZERO : ad);

        List<InventorySimulationEngine.Arrival> arrivals = new ArrayList<>();
        Date today = new Date();
        for (Map<String, Object> a : mapper.selectArrivals()) {
            if (sku.equals(str(a.get("sku")))) {
                java.sql.Date d = toDate(a.get("arriveDate"));
                Integer q = toInt(a.get("qty"));
                if (d != null && q != null) arrivals.add(new InventorySimulationEngine.Arrival(d, q));
            }
        }
        Map<Integer, Integer> byDay = simEngine.buildArrivals(today, arrivals);
        int days = simulationDays < 30 ? 90 : Math.min(simulationDays, 180);
        InventorySimulationEngine.SimResult sim = simEngine.simulate(
                toInt(hit.get("fbaAvailable")), base, byDay, days, BigDecimal.valueOf(3));
        out.put("baseForecast30", base);
        out.put("firstStockoutDay", sim.firstStockoutDay);
        out.put("minProjectedQty", sim.minProjectedQty);
        out.put("gapQty", sim.gapQty);
        out.put("alertType", sim.alertType);
        out.put("reason", sim.reason);
        out.put("simulationJson", sim.simulationJson);
        return out;
    }

    // ===== 工具 =====
    private String key(String sku, String market) { return sku + "|" + (market == null ? "" : market); }
    private String str(Object o) { return o == null ? "" : o.toString().trim(); }
    private Long parseLong(Object o) { try { return o == null ? null : Long.parseLong(o.toString().trim()); } catch (Exception e) { return null; } }
    private Integer toInt(Object o) { try { return o == null ? null : ((Number) o).intValue(); } catch (Exception e) { return null; } }
    private int nzInt(Object o) { Integer v = toInt(o); return v == null ? 0 : v; }
    /** MySQL tinyint(1)/bit(1) 可能被映射为 Boolean/Number/String，统一判定真假 */
    private boolean isTrue(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Number) return ((Number) o).intValue() != 0;
        return "1".equals(o.toString().trim()) || "true".equalsIgnoreCase(o.toString().trim());
    }
    private BigDecimal toDec(Object o) {
        if (o == null) return null;
        try { return new BigDecimal(o.toString()); } catch (Exception e) { return null; }
    }
    private double toDouble(Object o) {
        if (o == null) return 1.0;
        try { return ((Number) o).doubleValue(); }
        catch (Exception e) { try { return Double.parseDouble(o.toString()); } catch (Exception ignore) { return 1.0; } }
    }
    private java.sql.Date toDate(Object o) {
        if (o instanceof java.sql.Date) return (java.sql.Date) o;
        if (o instanceof java.util.Date) return new java.sql.Date(((java.util.Date) o).getTime());
        if (o instanceof CharSequence) {
            try { return java.sql.Date.valueOf(o.toString().trim().substring(0, 10)); } catch (Exception ignore) {}
        }
        return null;
    }
    private java.util.Date plusDays(java.util.Date d, int days) {
        Calendar c = Calendar.getInstance(); c.setTime(d); c.add(Calendar.DATE, days); return c.getTime();
    }
}
