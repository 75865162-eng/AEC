package com.aec.amazon.inventory.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 *  - 目标库存 targetStock = avgSales * (leadDays + targetCoverDays)
 *  - 建议补货 suggestQty = MAX(0, targetStock - inventoryPosition)
 *  - 最终量 finalQty = 按 MOQ 与包装倍数向上取整（MOQ 优先）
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

        List<ReplenishResultVo> results = new ArrayList<>();
        for (ReplenishCalcSourceVo src : sources) {
            results.add(calculateOne(src, rules, formula, shopid, seasonCfg));
        }
        if (!results.isEmpty()) {
            resultMapper.batchUpsert(results);
        }
        return results.size();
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

    /**
     * 单条计算。规则优先级：产品(scope=3) > 物流渠道(2) > 店铺站点(1) > 全局(0)。
     * seasonCfg 为淡旺季全局配置(season_enabled/season_intensity)，null 表示不启用。
     */
    public ReplenishResultVo calculateOne(ReplenishCalcSourceVo src,
                                   List<Map<String, Object>> rules,
                                   DaysalesFormula formula,
                                   String shopid,
                                   Map<String, Object> seasonCfg) {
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

        // ---- 淡旺季影响因子（近30天销量为基准，到货月档位为目标）----
        // 公式：档位比 = 到货月档位 / 当前月档位；预估月销量 = 近30天销量 × 档位比；
        //       影响因子 = 1 + (档位比 - 1) × 强度；生效日均 = 加权日均 × 影响因子。
        // 默认(关闭/强度0/无档位数据/档位全默认10) => 档位比=1 => 影响因子=1 => 对现有补货量零影响。
        SeasonInfo season = resolveSeason(src.getWorkbookDetail(), s30, today, arriveDate, seasonCfg);
        r.setBaseMonthSales(season.baseSales);
        r.setCurrentMonthTier(season.currentTier);
        r.setTargetMonthTier(season.targetTier);
        r.setSeasonIntensity(season.intensity);
        r.setSeasonFactor(BigDecimal.valueOf(season.factor).setScale(4, RoundingMode.HALF_UP));
        r.setForecastMonthSales(season.forecast == null ? null
                : BigDecimal.valueOf(season.forecast).setScale(2, RoundingMode.HALF_UP));
        double effAvg = avg * season.factor;

        // ---- 覆盖天数 / 断货日期（effAvg<=0 不除零）----
        if (effAvg > 0) {
            BigDecimal cover = BigDecimal.valueOf(position).divide(BigDecimal.valueOf(effAvg), 1, RoundingMode.HALF_UP);
            r.setCoverDays(cover);
            long stockoutDays = (long) (position / effAvg); // FBA可售口径的断货天数
            r.setStockoutDate(plusDays(today, (int) stockoutDays));
        }

        // ---- 建议补货量（库存位置法 + MOQ/包装取整；日均已按淡旺季因子调整）----
        if (dataEnough && effAvg > 0) {
            int target = (int) Math.ceil(effAvg * (leadDays + coverTarget));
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
    private SeasonInfo resolveSeason(String workbookDetail, int baseSales,
                                     Date today, Date arriveDate, Map<String, Object> seasonCfg) {
        SeasonInfo s = new SeasonInfo();
        s.baseSales = BigDecimal.valueOf(baseSales);
        s.intensity = BigDecimal.ZERO;
        // 全局开关与强度
        boolean enabled = seasonCfg != null && boolVal(seasonCfg.get("season_enabled"));
        double intensity = seasonCfg == null ? 0 : doubleVal(seasonCfg.get("season_intensity"));
        if (intensity < 0) intensity = 0;
        if (intensity > 1) intensity = 1;
        if (!enabled || intensity <= 0 || baseSales <= 0 || workbookDetail == null || workbookDetail.isEmpty()) {
            s.intensity = BigDecimal.valueOf(intensity).setScale(2, RoundingMode.HALF_UP);
            return s;
        }
        int[] weights = parsePeakSeasonWeights(workbookDetail);
        if (weights == null) return s;
        int currentMonth = monthOf(today);   // 1..12
        int targetMonth = monthOf(arriveDate);
        int currentTier = weights[currentMonth - 1];
        int targetTier = weights[targetMonth - 1];
        s.currentTier = currentTier;
        s.targetTier = targetTier;
        s.intensity = BigDecimal.valueOf(intensity).setScale(2, RoundingMode.HALF_UP);
        // 档位全为默认值(10)或当前档位无效 => 不施加影响
        if (currentTier <= 0 || targetTier <= 0) return s;
        double ratio = (double) targetTier / currentTier;
        s.forecast = baseSales * ratio;
        s.factor = 1 + (ratio - 1) * intensity;
        if (s.factor <= 0) s.factor = 0.0001; // 防止极端负因子
        return s;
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
        return DaysalesFormulaServiceImpl.getAvgSales(formula, summonth, sumseven, sumfifteen, openDay);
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
