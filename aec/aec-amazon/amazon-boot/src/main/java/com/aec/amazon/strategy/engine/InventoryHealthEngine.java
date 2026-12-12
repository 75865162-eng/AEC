package com.aec.amazon.strategy.engine;

import com.aec.amazon.strategy.pojo.entity.ProductInventoryHealth;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * P1 库存健康度分档引擎（核心，无状态纯计算，可单测）。
 *
 * <p>口径（P0-P4 规划 5.4）：</p>
 * <ul>
 *   <li>库存覆盖量：当前 FBA 可售能支撑多久（coverMonths）。</li>
 *   <li>库存供给量：FBA 可售 + 确认在途能支撑多久（supplyMonths）。</li>
 *   <li>五档风险优先：马上断货 &gt; 库存不足 &gt; 库存合适 &gt; 库存冗余；严重积压(>5月)独立标记。</li>
 *   <li>数据不足（无有效销量/无覆盖天数）返回 NEEDS_DATA，不补零、不给不可靠分档。</li>
 *   <li>在途按到货时间：断货日早于到货日 = 断货缺口（马上断货）。</li>
 * </ul>
 */
@Component
public class InventoryHealthEngine {

    public static final String CALC_VERSION = "v1.0.0-p1";

    // 五档
    public static final String S_OUT = "马上断货";
    public static final String S_LOW = "库存不足";
    public static final String S_OK = "库存合适";
    public static final String S_HIGH = "库存冗余";
    public static final String S_NEEDS_DATA = "NEEDS_DATA";

    static final BigDecimal LOW_BOUND = new BigDecimal("2.5");   // < 2.5 月 = 库存不足
    static final BigDecimal HIGH_BOUND = new BigDecimal("3.5");  // > 3.5 月 = 库存冗余
    static final BigDecimal OVERSTOCK = new BigDecimal("5");     // > 5 月 = 严重积压

    /**
     * 就地计算库存健康分档。输入为补货结果映射来的原始字段，输出健康状态与风险等级。
     *
     * @param h 含 salesMonth/fbaAvailable/inboundConfirmed/coverDays/stockoutDate/arriveDate
     * @return 同一实例
     */
    public ProductInventoryHealth evaluate(ProductInventoryHealth h) {
        if (h == null) return null;

        BigDecimal sales = h.getSalesMonth() == null ? BigDecimal.ZERO : BigDecimal.valueOf(h.getSalesMonth());
        Integer fba = h.getFbaAvailable();
        Integer inbound = h.getInboundConfirmed() == null ? 0 : h.getInboundConfirmed();

        // ---- 覆盖月数（当前 FBA 角度）与供给月数（FBA+在途角度）----
        if (sales.compareTo(BigDecimal.ZERO) <= 0) {
            // 无有效销量：不可靠，NEEDS_DATA，不补零、不算覆盖月数
            h.setCoverMonths(null);
            h.setSupplyMonths(null);
            h.setDataEnough(false);
            h.setHealthStatus(S_NEEDS_DATA);
            h.setRiskLevel(null);
            h.setOverstockFlag(false);
            h.setGapDays(null);
            h.setCalcVersion(CALC_VERSION);
            return h;
        }

        BigDecimal fbaBd = BigDecimal.valueOf(fba == null ? 0 : fba);
        BigDecimal supplyQty = fbaBd.add(BigDecimal.valueOf(inbound));
        h.setCoverMonths(fbaBd.divide(sales, 2, RoundingMode.HALF_UP));
        h.setSupplyMonths(supplyQty.divide(sales, 2, RoundingMode.HALF_UP));
        h.setDataEnough(h.getCoverDays() != null);

        // ---- 断货缺口：断货日早于到货日 ----
        int gapDays = 0;
        if (h.getStockoutDate() != null && h.getArriveDate() != null) {
            long gap = (h.getArriveDate().getTime() - h.getStockoutDate().getTime()) / 86400000L;
            gapDays = (int) gap;
        }
        h.setGapDays(gapDays);

        BigDecimal supply = h.getSupplyMonths();

        // ---- 风险优先分档 ----
        // 1) 马上断货：到货晚于断货日（有缺口）或 FBA 覆盖极低（<0.5月）
        boolean outBeforeArrive = h.getStockoutDate() != null && gapDays > 0;
        boolean fbaCritical = h.getCoverMonths().compareTo(new BigDecimal("0.5")) < 0;
        if (outBeforeArrive || fbaCritical) {
            h.setHealthStatus(S_OUT);
            h.setRiskLevel(1);
        }
        // 2) 库存不足：总供给 < 2.5 月
        else if (supply.compareTo(LOW_BOUND) < 0) {
            h.setHealthStatus(S_LOW);
            h.setRiskLevel(2);
        }
        // 5) 严重积压：供给 > 5 月（作为独立标记，状态归为库存冗余）
        else if (supply.compareTo(OVERSTOCK) > 0) {
            h.setHealthStatus(S_HIGH);
            h.setRiskLevel(4);
            h.setOverstockFlag(true);
        }
        // 4) 库存冗余：2.5~3.5 之外且 >3.5
        else if (supply.compareTo(HIGH_BOUND) > 0) {
            h.setHealthStatus(S_HIGH);
            h.setRiskLevel(4);
            h.setOverstockFlag(false);
        }
        // 3) 库存合适：2.5 ~ 3.5 月
        else {
            h.setHealthStatus(S_OK);
            h.setRiskLevel(3);
            h.setOverstockFlag(false);
        }

        // 严重积压独立标记（即使其他档也标记，不互相覆盖）
        if (supply.compareTo(OVERSTOCK) > 0) {
            h.setOverstockFlag(true);
        }

        h.setCalcVersion(CALC_VERSION);
        return h;
    }

    /** 库存健康标签代码（B维） */
    public String healthTagCode(String healthStatus) {
        if (healthStatus == null) return "NEEDS_DATA";
        switch (healthStatus) {
            case S_OUT: return "B_OUT_OF_STOCK";
            case S_LOW: return "B_LOW";
            case S_OK: return "B_HEALTHY";
            case S_HIGH: return "B_OVERSTOCK";
            default: return "NEEDS_DATA";
        }
    }

    /** 生命周期标签代码（A维）：按上架天数 + 月销量。数据缺失返回 NEEDS_DATA。 */
    public String lifecycleTagCode(Integer openDays, Integer salesMonth) {
        if (openDays == null || openDays < 0) return "NEEDS_DATA";
        if (openDays <= 30) return "A_NEW";           // 新品期
        if (openDays <= 90) return "A_GROWTH";        // 成长期
        Integer sales = salesMonth == null ? 0 : salesMonth;
        if (sales <= 0) return "A_DECLINE";           // 有上架时长但无销量 = 衰退/停滞
        return "A_MATURE";                            // 成熟期
    }
}
