package com.aec.amazon.replenish3.service.impl;

import com.aec.amazon.replenish3.engine.InventorySimulationEngine;
import com.aec.amazon.replenish3.engine.ReplenishAdviceEngine;
import com.aec.amazon.replenish3.engine.ReplenishScenarioEngine;
import com.aec.amazon.replenish3.mapper.P3ReplenishMapper;
import com.aec.amazon.strategy.engine.SeasonWeightRatio;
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

    /** 清库存标签：命中即强制建议量=0（最高优先级红线，任何系数不可覆盖） */
    private static final java.util.Set<String> CLEARANCE_TAGS = java.util.Collections.unmodifiableSet(
            new java.util.HashSet<>(java.util.Arrays.asList("C_CLEAR", "F_CLEARANCE")));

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
    public List<Map<String, Object>> countByAlert(String scenario) {
        return mapper.countByAlert(scenario);
    }

    @Override
    public Map<String, Object> recalculate(boolean dryRun, int simulationDays, BigDecimal targetMonths) {
        long t0 = System.currentTimeMillis();
        int simDays = simulationDays < 30 ? 90 : Math.min(simulationDays, 180);
        BigDecimal targetM = targetMonths == null || targetMonths.compareTo(BigDecimal.ZERO) <= 0
                ? BigDecimal.valueOf(3) : targetMonths;
        // targetMonth 由循环内按「到货日所在月」计算，不再默认当月（季节应对到货窗口，而非当前月）
        // ---- 读真实源 ----
        List<Map<String, Object>> replenish = mapper.selectReplenishSource();
        Map<String, Map<String, Object>> forecastMap = new HashMap<>();
        for (Map<String, Object> f : mapper.selectForecastSource()) {
            forecastMap.put(key(str(f.get("sku")), str(f.get("marketplaceid"))), f);
        }
        // 经营标签索引：sku+market -> [dimension:tag_code]，用于清库存红线 / 生命周期档位
        Map<String, Map<String, String>> tagMap = new HashMap<>();
        for (Map<String, Object> t : mapper.selectTags()) {
            String k = key(str(t.get("sku")), str(t.get("marketplaceid")));
            tagMap.computeIfAbsent(k, x -> new HashMap<>())
                    .put(str(t.get("dimension")) + ":" + str(t.get("tag_code")), str(t.get("tag_code")));
        }
        // 店铺配置/规则缓存（生产单店铺，避免 N+1）
        Map<String, Map<String, Object>> cfgCache = new HashMap<>();
        Map<String, Map<String, Object>> ruleCache = new HashMap<>();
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
            // 2026-12-18 融合口径：日需求基数统一为 P0 加权日均 × 淡旺季权重比；P1 仅保留置信度供场景风控展示
            BigDecimal avgSales = toDec(r.get("avgSales"));
            Integer salesMonth = toInt(r.get("salesMonth"));
            boolean dataEnough = isTrue(r.get("dataEnough"));
            // 无预测记录按数据完备度记为 NEEDS_DATA（不是低置信度）
            String confidence = fc == null ? "NEEDS_DATA" : str(fc.get("confidence"));
            if (confidence.isEmpty()) confidence = "NEEDS_DATA";
            boolean lowBase = (salesMonth == null || salesMonth < 30) || !dataEnough
                    || (fc != null && isTrue(fc.get("lowBaseRisk")));

            // 季节权重：asin+站点精确 → asin 回灌 → 父级继承 → 阶段判定 + 权重比
            String asin = str(r.get("asin"));
            String keyAsin = asin.isEmpty() ? sku : asin;
            Map<String, Object> w = weightByAsinMarket.get(key(keyAsin, market));
            if (w == null) w = weightByAsin.get(keyAsin);
            if (w == null) w = parentWeightMap.get(keyAsin);
            final Map<String, Object> fw = w;
            java.util.function.IntFunction<Integer> weightOf = m -> fw == null ? null : toInt(fw.get("w" + m));

            // 到货批次（晚于需求日不提前抵扣，由引擎按天过滤）
            List<InventorySimulationEngine.Arrival> arrivals = arrivalMap.get(key(sku, market));
            Map<Integer, Integer> arrivalByDay = simEngine.buildArrivals(today, arrivals);
            Integer fba = toInt(r.get("fbaAvailable"));
            Integer fbaReserved = toInt(r.get("fbaReserved"));
            Integer fbaInW = toInt(r.get("fbaInboundWorking"));
            Integer fbaInS = toInt(r.get("fbaInboundShipped"));
            Integer fbaInR = toInt(r.get("fbaInboundReceived"));
            Integer leadDays = toInt(r.get("leadDays"));
            String leadDetail = str(r.get("leadDetail"));
            java.sql.Date stockoutDate = toDate(r.get("stockoutDate"));

            // ---- 店铺配置/规则（店铺级缓存）：安全天数、目标覆盖天数 ----
            String shopid = str(r.get("shopid"));
            Map<String, Object> cfg = cfgCache.computeIfAbsent(shopid, k -> mapper.selectReplenishConfig(k));
            Map<String, Object> rule = ruleCache.computeIfAbsent(shopid, k -> mapper.selectRule(k));
            boolean seasonEnabled = isTrue(cfg == null ? null : cfg.get("season_enabled"));
            int coverDays = intOr(rule, "target_cover_days", 30);
            int safetyDays = intOr(rule, "safe_days", 10);

            // 到货月 = 目标月（淡旺季权重比取到货月权重 ÷ 当前月权重）
            Date arriveDate = plusDays(today, leadDays == null ? 0 : leadDays);
            int targetMonth = monthOf(arriveDate);
            String phase = adviceEngine.seasonPhase(targetMonth, weightOf);
            Integer targetWeight = weightOf.apply(targetMonth);

            // 淡旺季生效倍数（唯一定义 SeasonWeightRatio：先夹逼1~10倍，再由影响因子 season_intensity 对放大打折：R>1 时 R×因子、R≤1 按1；开关关闭→1）
            int[] w12 = parseWeights(fw);
            double intensity = seasonIntensityOf(cfg);
            double weightRatio = seasonEnabled ? SeasonWeightRatio.ratio(w12, monthOf(today), targetMonth, intensity) : 1.0;

            // 基准 30 天需求 = 加权日均(店铺日销公式) × 30 × 淡旺季权重比 R；广告增量当前恒 0（不与历史总销量重复）
            BigDecimal natural = null;
            if (dataEnough && avgSales != null && avgSales.compareTo(BigDecimal.ZERO) > 0) {
                natural = avgSales.multiply(BigDecimal.valueOf(30))
                        .multiply(BigDecimal.valueOf(weightRatio))
                        .setScale(2, RoundingMode.HALF_UP);
            }
            BigDecimal adInc = BigDecimal.ZERO;

            // 库存位置（与 P0 主引擎一致）：max(0, FBA可用 + FBA在途W/S/R − FBA预留)
            int fbaAvail = Math.max(0, (fba == null ? 0 : fba)
                    - (fbaReserved == null ? 0 : fbaReserved));
            int position = Math.max(0, (fba == null ? 0 : fba) + (fbaInW == null ? 0 : fbaInW)
                    + (fbaInS == null ? 0 : fbaInS) + (fbaInR == null ? 0 : fbaInR)
                    - (fbaReserved == null ? 0 : fbaReserved));

            // 清库存红线：C_CLEAR / F_CLEARANCE → 强制建议量=0（任何系数不可覆盖）
            Map<String, String> tags = tagMap.get(key(sku, market));
            boolean clearance = tags != null
                    && (tags.containsKey("C:C_CLEAR") || tags.containsKey("F:F_CLEARANCE"));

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

                // 2) 逐日模拟（用场景 forecast30 作为日均基准；淡旺季权重比已乘入 natural30，不再叠加季节系数）
                BigDecimal daily = s.getForecast30();
                double histCoef = toDouble(r.get("histCoef"));
                if (daily != null) {
                    if (histCoef > 0 && Math.abs(histCoef - 1.0) > 1e-9) {
                        daily = daily.multiply(BigDecimal.valueOf(histCoef)).setScale(4, java.math.RoundingMode.HALF_UP);
                        appendReason(s, "历史同期叠加系数×" + histCoef);
                    }
                    if (Math.abs(weightRatio - 1.0) > 1e-9) {
                        appendReason(s, "淡旺季权重比×" + BigDecimal.valueOf(weightRatio).setScale(4, java.math.RoundingMode.HALF_UP));
                    }
                }
                InventorySimulationEngine.SimResult sim = simEngine.simulate(
                        fbaAvail, daily, arrivalByDay, simDays, targetM);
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

                // 3) 补货量 + 最晚发货日（统一口径：目标库存=日均×(补货周期+覆盖天数+安全天数)）
                if (clearance) {
                    // 清库存红线：强制建议量=0，不因季节/场景放大而补货
                    s.setTargetStock(0);
                    s.setSuggestQty(0);
                    s.setAlertType("OVERSTOCK");
                    appendReason(s, "清库存标签(C_CLEAR/F_CLEARANCE),强制建议量=0");
                } else {
                    // 与 P0 同一库存位置口径：FBA可用+FBA在途W/S/R−预留（不再把采购在途提前抵扣）
                    adviceEngine.fillAdvice(s, sim.dailySales, position, 0, leadDays, coverDays, safetyDays);
                }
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

        // 融合口径：基准30天需求 = 加权日均 × 30 × 淡旺季权重比 R × 历史系数（与 P3 重算/BASE 场景一致）
        BigDecimal avgSales = toDec(hit.get("avgSales"));
        Integer salesMonth = toInt(hit.get("salesMonth"));
        boolean dataEnough = isTrue(hit.get("dataEnough"));
        Date todaySim = new Date();
        Integer leadSim = toInt(hit.get("leadDays"));
        int targetMonthSim = monthOf(plusDays(todaySim, leadSim == null ? 0 : leadSim));
        // 解析权重（asin+站点 → asin → 父级）
        String asinSim = str(hit.get("asin"));
        String keyAsinSim = asinSim.isEmpty() ? sku : asinSim;
        String marketSim = str(hit.get("marketplaceid"));
        Map<String, Object> wSim = null;
        for (Map<String, Object> ww : mapper.selectWeights()) {
            String wa = str(ww.get("asin"));
            String wk = wa.isEmpty() ? str(ww.get("sku")) : wa;
            if (!wk.equals(keyAsinSim)) continue;
            if (wSim == null) wSim = ww;
            if (marketSim.equals(str(ww.get("marketplaceid")))) { wSim = ww; break; }
        }
        Map<String, Object> cfgSim = mapper.selectReplenishConfig(str(hit.get("shopid")));
        boolean seasonOnSim = isTrue(cfgSim == null ? null : cfgSim.get("season_enabled"));
        double ratioSim = seasonOnSim ? SeasonWeightRatio.ratio(parseWeights(wSim), monthOf(todaySim), targetMonthSim,
                seasonIntensityOf(cfgSim)) : 1.0;
        BigDecimal base = null;
        if (dataEnough && avgSales != null && avgSales.compareTo(BigDecimal.ZERO) > 0) {
            base = avgSales.multiply(BigDecimal.valueOf(30)).multiply(BigDecimal.valueOf(ratioSim))
                    .setScale(2, RoundingMode.HALF_UP);
            double hcSim = toDouble(hit.get("histCoef"));
            if (hcSim > 0 && Math.abs(hcSim - 1.0) > 1e-9) {
                base = base.multiply(BigDecimal.valueOf(hcSim)).setScale(2, RoundingMode.HALF_UP);
            }
        }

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
    /** 从权重 Map 解析 12 月权重数组（索引 0~11 对应 w1~w12，缺失/null 置 0） */
    private int[] parseWeights(Map<String, Object> w) {
        int[] a = new int[12];
        if (w == null) return a;
        for (int m = 1; m <= 12; m++) {
            Integer v = toInt(w.get("w" + m));
            a[m - 1] = v == null ? 0 : v;
        }
        return a;
    }

    /** 取 Date 的月份 1~12 */
    private int monthOf(Date d) {
        Calendar c = Calendar.getInstance(); c.setTime(d); return c.get(Calendar.MONTH) + 1;
    }

    /** 从 Map 取 double，缺省 0 */
    private double doubleVal(Object o) {
        if (o == null) return 0;
        try { return new BigDecimal(o.toString()).doubleValue(); } catch (Exception e) { return 0; }
    }

    /** 淡旺季影响因子 season_intensity（0~1，缺省 0=零影响） */
    private double seasonIntensityOf(Map<String, Object> cfg) {
        double v = cfg == null ? 0 : doubleVal(cfg.get("season_intensity"));
        if (v < 0) return 0;
        if (v > 1) return 1;
        return v;
    }

    /** 从 Map 取 int，缺省 defaultVal */
    private int intOr(Map<String, Object> m, String key, int defaultVal) {
        Integer v = m == null ? null : toInt(m.get(key));
        return v == null ? defaultVal : v;
    }

    /** 追加说明（避免覆盖原有 reason） */
    private void appendReason(ProductReplenishScenario s, String msg) {
        String prev = s.getReason();
        s.setReason(prev == null || prev.isEmpty() ? msg : prev + " / " + msg);
    }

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
