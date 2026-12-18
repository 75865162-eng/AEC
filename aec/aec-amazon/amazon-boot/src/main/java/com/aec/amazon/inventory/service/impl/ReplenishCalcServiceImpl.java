package com.aec.amazon.inventory.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.aec.amazon.common.pojo.entity.DaysalesFormula;
import com.aec.amazon.common.service.IDaysalesFormulaService;
import com.aec.amazon.common.service.impl.DaysalesFormulaServiceImpl;
import com.aec.amazon.inventory.mapper.ReplenishCalcMapper;
import com.aec.amazon.inventory.mapper.ReplenishResultMapper;
import com.aec.amazon.inventory.pojo.vo.ReplenishCalcSourceVo;
import com.aec.amazon.inventory.pojo.vo.ReplenishResultVo;
import com.aec.amazon.replenish3.engine.SeasonFactorEngine;
import com.aec.amazon.strategy.engine.HistorySeasonEngine;

import lombok.RequiredArgsConstructor;

/**
 * 补货计算引擎（核心）。
 *
 * 设计决策（经用户拍板）：
 *  1. 加权日均销量复用 {@link DaysalesFormulaServiceImpl#getAvgSales}，权重来自 t_daysales_formula（Aviator 表达式可配）。
 *  2. 定时批量计算：SQL 批量取原始字段 → Java 逐条算 → 写 t_replenish_result（页面只查询）。
 *  3. 补货计划对接现有 ERP 采购单（见 ReplenishPlanServiceImpl）。
 *
 * 计算口径（全部可在结果表追溯）：
 *  - 加权日均 avgSales = getAvgSales(formula, sales_month, sales_seven, sales_fifteen, openDate)
 *  - 库存位置 inventoryPosition = FBA可用 + 确认有效在途(FBA三段) - 预留占用
 *    （海外仓/国内仓/采购在途不计入 FBA 可售口径，单独列示，避免重复计算）
 *  - 补货总周期 leadDays 按实际物流路径，两条路径不叠加：
 *    路径1 国内直发FBA = 采购 + 国内处理 + 头程 + FBA接收
 *    路径2 海外仓中转 = 采购 + 国内处理 + 头程(国内->海外仓) + 海外仓处理 + FBA接收
 *  - 季节系数 S_eff：到货窗口逐日加权（SeasonFactorEngine，与 P3 同口径）；低基数 λ 折半
 *  - 历史系数 histCoef：去年同窗口叠加层（HistorySeasonEngine，见 P2）
 *  - 最终日均 effAvg = avgSales × S_eff × histCoef
 *  - 目标库存 targetStock = ceil(effAvg × (leadDays + targetCoverDays + safeDays))
 *  - 建议补货 suggestQty = MAX(0, targetStock - inventoryPosition)
 *  - 最终量 finalQty = 按 MOQ 与包装倍数向上取整（MOQ 优先）；清库存标签强制 0
 *  - 覆盖天数 coverDays = inventoryPosition / avgSales（avgSales<=0 时为 null，不除零）
 *  - 预计断货 stockoutDate = 今日 + floor(coverDays) 天
 *
 * @author aec team
 * @since 2026-12-06
 */
@Service
@RequiredArgsConstructor
public class ReplenishCalcServiceImpl {

    private final ReplenishCalcMapper calcMapper;
    private final ReplenishResultMapper resultMapper;
    private final IDaysalesFormulaService daysalesFormulaService;
    private final HistorySeasonEngine historySeasonEngine;
    private final SeasonFactorEngine seasonFactorEngine;

