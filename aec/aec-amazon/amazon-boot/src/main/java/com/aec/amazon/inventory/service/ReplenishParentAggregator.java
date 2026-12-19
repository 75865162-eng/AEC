package com.aec.amazon.inventory.service;

import com.aec.amazon.inventory.pojo.vo.ReplenishResultVo;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 补货建议「父SKU聚合」：把同一父SKU（亚马逊 Catalog API 拉回的 t_product_info.parentAsin 父关系，空则回退自身 msku）的多个子SKU行
 * 合并为一行，口径与销售利润页 parentsku 模式一致。
 *
 * <p>聚合规则：</p>
 * <ul>
 *   <li>可加指标求和：7/15/30日销量、加权日均(日耗率可加)、FBA/海外仓/国内仓/在途/预留、库存位置、目标库存、建议补货量、预估月销量；</li>
 *   <li>率值重算：覆盖天数 = 库存位置 ÷ 加权日均；断货日期按重算覆盖天数；</li>
 *   <li>权重类取按销量加权均值：淡旺季权重比、历史系数；</li>
 *   <li>状态取最严格子行：优先级(紧急&gt;高&gt;中&gt;低&gt;无需补货)、断货状态、计划状态(全部已加入计划才算已加入)；</li>
 *   <li>缺失保持 null，不补零。</li>
 * </ul>
 */
@Service
public class ReplenishParentAggregator {

    private static final String[] PRIORITY_ORDER = {"紧急", "高", "中", "低", "无需补货"};

    /**
     * 按 店铺 + 站点 + 父ASIN 分组合并（与商品分析「父ASIN」聚合同口径，保持首次出现顺序）。
     * 商品主档无 parentAsin 的独立SKU原样返回（无子行、不可展开）；有父ASIN的行合并为父行并把子SKU行挂到 children 下。
     */
    public List<ReplenishResultVo> aggregate(List<ReplenishResultVo> rows) {
        if (rows == null || rows.isEmpty()) return new ArrayList<>();
        Map<String, List<ReplenishResultVo>> groups = new LinkedHashMap<>();
        Map<String, Boolean> standalone = new LinkedHashMap<>();
        for (ReplenishResultVo r : rows) {
            if (r == null) continue;
            String parent = trim(r.getParentAsin());
            String key;
            if (parent.isEmpty()) {
                // 独立SKU：不归属任何父ASIN，保持自身为顶层行
                r.setChildCount(null);
                r.setChildren(null);
                r.setChildIds(null);
                r.setRowKey("C|" + r.getId());
                key = "S|" + r.getId();
                standalone.put(key, Boolean.TRUE);
            } else {
                key = "P|" + trim(r.getShopid()) + "|" + trim(r.getMarketplaceid()) + "|" + parent;
            }
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }
        List<ReplenishResultVo> out = new ArrayList<>(groups.size());
        for (Map.Entry<String, List<ReplenishResultVo>> e : groups.entrySet()) {
            if (Boolean.TRUE.equals(standalone.get(e.getKey()))) {
                out.add(e.getValue().get(0));
            } else {
                out.add(merge(e.getKey(), e.getValue()));
            }
        }
        return out;
    }

