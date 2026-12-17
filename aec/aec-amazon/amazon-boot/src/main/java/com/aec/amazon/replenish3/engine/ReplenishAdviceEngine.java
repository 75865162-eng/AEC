package com.aec.amazon.replenish3.engine;

import com.aec.amazon.replenish3.pojo.entity.ProductReplenishScenario;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Calendar;
import java.util.Date;

/**
 * P3 补货建议引擎（无状态纯计算，可单测）。
 *
 * <p>口径（P0-P4 规划 7.4/7.5）：</p>
 * <ol>
 *   <li>建议补货量 = MAX(0, 目标库存 - FBA可售 - 有效在途)；目标库存 = 目标覆盖月数需求 + 安全库存。</li>
 *   <li>最晚发货日 = 预计断货日 - 总周期；总周期按分段(生产/国内/头程/清关/FBA入仓)分解,
 *       各段不重复扣减；复用 lead_detail 口径。</li>
 *   <li>旺季三阶段：PRE_SEASON(提前60天决策海运)/IN_SEASON(护库存控扩量)/POST_SEASON(控采购)/NORMAL。</li>
 *   <li>权重12月是相对需求指数，只触发重算与提前联动，不直接放大采购量。</li>
 * </ol>
 */
@Component
public class ReplenishAdviceEngine {

    public static final String CALC_VERSION = "v1.1.0-p3-advice";

    public static final String PH_PRE = "PRE_SEASON";
    public static final String PH_IN = "IN_SEASON";
    public static final String PH_POST = "POST_SEASON";
    public static final String PH_NORMAL = "NORMAL";
    public static final String PH_NEEDS_DATA = "NEEDS_DATA";

    static final int SEASON_LEAD_DAYS = 60;     // 旺季海运入仓缓冲：提前 60 天决策
    static final int PEAK_WEIGHT = 70;          // 权重 >=70 视为旺季
    static final int LOW_WEIGHT = 40;           // 权重 <=40 视为淡季
    static final int NEUTRAL_WEIGHT = 100;      // 中性指数

    /**
     * 计算补货建议量与目标库存（就地填充），返回同一实例。
     *
     * <p>v1.1.0 统一口径（与 P0 主引擎一致）：目标库存 = 日均 ×（补货周期 + 目标覆盖天数 + 安全库存天数）。
     * 安全库存天数不再硬编码 7，而是由规则 t_replenish_rule.safe_days 传入。</p>
     *
     * @param s             目标场景行
     * @param dailySales    日均需求（已含场景系数 + 历史叠加 + 季节系数，来自模拟）
     * @param fbaAvailable  FBA 可售
     * @param effectiveInbound 有效在途（按到货时间已过滤的确认在途，未扣 reserved 由调用方保证）
     * @param leadDays      补货总周期（生产+国内+头程+清关+FBA入仓，分段相加）
     * @param coverDays     目标覆盖天数（规则 target_cover_days）
     * @param safetyDays    安全库存天数（规则 safe_days）
     */
    public ProductReplenishScenario fillAdvice(ProductReplenishScenario s, BigDecimal dailySales,
                                               Integer fbaAvailable, Integer effectiveInbound,
                                               Integer leadDays, int coverDays, int safetyDays) {
        if (s == null) return null;
        if (dailySales == null || dailySales.compareTo(BigDecimal.ZERO) <= 0) {
            s.setSuggestQty(null); s.setTargetStock(null);
            return s;
        }
        int horizonDays = (leadDays == null ? 0 : leadDays) + Math.max(0, coverDays) + Math.max(0, safetyDays);
        BigDecimal targetQty = dailySales.multiply(BigDecimal.valueOf(horizonDays));
        int target = targetQty.setScale(0, RoundingMode.CEILING).intValue();
        int position = (fbaAvailable == null ? 0 : fbaAvailable) + (effectiveInbound == null ? 0 : effectiveInbound);
        s.setTargetStock(target);
        s.setSuggestQty(Math.max(0, target - position));
        return s;
    }

    /**
     * 最晚发货日 = 断货日 - 总周期（分段不重复扣减）。
     * totalLeadDays 来自补货引擎 lead_days（已是分段相加结果），此处直接扣减，不重复计算各段。
     *
     * @param stockoutDate 预计断货日（来自 P1 库存健康 / 逐日模拟）
     * @param totalLeadDays 总补货周期天数（采购+国内+头程+清关+FBA入仓，已分解不重复）
     * @param leadDetail    分段说明（可解释，原样保留）
     */
    public ProductReplenishScenario fillLatestShipDate(ProductReplenishScenario s, Date stockoutDate,
                                                       Integer totalLeadDays, String leadDetail) {
        if (s == null) return null;
        s.setLeadDetail(leadDetail);
        s.setTotalLeadDays(totalLeadDays);
        if (stockoutDate == null || totalLeadDays == null || totalLeadDays < 0) {
            s.setLatestShipDate(null);
            return s;
        }
        Calendar cal = Calendar.getInstance();
        cal.setTime(stockoutDate);
        cal.add(Calendar.DATE, -totalLeadDays);
        s.setLatestShipDate(cal.getTime());
        return s;
    }

    /**
     * 旺季三阶段判定。读目标月及其前后月权重（相对需求指数，10~100）。
     *
     * @param targetMonth 目标月(1~12)
     * @param weightOfMonth 取某月权重的函数（子级优先/父级继承由调用方解析）
     * @return 阶段代码
     */
    public String seasonPhase(int targetMonth, java.util.function.IntFunction<Integer> weightOfMonth) {
        Integer cur = weightOfMonth.apply(targetMonth);
        if (cur == null) return PH_NEEDS_DATA;
        int prev = nz(weightOfMonth.apply(prevMonth(targetMonth)));
        int next = nz(weightOfMonth.apply(nextMonth(targetMonth)));

        boolean curPeak = cur >= PEAK_WEIGHT;
        boolean prevPeak = prev >= PEAK_WEIGHT;
        boolean nextPeak = next >= PEAK_WEIGHT;

        if (!curPeak && nextPeak) return PH_PRE;      // 当前淡/正常，下月旺季 → 准备期（提前备货）
        if (curPeak) return PH_IN;                    // 当前旺季 → 增长期
        if (prevPeak && !curPeak) return PH_POST;     // 上月旺季、当前回落 → 回落期
        if (cur <= LOW_WEIGHT) return PH_NORMAL;      // 淡季，常态
        return PH_NORMAL;
    }

    /** 阶段对应的补货/广告联动动作说明（供前端展示） */
    public String phaseAction(String phase) {
        if (PH_PRE.equals(phase)) return "旺季前准备:提前约60天安排海运采购,测试广告关键词,检查覆盖";
        if (PH_IN.equals(phase)) return "旺季中增长:保护库存,按供给控制广告扩量,监控断货与补货衔接";
        if (PH_POST.equals(phase)) return "旺季后回落:控制采购,降无效广告,防旺季采购变淡季积压";
        if (PH_NEEDS_DATA.equals(phase)) return "NEEDS_DATA:无季节权重,不提前联动,须人工确认";
        return "常态:按常规节奏补货与投放";
    }

    private int prevMonth(int m) { return m == 1 ? 12 : m - 1; }
    private int nextMonth(int m) { return m == 12 ? 1 : m + 1; }
    private int nz(Integer v) { return v == null ? NEUTRAL_WEIGHT : v; }
}