    /**
     * 系统内置默认备货规则：当店铺无任何规则、或规则均未命中时使用。
     * 这是补货规则的唯一默认值来源——计算引擎与规则设置页共用，避免两处硬编码漂移，
     * 从根上消除"建议补货有数量、但规则设置显示暂无数据"的不一致。
     * 与前端 ruleDialog.addRule 的初始默认值保持一致。
     */
    public static Map<String, Object> systemDefaultRule(String shopid) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", null);
        d.put("shopid", shopid);
        d.put("scope", 0);
        d.put("msku", "");
        d.put("marketplaceid", "");
        d.put("transtype", 0);
        d.put("purchase_days", 3);
        d.put("domestic_process_days", 2);
        d.put("first_leg_days", 25);
        d.put("oversea_process_days", 3);
        d.put("fba_receive_days", 3);
        d.put("safe_days", 10);
        d.put("target_cover_days", 30);
        d.put("warn_days", 15);
        d.put("moq", 1);
        d.put("pack_size", 1);
        d.put("enabled", 1);
        d.put("builtin", true); // 标记：系统内置默认，尚未落库；保存后写入 t_replenish_rule
        d.put("remark", "系统默认规则（计算补货建议所用默认值，编辑保存后固化为该店铺正式规则）");
        return d;
    }

    /**
     * 对指定店铺执行全量补货计算（供定时任务/手动批量触发）。
     *
     * @return 计算并写入的结果条数
     */
    public int calculate(String shopid) {
        List<ReplenishCalcSourceVo> sources = calcMapper.selectCalcSources(shopid);
        List<Map<String, Object>> rules = calcMapper.selectRules(shopid);
        DaysalesFormula formula = daysalesFormulaService.selectByShopid(shopid);
        Map<String, Object> seasonCfg = calcMapper.selectSeasonConfig(shopid);

        // ---- P1: 季节来源统一 W1~W12（asin→权重）；P2: 历史月销（asin→年份→月份→月销）----
        // 历史窗口按“到货年度-1”的去年同窗口取数，跨年窗口（如到货月12→窗口12/1/2）需要
        // 同时读取去年与次年上半年，故一次加载 [今年-1, 今年] 两个年度，按 SKU 的到货月对齐取数。
        Map<String, int[]> weightByAsin = loadWeightByAsin();
        Map<String, Map<Integer, Map<Integer, Integer>>> historyByAsin = loadHistoryByAsin(shopid, seasonCfg);
        boolean histEnabled = boolVal(seasonCfg == null ? null : seasonCfg.get("history_weight_enabled"));
        double alpha = clampAlpha(seasonCfg == null ? null : seasonCfg.get("hist_influence_weight"));
        int windowMonths = toInt(seasonCfg, "hist_window_months", 3);
        if (windowMonths < 1) windowMonths = 3;
        String seasonSource = str(seasonCfg == null ? null : seasonCfg.get("season_source"));
        if (seasonSource.isEmpty()) seasonSource = "W12";
        Set<String> clearanceKeys = loadClearanceKeys();
        CalcContext ctx = new CalcContext(weightByAsin, historyByAsin, histEnabled, alpha, windowMonths, seasonSource, clearanceKeys);

        List<ReplenishResultVo> results = new ArrayList<>();
        for (ReplenishCalcSourceVo src : sources) {
            results.add(calculateOne(src, rules, formula, shopid, seasonCfg, ctx));
        }
        if (!results.isEmpty()) {
            resultMapper.batchUpsert(results);
        }
        return results.size();
    }

    /** P1: 取店铺全部 W1~W12 权重，按 asin 建索引（父级优先，子级覆盖时需谨慎；此处先到先得）。 */
    private Map<String, int[]> loadWeightByAsin() {
        Map<String, int[]> map = new HashMap<>();
        try {
            List<Map<String, Object>> rows = calcMapper.selectSeasonWeights();
            if (rows == null) return map;
            for (Map<String, Object> row : rows) {
                String asin = str(row.get("asin"));
                if (asin.isEmpty()) continue;
                int[] w = new int[12];
                boolean any = false;
                for (int m = 1; m <= 12; m++) {
                    Object v = row.get("w" + m);
                    w[m - 1] = (v instanceof Number) ? ((Number) v).intValue() : 0;
                    if (w[m - 1] > 0) any = true;
                }
                if (any) map.put(asin, w);
            }
        } catch (Exception e) {
            System.err.println("[ReplenishCalc] 加载季节权重失败，回退工作簿档位: " + e.getMessage());
        }
        return map;
    }

    /**
     * P2: 取历史月销，按 asin → year → month → 月销 建索引（同 asin 多行=变体合并求和，仅销量）。
     *
     * <p>2026-12-18 修复：原实现固定取 today.year-1 全年（如 2025 年），而月销表
     * t_orders_summary_month 的历史只回溯到 2025-11，目标月为 1/2/3 月时去年同窗口
     * （2025-01/02/03）必然缺失，实际数据在 2026-01/02/03 且系统已落库却读不到。
     * 现改为加载 [今年-1, 今年] 两个年度，由每条 SKU 的到货月推参考年（到货年-1）对齐取数。</p>
     */
    private Map<String, Map<Integer, Map<Integer, Integer>>> loadHistoryByAsin(String shopid, Map<String, Object> seasonCfg) {
        Map<String, Map<Integer, Map<Integer, Integer>>> map = new HashMap<>();
        if (seasonCfg == null || !boolVal(seasonCfg.get("history_weight_enabled"))) return map;
        java.time.LocalDate today = java.time.LocalDate.now();
        int thisYear = today.getYear();
        String start = (thisYear - 1) + "-01-01";
        String end = thisYear + "-12-31";
        try {
            List<Map<String, Object>> rows = calcMapper.selectLastYearMonthlySales(shopid, start, end);
            if (rows == null) return map;
            for (Map<String, Object> row : rows) {
                String asin = str(row.get("asin"));
                if (asin.isEmpty()) continue;
                Object pd = row.get("purchase_date");
                Integer month = monthOfObject(pd);
                Integer year = yearOfObject(pd);
                Integer qty = (row.get("quantity") instanceof Number) ? ((Number) row.get("quantity")).intValue() : null;
                if (month == null || year == null || qty == null) continue;
                Map<Integer, Map<Integer, Integer>> byYear = map.computeIfAbsent(asin, k -> new HashMap<>());
                Map<Integer, Integer> byMonth = byYear.computeIfAbsent(year, k -> new HashMap<>());
                byMonth.merge(month, Math.max(0, qty), Integer::sum);
            }
        } catch (Exception e) {
            System.err.println("[ReplenishCalc] 加载历史月销失败，历史系数将回退1.00: " + e.getMessage());
        }
        return map;
    }

    /**
     * 按到货月对齐“去年同窗口”的滚动年度月销（月份 1..12，供 HistorySeasonEngine 使用）。
     * 规则：参考年 refYear = 到货年 - 1；月份 m >= targetMonth 取 refYear 年 m 月，
     * m < targetMonth（跨年窗口，如 targetMonth=12 的 1、2 月）取 refYear+1 年的 m 月；
     * 该年月在源表不存在则该月不放入（引擎据此判 PARTIAL_HISTORY，不臆造）。
     */
    private static List<HistorySeasonEngine.MonthSale> buildRefYearSales(
            Map<String, Map<Integer, Map<Integer, Integer>>> historyByAsin, String asin,
            int refYear, int targetMonth) {
        Map<Integer, Integer> byMonth = new LinkedHashMap<>();
        Map<Integer, Map<Integer, Integer>> byYear = historyByAsin == null ? null : historyByAsin.get(asin);
        if (byYear != null) {
            for (int m = 1; m <= 12; m++) {
                int y = (m < targetMonth) ? (refYear + 1) : refYear;
                Map<Integer, Integer> monthMap = byYear.get(y);
                if (monthMap != null && monthMap.containsKey(m)) {
                    byMonth.put(m, monthMap.get(m));
                }
            }
        }
        return toMonthSales(byMonth);
    }

    /** 计算上下文：一次 calculate 内共享，避免每条重复查库。 */
    private static class CalcContext {
        final Map<String, int[]> weightByAsin;
        final Map<String, Map<Integer, Map<Integer, Integer>>> historyByAsin;
        final boolean histEnabled;
        final double alpha;
        final int windowMonths;
        final String seasonSource;
        final Set<String> clearanceKeys;
        CalcContext(Map<String, int[]> w, Map<String, Map<Integer, Map<Integer, Integer>>> h,
                    boolean histEnabled, double alpha, int windowMonths, String seasonSource,
                    Set<String> clearanceKeys) {
            this.weightByAsin = w; this.historyByAsin = h; this.histEnabled = histEnabled;
            this.alpha = alpha; this.windowMonths = windowMonths; this.seasonSource = seasonSource;
            this.clearanceKeys = clearanceKeys;
        }
    }

    /**
     * 遍历所有店铺计算（定时任务入口，无用户上下文）。逐店铺独立事务，
     * 单店失败不影响其它店铺，避免一次全量写入导致大事务。
     */
    public int calculateAllShops() {
        List<String> shopids = calcMapper.selectAllShopids();
        int total = 0;
        if (shopids == null) return 0;
        for (String shopid : shopids) {
            try {
                total += calculate(shopid);
            } catch (Exception e) {
                // 单店失败记录后继续（生产应接入日志框架；此处不吞掉到无法定位）
                System.err.println("[ReplenishCalc] shopid=" + shopid + " 计算失败: " + e.getMessage());
            }
        }
        return total;
    }

    /**
     * 单条计算（兼容旧调用/测试：不启用淡旺季因子）。
     */
    public ReplenishResultVo calculateOne(ReplenishCalcSourceVo src,
                                   List<Map<String, Object>> rules,
                                   DaysalesFormula formula,
                                   String shopid) {
        return calculateOne(src, rules, formula, shopid, null);
    }

    /** 兼容旧调用/测试：不启用历史叠加层。 */
    public ReplenishResultVo calculateOne(ReplenishCalcSourceVo src,
                                   List<Map<String, Object>> rules,
                                   DaysalesFormula formula,
                                   String shopid,
                                   Map<String, Object> seasonCfg) {
        return calculateOne(src, rules, formula, shopid, seasonCfg, null);
    }

    /**
     * 单条计算。规则优先级：产品(scope=3) > 物流渠道(2) > 店铺站点(1) > 全局(0)。
     * seasonCfg 为淡旺季全局配置，null 表示不启用；ctx 为 P1/P2 共享上下文，null 表示不启用历史叠加层。
     */
    public ReplenishResultVo calculateOne(ReplenishCalcSourceVo src,
                                   List<Map<String, Object>> rules,
                                   DaysalesFormula formula,
                                   String shopid,
                                   Map<String, Object> seasonCfg,
                                   CalcContext ctx) {
        ReplenishResultVo r = new ReplenishResultVo();
        r.setShopid(shopid);
        r.setGroupid(str(src.getGroupid()));
        r.setMsku(nvl(src.getMsku(), src.getSku()));
        r.setSku(src.getSku());
        r.setAsin(src.getAsin());
        r.setMarketplaceid(src.getMarketplaceid());
        r.setImage(src.getImage());
        r.setPname(src.getPname());
        r.setOwner(src.getOwner());
        r.setProductStatus(src.getProductStatus());
        r.setDataCutoff(src.getDataCutoff());

        // ---- 原始销量与库存分布（全部落库，可追溯）----
        // 当日销量保留 NULL 语义（诊断“缺失不补零、不臆造”）；仅当源有值才写入
        r.setSalesToday(src.getSalesToday());
        int s7 = nz(src.getSalesSeven());
        int s15 = nz(src.getSalesFifteen());
        int s30 = nz(src.getSalesMonth());
        r.setSalesSeven(s7);
        r.setSalesFifteen(s15);
        r.setSalesMonth(s30);
        r.setShippedT7(nz(src.getShippedT7()));
        r.setShippedT30(nz(src.getShippedT30()));
        r.setShippedT60(nz(src.getShippedT60()));
        r.setShippedT90(nz(src.getShippedT90()));

        int fbaAvail = nz(src.getFbaAvailable());
        int fbaReserved = nz(src.getFbaReserved());
        int wip = nz(src.getFbaInboundWorking());
        int shipped = nz(src.getFbaInboundShipped());
        int received = nz(src.getFbaInboundReceived());
        r.setFbaAvailable(fbaAvail);
        r.setFbaReserved(fbaReserved);
        r.setFbaInboundWorking(wip);
        r.setFbaInboundShipped(shipped);
        r.setFbaInboundReceived(received);
        r.setOverseaQty(nz(src.getOverseaQty()));
        r.setOverseaToFbaQty(nz(src.getOverseaToFbaQty()));
        r.setDomesticQty(nz(src.getDomesticQty()));
        r.setDomesticLockedQty(nz(src.getDomesticLockedQty()));
        r.setPurchaseOnway(nz(src.getPurchaseOnway()));
        r.setPurchaseUndelivered(nz(src.getPurchaseUndelivered()));

        // ---- 匹配规则（最高优先级）；未命中一律回退到系统默认规则 ----
        // 系统默认规则是计算引擎与规则设置页共用的唯一来源：
        // 保证"建议补货有数量"时，规则设置页一定能看到对应的默认规则，不再出现"暂无数据"歧义。
        Map<String, Object> rule = pickRule(rules, r.getMsku(), r.getMarketplaceid());
        Map<String, Object> defRule = systemDefaultRule(shopid);
        Map<String, Object> eff = rule == null ? defRule : rule;
        long ruleId = rule == null ? 0L : toLong(rule.get("id")); // 内置默认规则未落库，不记 ruleId
        r.setRuleId(ruleId == 0 ? null : ruleId);

        int purchaseDays = toInt(eff, "purchase_days", defInt(defRule, "purchase_days"));
        int domesticDays = toInt(eff, "domestic_process_days", defInt(defRule, "domestic_process_days"));
        int firstLegDays = toInt(eff, "first_leg_days", defInt(defRule, "first_leg_days"));
        int overseaDays = toInt(eff, "oversea_process_days", defInt(defRule, "oversea_process_days"));
        int fbaReceiveDays = toInt(eff, "fba_receive_days", defInt(defRule, "fba_receive_days"));
        int safeDays = toInt(eff, "safe_days", defInt(defRule, "safe_days"));
        int coverTarget = toInt(eff, "target_cover_days", defInt(defRule, "target_cover_days"));
        int warnDays = toInt(eff, "warn_days", defInt(defRule, "warn_days"));
        int moq = Math.max(1, toInt(eff, "moq", defInt(defRule, "moq")));
        int pack = Math.max(1, toInt(eff, "pack_size", defInt(defRule, "pack_size")));
        r.setMoq(moq);
        r.setPackSize(pack);

        // ---- 加权日均销量：复用现有公式服务 ----
        double avg = calcAvgSales(formula, s30, s7, s15, src.getOpenDate());
        r.setAvgSales(BigDecimal.valueOf(avg).setScale(2, RoundingMode.HALF_UP));
        r.setFormula(formula == null || formula.getFormula() == null
                ? "系统默认: 月20%+15天30%+7天50%" : formula.getFormula());

        // 数据充足性：上架不足7天 或 完全无销量 → 标记数据不足，不生成不可靠建议
        boolean dataEnough = !isNewProduct(src.getOpenDate(), 7) && (s7 + s15 + s30) > 0;
        r.setDataEnough(dataEnough);

        // ---- 库存位置：FBA可售 + 确认在途 - 预留占用（避免重复计算）----
        // 预留库存已包含在 available 之外的独立字段，属于"已占用未可售"，从位置中扣减；
        // 在途三段是尚未可用的确认补货，计入位置；海外仓/国内仓/采购在途不计入FBA可售口径。
        int position = fbaAvail + wip + shipped + received - fbaReserved;
        position = Math.max(0, position);
        r.setInventoryPosition(position);
        r.setAvailableForSale(fbaAvail);

        // ---- 补货路径与总周期（两条路径不叠加）----
        int route = chooseRoute(src);
        int leadDays;
        String leadDetail;
        if (route == 2) {
            leadDays = purchaseDays + domesticDays + firstLegDays + overseaDays + fbaReceiveDays;
            leadDetail = "采购" + purchaseDays + "+国内处理" + domesticDays + "+头程(国内->海外仓)" + firstLegDays
                    + "+海外仓处理" + overseaDays + "+FBA接收" + fbaReceiveDays;
        } else {
            leadDays = purchaseDays + domesticDays + firstLegDays + fbaReceiveDays;
            leadDetail = "采购" + purchaseDays + "+国内处理" + domesticDays + "+头程(国内->FBA)" + firstLegDays
                    + "+FBA接收" + fbaReceiveDays;
        }
        r.setRouteType(route);
        r.setLeadDays(leadDays);
        r.setLeadDetail(leadDetail);

        Date today = new Date();
        Date arriveDate = plusDays(today, leadDays);
        r.setArriveDate(arriveDate);

        // ---- 淡旺季到货窗口季节系数（与 P3 SeasonFactorEngine 同口径）----
        // f_m = clamp(w_m / w̄, 0.5, 2.0)；S = 到货日→到货日+目标覆盖天数逐日 f_m 均值；
        // S_eff = 1 + (S - 1) × λ（低基数 λ 折半）；预估月销量 = 近30天销量 × S_eff。
        // 开关关闭/强度0/无权重/近30天销量<=0 => S_eff=1，对补货量零影响。
        // P1：季节来源按 season_source 选择——W12=统一权重表(默认)，WORKBOOK=旧工作簿档位(回退)
        int[] w12 = (ctx != null && "W12".equals(ctx.seasonSource))
                ? ctx.weightByAsin.get(nvl(src.getAsin(), src.getSku())) : null;
        boolean lowBase = s30 < 30 || isNewProduct(src.getOpenDate(), 30);
        SeasonInfo season = (w12 != null)
                ? resolveSeasonByWeights(w12, s30, today, arriveDate, coverTarget, seasonCfg, lowBase)
                : resolveSeason(src.getWorkbookDetail(), s30, today, arriveDate, coverTarget, seasonCfg, lowBase);
        r.setBaseMonthSales(season.baseSales);
        r.setCurrentMonthTier(season.currentTier);
        r.setTargetMonthTier(season.targetTier);
        r.setSeasonIntensity(season.intensity);
        r.setSeasonFactor(BigDecimal.valueOf(season.factor).setScale(4, RoundingMode.HALF_UP));
        r.setForecastMonthSales(season.forecast == null ? null
                : BigDecimal.valueOf(season.forecast).setScale(2, RoundingMode.HALF_UP));
        double p0 = avg * season.factor; // 当前已算结果（含季节因子）

        // ---- P2：历史同期销量叠加层 histCoef（乘在 P0 上的额外一层）----
        double histCoef = 1.0;
        if (ctx != null && ctx.histEnabled) {
            String asin = nvl(src.getAsin(), src.getSku());
            int targetMonth = monthOf(arriveDate);
            int targetYear = yearOf(arriveDate);
            int refYear = targetYear - 1; // 去年同窗口参考年（如 2026-12 补 2027-01 货 → 参考 2026 年）
            int[] weights = (w12 != null) ? w12 : parsePeakSeasonWeights(src.getWorkbookDetail());
            HistorySeasonEngine.Result hr = historySeasonEngine.compute(
                    buildRefYearSales(ctx.historyByAsin, asin, refYear, targetMonth), weights, targetMonth,
                    ctx.windowMonths, ctx.alpha, true, true, true);
            histCoef = hr.histCoef;
            r.setHistCoef(BigDecimal.valueOf(histCoef).setScale(4, RoundingMode.HALF_UP));
            r.setHistIndex(hr.histIndex == null ? null : BigDecimal.valueOf(hr.histIndex).setScale(4, RoundingMode.HALF_UP));
            r.setSysIndex(hr.sysIndex == null ? null : BigDecimal.valueOf(hr.sysIndex).setScale(4, RoundingMode.HALF_UP));
            r.setHistoryDataStatus(hr.status);
            try { r.setHistoryDetail(new ObjectMapper().writeValueAsString(hr.toDetail())); } catch (Exception ignore) {}
            r.setCalcVersion(HistorySeasonEngine.CALC_VERSION);
        } else {
            r.setHistCoef(BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP));
            r.setHistoryDataStatus(HistorySeasonEngine.S_NO_HISTORY);
            r.setCalcVersion(HistorySeasonEngine.CALC_VERSION);
        }
        double effAvg = p0 * histCoef; // 最终预测日均 = 当前已算结果 × 历史叠加系数

        // ---- 覆盖天数 / 断货日期（effAvg<=0 不除零）----
        if (effAvg > 0) {
            BigDecimal cover = BigDecimal.valueOf(position).divide(BigDecimal.valueOf(effAvg), 1, RoundingMode.HALF_UP);
            r.setCoverDays(cover);
            long stockoutDays = (long) (position / effAvg); // FBA可售口径的断货天数
            r.setStockoutDate(plusDays(today, (int) stockoutDays));
        }

        // ---- 建议补货量（库存位置法 + MOQ/包装取整；日均已按到货窗口季节系数与历史系数调整）----
        boolean clearance = ctx != null && ctx.clearanceKeys != null
                && ctx.clearanceKeys.contains(clearanceKey(r.getSku(), r.getMarketplaceid()));
        if (dataEnough && effAvg > 0) {
            if (clearance) {
                // 清库存红线：C_CLEAR / F_CLEARANCE 强制建议量=0（最高优先级，任何系数不可覆盖）
                r.setTargetStock(0);
                r.setSuggestQty(0);
                r.setFinalQty(0);
                r.setStockoutStatus("清库存");
                r.setPriority("无需补货");
                r.setReason("清库存标签(C_CLEAR/F_CLEARANCE)，强制建议量=0");
            } else {
            int target = (int) Math.ceil(effAvg * (leadDays + Math.max(0, coverTarget) + Math.max(0, safeDays)));
            int suggest = Math.max(0, target - position);
            r.setTargetStock(target);
            r.setSuggestQty(suggest);
            int finalQty = roundUpByMoqAndPack(suggest, moq, pack);
            r.setFinalQty(finalQty);

            // 建议日期：以"需在断货前到货"倒推
            r.setSuggestArriveDate(r.getStockoutDate());
            r.setSuggestShipDate(plusDays(arriveDate, -fbaReceiveDays));
            r.setSuggestPurchaseDate(plusDays(today, purchaseDays));
            r.setSuggestChannel(route == 2 ? "国内仓->海外仓->FBA" : "国内仓直发FBA");

            // 优先级与状态：统一用覆盖天数(coverDays)判断，避免 stockoutDays 与 position/avg 口径混用
            // 任务书定义：紧急(到货前断货) / 高(接近补货周期) / 中(近期安排) / 低(库存充足) / 无需补货(满足目标覆盖)
            int stockoutDays = r.getStockoutDate() == null ? Integer.MAX_VALUE : daysBetween(today, r.getStockoutDate());
            double coverD = r.getCoverDays() == null ? 0 : r.getCoverDays().doubleValue();
            int lead = leadDays;
            if (stockoutDays <= lead) {
                r.setPriority("紧急");
                r.setStockoutStatus("补货时间不足");
                r.setReason("预计断货(" + stockoutDays + "天)早于补货周期(" + lead + "天)，需紧急补货");
            } else if (coverD < warnDays) {
                r.setPriority("高");
                r.setStockoutStatus("即将断货");
                r.setReason("库存覆盖(" + coverD + "天)不足预警线(" + warnDays + "天)");
            } else if (coverD <= lead + coverTarget) {
                r.setPriority("中");
                r.setStockoutStatus("正常");
                r.setReason("需在近期安排采购以覆盖目标周期");
            } else if (coverD <= coverTarget * 2) {
                r.setPriority("低");
                r.setStockoutStatus("正常");
                r.setReason("库存充足(" + coverD + "天)，暂不补货");
            } else {
                r.setPriority("无需补货");
                r.setStockoutStatus("库存过高");
                r.setReason("库存覆盖(" + coverD + "天)超过目标周期2倍，无需补货");
            }
            }
        } else {
            // 数据不足：不生成不可靠建议
            r.setTargetStock(null);
            r.setSuggestQty(null);
            r.setFinalQty(null);
            r.setStockoutStatus(avg <= 0 ? "无法预测" : "数据异常");
            r.setPriority("无需补货");
            r.setReason(avg <= 0 ? "无有效销量，无法预测断货与补货量" : "新品/历史销量不足，不生成不可靠建议");
        }

        r.setPlanStatus("待处理");
        r.setCalcTime(today);
        return r;
    }

    private static final ObjectMapper SEASON_JSON = new ObjectMapper();

    /** 淡旺季计算中间结果（全部落库供追溯，factor 恒>0）。 */
    private static class SeasonInfo {
        BigDecimal baseSales;      // 基准月销量(近30天)
        Integer currentTier;       // 当前月档位
        Integer targetTier;        // 到货月档位
        BigDecimal intensity;      // 强度快照
        double factor = 1.0;       // 影响因子
        Double forecast;           // 预估月销量
    }

    /**
     * 解析商品详情工作簿的旺季 12 月档位矩阵，计算淡旺季影响因子。
     * - 基准月销量 = 近30天销量(s30)；当前月 = 今天月份；目标月 = 到货月份。
     * - 档位比 = 到货月档位 / 当前月档位；预估月销量 = 基准 × 档位比。
     * - 影响因子 = 1 + (档位比 - 1) × 强度。
     * 任何缺失(配置关闭/强度<=0/无档位/当前档位<=0)均返回 factor=1，对现有补货量零影响。
     */
    private SeasonInfo resolveSeason(String workbookDetail, int baseSales, Date today, Date arriveDate,
                                     int coverDays, Map<String, Object> seasonCfg, boolean lowBase) {
        SeasonInfo s = new SeasonInfo();
        s.baseSales = BigDecimal.valueOf(baseSales);
        s.intensity = BigDecimal.valueOf(seasonIntensityOf(seasonCfg)).setScale(2, RoundingMode.HALF_UP);
        int[] weights = (workbookDetail == null || workbookDetail.isEmpty())
                ? null : parsePeakSeasonWeights(workbookDetail);
        return calcSeasonFromWeights(weights, baseSales, today, arriveDate, coverDays, seasonCfg, lowBase, s);
    }

    /** P1：按 W1~W12 权重表（asin 关联）计算季节因子，公式与工作簿路径完全一致。 */
    private SeasonInfo resolveSeasonByWeights(int[] weights, int baseSales, Date today, Date arriveDate,
                                              int coverDays, Map<String, Object> seasonCfg, boolean lowBase) {
        SeasonInfo s = new SeasonInfo();
        s.baseSales = BigDecimal.valueOf(baseSales);
        s.intensity = BigDecimal.ZERO;
        return calcSeasonFromWeights(weights, baseSales, today, arriveDate, coverDays, seasonCfg, lowBase, s);
    }

    /**
     * 两条季节路径共用核心计算（v1.0 到货窗口法，口径与 P3 SeasonFactorEngine 一致）：
     * - 月季节指数 f_m = clamp(w_m / w̄, 0.5, 2.0)，w̄=全年已配置月份均值；
     * - 窗口系数 S = 到货日→到货日+目标覆盖天数逐日 f_m 的算术平均；
     * - 生效系数 S_eff = 1 + (S - 1) × λ（λ=强度；低基数 λ 折半）；
     * - 预估月销量 = 近30天销量 × S_eff。
     * 开关关闭/强度<=0/无权重/近30天销量<=0 → 系数恒为 1（零影响）。
     */
    private SeasonInfo calcSeasonFromWeights(int[] weights, int baseSales, Date today, Date arriveDate,
                                             int coverDays, Map<String, Object> seasonCfg, boolean lowBase,
                                             SeasonInfo s) {
        s.intensity = BigDecimal.valueOf(seasonIntensityOf(seasonCfg)).setScale(2, RoundingMode.HALF_UP);
        boolean enabled = seasonCfg != null && boolVal(seasonCfg.get("season_enabled"));
        double intensity = seasonIntensityOf(seasonCfg);
        if (!enabled || intensity <= 0 || baseSales <= 0 || weights == null) return s;
        int currentMonth = monthOf(today);
        int targetMonth = monthOf(arriveDate);
        s.currentTier = weights[currentMonth - 1];
        s.targetTier = weights[targetMonth - 1];
        SeasonFactorEngine.SeasonFactor sf = seasonFactorEngine.seasonFactor(
                weights, today, arriveDate, Math.max(1, coverDays), intensity, lowBase);
        s.factor = sf.effFactor.doubleValue();
        s.forecast = baseSales * s.factor;
        if (s.factor <= 0) s.factor = 0.0001;
        return s;
    }

    /** 清库存红线标签：C_CLEAR / F_CLEARANCE，按 sku+站点匹配。 */
    private Set<String> loadClearanceKeys() {
        Set<String> keys = new HashSet<>();
        try {
            List<Map<String, Object>> rows = calcMapper.selectClearanceTags();
            if (rows == null) return keys;
            for (Map<String, Object> row : rows) {
                String sku = str(row.get("sku"));
                String market = str(row.get("marketplaceid"));
                String tag = str(row.get("tag_code"));
                if (!sku.isEmpty() && ("C_CLEAR".equals(tag) || "F_CLEARANCE".equals(tag))) {
                    keys.add(clearanceKey(sku, market));
                }
            }
        } catch (Exception e) {
            System.err.println("[ReplenishCalc] 加载清库存标签失败，本次不拦截清库存红线: " + e.getMessage());
        }
        return keys;
    }

    private static String clearanceKey(String sku, String marketplaceid) {
        return (sku == null ? "" : sku) + "|" + (marketplaceid == null ? "" : marketplaceid);
    }

    private static double seasonIntensityOf(Map<String, Object> seasonCfg) {
        double intensity = seasonCfg == null ? 0 : doubleVal(seasonCfg.get("season_intensity"));
        if (intensity < 0) intensity = 0;
        if (intensity > 1) intensity = 1;
        return intensity;
    }

    /** 从 workbookDetail JSON 解析 improvement.peakSeasonWeights 的 12 个月档位。 */
    private int[] parsePeakSeasonWeights(String json) {
        try {
            JsonNode root = SEASON_JSON.readTree(json);
            JsonNode im = root.get("improvement");
            if (im == null) return null;
            JsonNode w = im.get("peakSeasonWeights");
            if (w == null || !w.isArray() || w.size() < 12) return null;
            int[] out = new int[12];
            for (int i = 0; i < 12; i++) {
                out[i] = w.get(i).asInt(10);
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static int monthOf(Date d) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTime(d);
        return cal.get(java.util.Calendar.MONTH) + 1;
    }

    private static int yearOf(Date d) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTime(d);
        return cal.get(java.util.Calendar.YEAR);
    }

    /** 从 DB 日期对象(java.sql.Date/LocalDate/String)解析年份。 */
    private static Integer yearOfObject(Object o) {
        if (o == null) return null;
        if (o instanceof java.sql.Date) return ((java.sql.Date) o).toLocalDate().getYear();
        if (o instanceof java.util.Date) return yearOf((java.util.Date) o);
        if (o instanceof java.time.LocalDate) return ((java.time.LocalDate) o).getYear();
        String s = o.toString().trim();
        try { return Integer.parseInt(s.substring(0, 4)); } catch (Exception ignore) {}
        return null;
    }

    /** 从 DB 日期对象(java.sql.Date/LocalDate/String)解析月份 1..12。 */
    private static Integer monthOfObject(Object o) {
        if (o == null) return null;
        if (o instanceof java.sql.Date) {
            return ((java.sql.Date) o).toLocalDate().getMonthValue();
        }
        if (o instanceof java.util.Date) {
            return monthOf((java.util.Date) o);
        }
        if (o instanceof java.time.LocalDate) {
            return ((java.time.LocalDate) o).getMonthValue();
        }
        String s = o.toString().trim();
        try { return Integer.parseInt(s.substring(5, 7)); } catch (Exception ignore) {}
        return null;
    }

    /** Map<月份,月销> → HistorySeasonEngine.MonthSale 列表（日历天数按非闰年基准，稳定可复现）。 */
    private static List<HistorySeasonEngine.MonthSale> toMonthSales(Map<Integer, Integer> byMonth) {
        List<HistorySeasonEngine.MonthSale> list = new ArrayList<>();
        if (byMonth == null || byMonth.isEmpty()) return list;
        for (Map.Entry<Integer, Integer> e : byMonth.entrySet()) {
            int m = e.getKey();
            if (m < 1 || m > 12) continue;
            int days = java.time.YearMonth.of(2026, m).lengthOfMonth();
            list.add(new HistorySeasonEngine.MonthSale(m, e.getValue() == null ? 0 : e.getValue(), days));
        }
        return list;
    }

    private static double clampAlpha(Object o) {
        double a = 0.20;
        if (o instanceof Number) a = ((Number) o).doubleValue();
        else if (o != null) { try { a = Double.parseDouble(o.toString()); } catch (Exception ignore) {} }
        if (a < 0) a = 0;
        if (a > 1) a = 1;
        return a;
    }

    private static boolean boolVal(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean) return (Boolean) o;
        String s = o.toString();
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    private static double doubleVal(Object o) {
        if (o == null) return 0;
        if (o instanceof Number) return ((Number) o).doubleValue();
        try { return Double.parseDouble(o.toString()); } catch (Exception e) { return 0; }
    }

    /**
     * 调用现有加权公式服务。getAvgSales 用 Aviator 执行店铺自定义公式，默认 月20%+15天30%+7天50%。
     * 注意：getAvgSales 返回值本身就是"整数日均销量"（生产调用方直接赋给 avgsales），不可再缩放。
     */
    private double calcAvgSales(DaysalesFormula formula, int summonth, int sumseven, int sumfifteen, Date openDay) {
        // 补货建议用精确日均（2 位小数）：旧整数口径会把慢销品日销<0.9 归 0，导致「月销>0 但无法预测」
        return DaysalesFormulaServiceImpl.getAvgSalesDouble(formula, summonth, sumseven, sumfifteen, openDay);
    }

    /**
     * 规则优先级匹配：scope 越大越精确。产品(3) > 渠道(2) > 店铺站点(1) > 全局(0)。
     */
    private Map<String, Object> pickRule(List<Map<String, Object>> rules, String msku, String marketplaceid) {
        if (rules == null || rules.isEmpty()) return null;
        List<Map<String, Object>> sorted = new ArrayList<>(rules);
        sorted.sort(Comparator.comparingInt((Map<String, Object> m) -> toInt(m, "scope", 0)).reversed());
        for (Map<String, Object> rule : sorted) {
            String rMsku = str(rule.get("msku"));
            String rMarket = str(rule.get("marketplaceid"));
            boolean mskuOk = rMsku.isEmpty() || rMsku.equals(msku);
            boolean marketOk = rMarket.isEmpty() || rMarket.equals(marketplaceid);
            if (mskuOk && marketOk) return rule;
        }
        return null;
    }

    /**
     * 物流路径选择：存在海外仓库存或海外仓->FBA在途时优先走海外仓中转（路径2），否则国内直发（路径1）。
     * 注意：这里仅按"当前有货的仓"选路径；若需按规则强制指定，可由 rule.transtype 覆盖（见 pickRule 扩展点）。
     */
    private int chooseRoute(ReplenishCalcSourceVo src) {
        return (nz(src.getOverseaQty()) > 0 || nz(src.getOverseaToFbaQty()) > 0) ? 2 : 1;
    }

    /** 按 MOQ 与包装倍数向上取整：先满足MOQ，再按包装倍数对齐。 */
    private int roundUpByMoqAndPack(int qty, int moq, int pack) {
        if (qty <= 0) return 0;
        int q = Math.max(qty, moq);
        return (int) (Math.ceil(q / (double) pack) * pack);
    }

    private boolean isNewProduct(Date openDate, int days) {
        if (openDate == null) return false;
        long d = (System.currentTimeMillis() - openDate.getTime()) / (1000L * 60 * 60 * 24);
        return d < days;
    }

    private Date plusDays(Date date, int days) {
        return Date.from(date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate().plusDays(days)
                .atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    private int daysBetween(Date from, Date to) {
        LocalDate f = from.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
        LocalDate t = to.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
        return (int) (t.toEpochDay() - f.toEpochDay());
    }

    private static int nz(Integer i) { return i == null ? 0 : i; }
    private static String nvl(String a, String b) { return a != null && !a.isEmpty() ? a : b; }
    private static String str(Object o) { return o == null ? "" : o.toString(); }
    private static long toLong(Object o) {
        if (o == null) return 0;
        return o instanceof Number ? ((Number) o).longValue() : Long.parseLong(o.toString());
    }
    private static int toInt(Map<String, Object> m, String key, int def) {
        if (m == null) return def;
        Object o = m.get(key);
        if (o == null) return def;
        return o instanceof Number ? ((Number) o).intValue() : Integer.parseInt(o.toString());
    }

    /** 从系统默认规则取整数值，作为字段缺失时的兜底（与展示页同源）。 */
    private static int defInt(Map<String, Object> defRule, String key) {
        return toInt(defRule, key, 0);
    }
}