    private ReplenishResultVo merge(String key, List<ReplenishResultVo> list) {
        ReplenishResultVo first = list.get(0);
        String parentAsin = trim(first.getParentAsin());
        String parentMsku = firstNonEmpty(list, ReplenishResultVo::getParentMsku);
        if (parentMsku == null || parentMsku.trim().isEmpty()) parentMsku = parentAsin;

        ReplenishResultVo g = new ReplenishResultVo();
        g.setId(first.getId());
        g.setShopid(first.getShopid());
        g.setGroupid(first.getGroupid());
        g.setParentAsin(parentAsin);
        g.setParentMsku(parentMsku);
        g.setMsku(parentMsku);
        g.setSku(parentMsku);
        g.setMarketplaceid(first.getMarketplaceid());
        g.setMarket(first.getMarket());
        g.setShopName(first.getShopName());
        g.setImage(firstNonEmpty(list, ReplenishResultVo::getImage));
        g.setPname(firstNonEmpty(list, ReplenishResultVo::getPname));
        g.setOwner(firstNonEmpty(list, ReplenishResultVo::getOwner));
        g.setProductStatus(firstNonEmpty(list, ReplenishResultVo::getProductStatus));
        // 父行 ASIN 用父ASIN（子ASIN归各子行），与商品分析父行展示一致
        g.setAsin(parentAsin);
        g.setDataCutoff(list.stream().map(ReplenishResultVo::getDataCutoff).filter(Objects::nonNull).max(Date::compareTo).orElse(null));
        g.setFormula(first.getFormula());

        // 可加销量/库存/建议量
        g.setSalesToday(sumInt(list, ReplenishResultVo::getSalesToday));
        g.setSalesSeven(sumInt(list, ReplenishResultVo::getSalesSeven));
        g.setSalesFifteen(sumInt(list, ReplenishResultVo::getSalesFifteen));
        g.setSalesMonth(sumInt(list, ReplenishResultVo::getSalesMonth));
        g.setShippedT7(sumInt(list, ReplenishResultVo::getShippedT7));
        g.setShippedT30(sumInt(list, ReplenishResultVo::getShippedT30));
        g.setShippedT60(sumInt(list, ReplenishResultVo::getShippedT60));
        g.setShippedT90(sumInt(list, ReplenishResultVo::getShippedT90));
        g.setDataEnough(list.stream().anyMatch(r -> Boolean.TRUE.equals(r.getDataEnough())));
        g.setBaseMonthSales(sumDec(list, ReplenishResultVo::getBaseMonthSales));
        g.setCurrentMonthTier(first.getCurrentMonthTier());
        g.setTargetMonthTier(first.getTargetMonthTier());
        g.setSeasonIntensity(first.getSeasonIntensity());
        g.setSeasonFactor(weightedAvg(list, ReplenishResultVo::getSeasonFactor, ReplenishResultVo::getSalesMonth, 4));
        g.setForecastMonthSales(sumDec(list, ReplenishResultVo::getForecastMonthSales));
        g.setHistCoef(weightedAvg(list, ReplenishResultVo::getHistCoef, ReplenishResultVo::getAvgSales, 4));
        g.setHistIndex(weightedAvg(list, ReplenishResultVo::getHistIndex, ReplenishResultVo::getAvgSales, 4));
        g.setSysIndex(weightedAvg(list, ReplenishResultVo::getSysIndex, ReplenishResultVo::getAvgSales, 4));
        g.setHistoryDataStatus(firstNonEmpty(list, ReplenishResultVo::getHistoryDataStatus));
        g.setCalcVersion(first.getCalcVersion());

        g.setFbaAvailable(sumInt(list, ReplenishResultVo::getFbaAvailable));
        g.setFbaReserved(sumInt(list, ReplenishResultVo::getFbaReserved));
        g.setFbaInboundWorking(sumInt(list, ReplenishResultVo::getFbaInboundWorking));
        g.setFbaInboundShipped(sumInt(list, ReplenishResultVo::getFbaInboundShipped));
        g.setFbaInboundReceived(sumInt(list, ReplenishResultVo::getFbaInboundReceived));
        g.setOverseaQty(sumInt(list, ReplenishResultVo::getOverseaQty));
        g.setOverseaToFbaQty(sumInt(list, ReplenishResultVo::getOverseaToFbaQty));
        g.setDomesticQty(sumInt(list, ReplenishResultVo::getDomesticQty));
        g.setDomesticLockedQty(sumInt(list, ReplenishResultVo::getDomesticLockedQty));
        g.setPurchaseOnway(sumInt(list, ReplenishResultVo::getPurchaseOnway));
        g.setPurchaseUndelivered(sumInt(list, ReplenishResultVo::getPurchaseUndelivered));
        g.setAvailableForSale(sumInt(list, ReplenishResultVo::getAvailableForSale));
        g.setInventoryPosition(sumInt(list, ReplenishResultVo::getInventoryPosition));
        g.setTargetStock(sumNullableInt(list, ReplenishResultVo::getTargetStock));
        g.setSuggestQty(sumNullableInt(list, ReplenishResultVo::getSuggestQty));
        g.setFinalQty(sumNullableInt(list, ReplenishResultVo::getFinalQty));
        g.setMoq(first.getMoq());
        g.setPackSize(first.getPackSize());

        // 率值重算：加权日均(日耗率可加) → 覆盖天数 = 库存位置 ÷ 加权日均
        BigDecimal avg = sumDec(list, ReplenishResultVo::getAvgSales);
        g.setAvgSales(avg);
        double avgD = avg == null ? 0 : avg.doubleValue();
        if (avgD > 0) {
            BigDecimal cover = BigDecimal.valueOf(nz(g.getInventoryPosition()))
                    .divide(BigDecimal.valueOf(avgD), 1, RoundingMode.HALF_UP);
            g.setCoverDays(cover);
            long days = (long) (nz(g.getInventoryPosition()) / avgD);
            g.setStockoutDate(new Date(System.currentTimeMillis() + days * 86400000L));
        } else {
            g.setCoverDays(null);
            g.setStockoutDate(null);
        }

        // 周期取最长（保守），路径/建议日期取首条非空
        g.setLeadDays(list.stream().map(ReplenishResultVo::getLeadDays).filter(Objects::nonNull).max(Integer::compareTo).orElse(null));
        g.setLeadDetail(firstNonEmpty(list, ReplenishResultVo::getLeadDetail));
        g.setRouteType(first.getRouteType());
        g.setArriveDate(list.stream().map(ReplenishResultVo::getArriveDate).filter(Objects::nonNull).max(Date::compareTo).orElse(null));
        g.setSuggestPurchaseDate(firstNonNull(list, ReplenishResultVo::getSuggestPurchaseDate));
        g.setSuggestShipDate(firstNonNull(list, ReplenishResultVo::getSuggestShipDate));
        g.setSuggestArriveDate(firstNonNull(list, ReplenishResultVo::getSuggestArriveDate));
        g.setSuggestChannel(firstNonEmpty(list, ReplenishResultVo::getSuggestChannel));

        // 状态取最严格子行
        ReplenishResultVo worst = list.stream().min(Comparator.comparingInt(r -> priorityRank(r.getPriority()))).orElse(first);
        g.setPriority(worst.getPriority());
        g.setStockoutStatus(worst.getStockoutStatus());
        g.setReason("父SKU聚合（" + list.size() + " 个子SKU）：" + (worst.getReason() == null ? "" : worst.getReason()));
        boolean allInPlan = list.stream().allMatch(r -> "已加入计划".equals(r.getPlanStatus()));
        g.setPlanStatus(allInPlan ? "已加入计划" : "待处理");
        g.setRuleId(first.getRuleId());
        g.setRuleVersionId(first.getRuleVersionId());
        Date calc = list.stream().map(ReplenishResultVo::getCalcTime).filter(Objects::nonNull).max(Date::compareTo).orElse(null);
        g.setCalcTime(calc);
        g.setOpttime(first.getOpttime());

        g.setChildCount(list.size());
        List<Long> ids = new ArrayList<>();
        List<ReplenishResultVo> children = new ArrayList<>(list.size());
        for (ReplenishResultVo r : list) {
            if (r.getId() != null) ids.add(r.getId());
            // 子行清理父聚合专用字段，避免树形表格把子行误判为可展开父行
            r.setChildCount(null);
            r.setChildIds(null);
            r.setChildren(null);
            r.setParentAsin(parentAsin);
            r.setRowKey("C|" + r.getId());
            children.add(r);
        }
        g.setChildIds(ids);
        g.setChildren(children);
        g.setRowKey("P|" + trim(first.getShopid()) + "|" + trim(first.getMarketplaceid()) + "|" + parentAsin);
        return g;
    }

    /** 父SKU聚合行排序（与列表 sortField/order 对齐；空值排后）。 */
    public void sort(List<ReplenishResultVo> list, String sortField, String order, String priorityTop) {
        if (list == null || list.size() < 2) return;
        boolean asc = "asc".equalsIgnoreCase(order);
        Comparator<ReplenishResultVo> cmp = null;
        if ("coverDays".equals(sortField)) cmp = Comparator.comparing(ReplenishResultVo::getCoverDays, Comparator.nullsLast(BigDecimal::compareTo));
        else if ("avgSales".equals(sortField)) cmp = Comparator.comparing(ReplenishResultVo::getAvgSales, Comparator.nullsLast(BigDecimal::compareTo));
        else if ("finalQty".equals(sortField)) cmp = Comparator.comparing(ReplenishResultVo::getFinalQty, Comparator.nullsLast(Integer::compareTo));
        else if ("salesSeven".equals(sortField)) cmp = Comparator.comparing(ReplenishResultVo::getSalesSeven, Comparator.nullsLast(Integer::compareTo));
        else if ("salesFifteen".equals(sortField)) cmp = Comparator.comparing(ReplenishResultVo::getSalesFifteen, Comparator.nullsLast(Integer::compareTo));
        else if ("salesMonth".equals(sortField)) cmp = Comparator.comparing(ReplenishResultVo::getSalesMonth, Comparator.nullsLast(Integer::compareTo));
        else if ("priority".equals(sortField)) {
            Comparator<ReplenishResultVo> p = Comparator.comparingInt(r -> priorityRank(r.getPriority()));
            if (priorityTop != null && !priorityTop.isEmpty()) {
                p = Comparator.comparingInt((ReplenishResultVo r) -> priorityTop.equals(r.getPriority()) ? 0 : 1).thenComparing(p);
            }
            cmp = asc ? p : p.reversed();
        }
        if (cmp == null) return;
        if (asc) list.sort(cmp); else list.sort(cmp.reversed());
    }

    public static int priorityRank(String p) {
        if (p == null) return 9;
        for (int i = 0; i < PRIORITY_ORDER.length; i++) if (PRIORITY_ORDER[i].equals(p)) return i;
        return 9;
    }

    private static String trim(String s) { return s == null ? "" : s.trim(); }
    private static int nz(Integer i) { return i == null ? 0 : i; }

    private static int sumInt(List<ReplenishResultVo> list, java.util.function.Function<ReplenishResultVo, Integer> f) {
        int s = 0; for (ReplenishResultVo r : list) { Integer v = f.apply(r); if (v != null) s += v; } return s;
    }
    private static Integer sumNullableInt(List<ReplenishResultVo> list, java.util.function.Function<ReplenishResultVo, Integer> f) {
        boolean any = false; int s = 0;
        for (ReplenishResultVo r : list) { Integer v = f.apply(r); if (v != null) { any = true; s += v; } }
        return any ? s : null;
    }
    private static BigDecimal sumDec(List<ReplenishResultVo> list, java.util.function.Function<ReplenishResultVo, BigDecimal> f) {
        boolean any = false; BigDecimal s = BigDecimal.ZERO;
        for (ReplenishResultVo r : list) { BigDecimal v = f.apply(r); if (v != null) { any = true; s = s.add(v); } }
        return any ? s.setScale(2, RoundingMode.HALF_UP) : null;
    }
    private static BigDecimal weightedAvg(List<ReplenishResultVo> list,
                                          java.util.function.Function<ReplenishResultVo, BigDecimal> val,
                                          java.util.function.Function<ReplenishResultVo, ?> weight,
                                          int scale) {
        BigDecimal num = BigDecimal.ZERO, den = BigDecimal.ZERO;
        BigDecimal plain = null; int plainCnt = 0;
        for (ReplenishResultVo r : list) {
            BigDecimal v = val.apply(r); if (v == null) continue;
            plain = plain == null ? v : plain.add(v); plainCnt++;
            Object w = weight.apply(r);
            BigDecimal wb = w == null ? BigDecimal.ZERO : new BigDecimal(w.toString());
            if (wb.compareTo(BigDecimal.ZERO) > 0) { num = num.add(v.multiply(wb)); den = den.add(wb); }
        }
        if (den.compareTo(BigDecimal.ZERO) > 0) return num.divide(den, scale, RoundingMode.HALF_UP);
        if (plain != null) return plain.divide(BigDecimal.valueOf(plainCnt), scale, RoundingMode.HALF_UP);
        return null;
    }
    private static String firstNonEmpty(List<ReplenishResultVo> list, java.util.function.Function<ReplenishResultVo, String> f) {
        for (ReplenishResultVo r : list) { String v = f.apply(r); if (v != null && !v.trim().isEmpty()) return v; }
        return null;
    }
    private static <T> T firstNonNull(List<ReplenishResultVo> list, java.util.function.Function<ReplenishResultVo, T> f) {
        for (ReplenishResultVo r : list) { T v = f.apply(r); if (v != null) return v; }
        return null;
    }
}
