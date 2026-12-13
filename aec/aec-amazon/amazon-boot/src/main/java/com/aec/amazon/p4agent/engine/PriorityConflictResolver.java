package com.aec.amazon.p4agent.engine;

import com.aec.amazon.p4agent.pojo.dto.DecisionContext;
import com.aec.amazon.p4agent.pojo.dto.ShadowDecision;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Map;

/**
 * P4 五级优先级 + 冲突检测引擎（纯计算，无 Spring 依赖副作用，可单测）。
 *
 * <p>机器可执行优先级（规划 9.5，高优先级覆盖低优先级）：
 * <pre>
 * IF 数据异常/过期/无权限        → BLOCKED（P0 门禁，最高）
 * ELSE IF 马上断货/补货来不及     → 库存保护（P1，覆盖扩量）
 * ELSE IF 清库存/停止补货/人工锁定 → 遵守经营目标（P2）
 * ELSE IF 利润风险/广告浪费        → 控成本（P3）
 * ELSE IF 库存冗余/增长/旺季机会   → 扩量（P4）
 * </pre>
 *
 * <p>安全红线：本引擎只输出"建议草稿"三态，永不写亚马逊、不下采购单、不改经营规则；
 * 人工锁定（E12）、数据门禁（E07）、缺关键数据均按 BLOCKED/NEEDS_DATA 处理，严禁臆造动作。</p>
 */
@Component
public class PriorityConflictResolver {

    public static final String RULE_VERSION = "v1.0.0-p4-shadow";

    // 三态
    public static final String S_EXECUTABLE = "EXECUTABLE_DRAFT";
    public static final String S_REVIEW = "NEEDS_REVIEW";
    public static final String S_BLOCKED = "BLOCKED";

    // 五级优先级
    public static final String P0 = "P0"; // 数据门禁
    public static final String P1 = "P1"; // 库存保护
    public static final String P2 = "P2"; // 经营目标
    public static final String P3 = "P3"; // 控成本
    public static final String P4 = "P4"; // 扩量

    // 经营动作
    public static final String A_HOLD = "HOLD";
    public static final String A_CONTROL_SALES = "CONTROL_SALES";
    public static final String A_CLEAR_STOCK = "CLEAR_STOCK";
    public static final String A_PROTECT_PROFIT = "PROTECT_PROFIT";
    public static final String A_BALANCE = "BALANCE";
    public static final String A_ACCELERATE = "ACCELERATE_TURNOVER";
    public static final String A_NEEDS_DATA = "NEEDS_DATA";

    /**
     * 主入口：对一个决策上下文做五级优先级判定 + 冲突检测，输出影子决策草稿。
     */
    public ShadowDecision resolve(DecisionContext in) {
        ShadowDecision out = new ShadowDecision();
        out.setSku(in.getSku());
        out.setAsin(in.getAsin());
        out.setMarketplaceid(in.getMarketplaceid());
        out.setDecisionPeriod(in.getDecisionPeriod());
        out.setRuleVersion(RULE_VERSION);
        out.setCalcTime(new java.util.Date());
        out.setShadow(true); // 恒为影子
        out.setDecisionId(buildDecisionId(in));

        attachEvidence(out, in);

        // ===== P0 门禁（最高）：DHC 数据质量问题 / 数据异常 / 人工锁定 → BLOCKED =====
        // P0-6：数据质量中心未闭环 P0 问题（仅关联对象命中），按数据真实性红线禁止自动决策。
        // 闸门字段为 null 表示未接入检测，不触发门禁（保持影子模式既有行为，避免误伤）。
        boolean dqP0 = in.getDqOpenP0Count() != null && in.getDqOpenP0Count() > 0;
        if (dqP0) {
            out.getConflicts().add("DQ P0 数据质量问题未闭环(" + in.getDqOpenP0Count() + ")，禁止自动决策");
            return blocked(out, P0, "数据质量中心命中未闭环P0问题，禁止自动决策（数据门禁）",
                    "关联对象存在未闭环P0数据质量问题，暂停依赖该数据的自动动作，待监测中心闭环后重算");
        }
        if (isTrue(in.getDataStale())) {
            return blocked(out, P0, "数据异常或过期，禁止自动决策（数据门禁）",
                    "关键数据已过期，暂停依赖该数据的自动动作，待数据刷新后重算");
        }
        if (isTrue(in.getManuallyLocked())) {
            return blocked(out, P0, "人工锁定商品，AI 不得自动覆盖",
                    "运营已锁定该商品，所有自动建议暂停，等待人工解除");
        }
        // 广告报表未更新（E07）：暂停依赖广告数据的自动动作，但仍可做库存保护
        boolean adDataStale = Boolean.FALSE.equals(in.getAdReportFresh());

        // ===== 关键数据缺失：利润/预测/库存健康全缺 → NEEDS_DATA（不臆造）=====
        boolean noProfit = in.getGrossMargin() == null && in.getUnitContributionProfit() == null;
        boolean noForecast = in.getForecast30() == null;
        boolean noHealth = isBlank(in.getHealthStatus()) && isBlank(in.getHealthTag())
                && isBlank(in.getReplenishAlert());
        if (noProfit && noForecast && noHealth) {
            return blocked(out, P0, "关键数据全缺失（利润/预测/库存），不生成广告动作",
                    "生命周期标签/库存健康状态/利润口径/需求预测均缺失，按数据真实性红线不臆造动作");
        }

        // ===== 8 类冲突检测（不直接改状态，作为提示 + 影响最终态）=====
        detectConflicts(out, in);

        // ===== P1 库存保护：马上断货 / 补货来不及，覆盖扩量 =====
        boolean stockout = "S_OUT".equals(in.getHealthStatus())
                || "B_OUT_OF_STOCK".equals(in.getHealthTag())
                || "STOCKOUT".equals(in.getReplenishAlert())
                || (in.getFirstStockoutDay() != null && in.getFirstStockoutDay() <= 7);
        boolean growthIntent = "A_GROWTH".equals(in.getLifecycleTag()) || "A_NEW".equals(in.getLifecycleTag());
        if (stockout) {
            out.setPriority(P1);
            out.setPriorityReason("库存保护优先：存在马上断货/补货来不及，覆盖任何扩量倾向");
            out.setAction(A_CONTROL_SALES);
            out.setAdGoal("控制销售速度，延长在架时长；禁止盲目扩量/提竞价");
            out.setReplenishGoal("紧急补货 + 评估最晚发货日；在途不足则控制广告节奏");
            out.setAnalysisNote("断货风险为最高业务约束，利润与增长目标均让位于库存保护（草稿，需人工确认）");
            // 断货场景，即使其它数据齐全，也需人工确认补货可行性 → NEEDS_REVIEW
            return review(out);
        }

        // ===== P2 经营目标：清库存 / 人工策略指令，但守住利润底线 =====
        boolean clearStock = "C_CLEAR_STOCK".equals(in.getStrategyTag())
                || "B_OVERSTOCK".equals(in.getHealthTag())
                || "S_HIGH".equals(in.getHealthStatus())
                || "OVERSTOCK".equals(in.getReplenishAlert());
        if (clearStock) {
            // 冲突：高库存但 ACOS 严重亏损 → 不无条件扩量
            boolean acosBad = in.getAcos7() != null && in.getAcos7().compareTo(new BigDecimal("0.6")) > 0;
            out.setPriority(P2);
            out.setPriorityReason("遵守经营目标：清库存/冗余去化，但守住利润底线");
            out.setAction(A_CLEAR_STOCK);
            if (acosBad) {
                out.getConflicts().add("C1 高库存但ACOS严重亏损：不无条件扩量，先判断去库存利润空间");
                out.setAdGoal("控制广告花费，仅在盈亏平衡内去化；先核算利润空间");
            } else {
                out.setAdGoal("加快周转，清理冗余库存（利润约束内）");
            }
            out.setReplenishGoal("停止常规补货，切换清货目标");
            out.setAnalysisNote("清库存为特殊经营目标，不忽略利润底线（草稿，需人工确认）");
            return review(out);
        }

        // 人工锁定已由 P0 处理；成长意图不因库存不足盲目扩量（P1 已覆盖断货）

        // ===== P3 控成本：利润风险 / 广告浪费 =====
        boolean marginRisk = in.getGrossMargin() != null && in.getGrossMargin().compareTo(BigDecimal.ZERO) < 0;
        boolean adWaste = adDataStale ? false
                : (in.getAcos7() != null && in.getAcos7().compareTo(new BigDecimal("0.8")) > 0
                   && (in.getAdOrders7() == null || in.getAdOrders7() == 0));
        if (marginRisk || adWaste) {
            out.setPriority(P3);
            out.setPriorityReason("控制成本：存在利润风险或广告浪费");
            out.setAction(A_PROTECT_PROFIT);
            out.setAdGoal("降低/暂停高浪费广告，保护利润；不盲目提价");
            out.setReplenishGoal("维持现有补货节奏，避免扩大资金占用");
            out.setAnalysisNote("利润为底线，控成本优先于扩量（草稿，需人工确认）");
            return review(out);
        }

        // 广告报表未更新：暂停依赖广告数据的动作，但可给出补货/库存草稿
        if (adDataStale) {
            out.getConflicts().add("E07 广告报表未更新：暂停依赖广告数据的自动动作");
        }

        // ===== P4 扩量：库存冗余/增长/旺季机会 =====
        boolean seasonOpp = "PRE_SEASON".equals(in.getSeasonPhase()) || "IN_SEASON".equals(in.getSeasonPhase());
        boolean healthOk = "S_OK".equals(in.getHealthStatus()) || "B_HEALTHY".equals(in.getHealthTag());
        if (growthIntent || seasonOpp || (healthOk && isPositive(in.getForecast30()))) {
            // 冲突：新品期但库存不足 → 不盲目扩量（P1 断货已拦截；这里处理低库存但未断货）
            boolean lowStock = "S_LOW".equals(in.getHealthStatus()) || "B_LOW".equals(in.getHealthTag());
            if (lowStock) {
                out.getConflicts().add("C3 新品/增长期但库存偏低：控制扩量幅度，先补货");
                out.setAction(A_BALANCE);
            } else {
                out.setAction(A_ACCELERATE);
            }
            out.setPriority(P4);
            out.setPriorityReason("扩大销售：库存健康/增长期/旺季机会");
            out.setAdGoal(seasonOpp ? "旺季前协同扩量，注意补货提前期" : "在利润与库存约束内扩大销售");
            out.setReplenishGoal("旺季备货/增长补货，按逐日模拟缺口确定");
            out.setAnalysisNote("扩量动作均受利润底线+库存约束+人工锁定+数据门禁约束（草稿，需人工确认）");
            return review(out);
        }

        // ===== 兜底：数据不足以支撑明确动作 → NEEDS_DATA =====
        out.setPriority(P3);
        out.setPriorityReason("未命中明确决策条件，数据不足以支撑动作");
        out.setAction(A_NEEDS_DATA);
        out.setAdGoal(null);
        out.setReplenishGoal(null);
        out.setAnalysisNote("关键数据不完整，按数据真实性红线不生成广告/补货动作");
        return blocked(out, P3, "不足以支撑明确决策", "补齐生命周期/库存健康/利润/预测数据后重算");
    }

    /** 8 类冲突检测库（规划 8.3）：把命中项写入 conflicts，作为留痕与人工审核提示 */
    private void detectConflicts(ShadowDecision out, DecisionContext in) {
        // P0-6 DHC P1 数据质量问题：仅关联对象命中，降级为 NEEDS_REVIEW（不整站阻断）
        if (in.getDqOpenP1Count() != null && in.getDqOpenP1Count() > 0) {
            out.getConflicts().add("DQ P1 数据质量问题未闭环(" + in.getDqOpenP1Count() + ")，须人工复核后执行");
        }
        // C7 高曝光低CTR但ACOS低：不只因 CTR 低降价
        if (in.getAdImpressions7() != null && in.getAdImpressions7() > 1000
                && in.getCtr7() != null && in.getCtr7().compareTo(new BigDecimal("0.005")) < 0) {
            out.getConflicts().add("C7 高曝光低CTR：优化Listing/流量质量，不因CTR低直接降价");
        }
        // C5 旺季将至但补货赶不上
        if ("PRE_SEASON".equals(in.getSeasonPhase()) && isTrue(in.getShipUrgent())) {
            out.getConflicts().add("C5 旺季将至但补货赶不上：评估广告控制与替代库存方案");
        }
        // C2 低库存但ACOS很低：不无限提价
        boolean lowStock = "S_LOW".equals(in.getHealthStatus()) || "B_LOW".equals(in.getHealthTag());
        if (lowStock && in.getAcos7() != null && in.getAcos7().compareTo(new BigDecimal("0.15")) < 0) {
            out.getConflicts().add("C2 低库存但ACOS很低：控制销售速度，不无限提价");
        }
        // C4 清库存但广告无订单：检查产品竞争力
        if (in.getAdSpend7() != null && in.getAdSpend7().compareTo(BigDecimal.ZERO) > 0
                && in.getAdOrders7() != null && in.getAdOrders7() == 0) {
            out.getConflicts().add("C4 广告有花费无订单：检查产品竞争力，不只提竞价");
        }
        // C6 库存合适但Campaign预算不足（无预算字段时跳过，避免臆造）
        // E04/E05 低基数保护：权重/增长不得放大
        if (isTrue(in.getLowBaseRisk()) || "LOW".equals(in.getForecastConfidence())) {
            out.getConflicts().add("E04 低基数/低置信度：禁止放大预测与预算，须人工确认");
        }
    }

    private void attachEvidence(ShadowDecision out, DecisionContext in) {
        Map<String, Object> e = out.getEvidence();
        e.put("dataScope", "db_amazon P0~P3 真实结果表");
        e.put("sku", in.getSku());
        e.put("marketplaceid", in.getMarketplaceid());
        e.put("lifecycleTag", in.getLifecycleTag());
        e.put("healthTag", in.getHealthTag());
        e.put("healthStatus", in.getHealthStatus());
        e.put("seasonPhase", in.getSeasonPhase());
        e.put("forecast30", in.getForecast30());
        e.put("forecastConfidence", in.getForecastConfidence());
        e.put("grossMargin", in.getGrossMargin());
        e.put("acos7", in.getAcos7());
        e.put("ruleVersion", RULE_VERSION);
        e.put("calcVersion", "v1.0.0-p4-shadow");
        e.put("shadow", true);
        // P0-6 DQ 闸门证据（可追溯到监测中心源头；null 表示未接入检测）
        e.put("dqOpenP0Count", in.getDqOpenP0Count());
        e.put("dqOpenP1Count", in.getDqOpenP1Count());
        e.put("dqGateEvidence", in.getDqGateEvidence());
    }

    /** 生成稳定决策 ID：sku|market|period|ruleVersion 的 MD5，防重复执行 */
    public String buildDecisionId(DecisionContext in) {
        String raw = String.join("|",
                nz(in.getSku()), nz(in.getMarketplaceid()), nz(in.getDecisionPeriod()), RULE_VERSION);
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    private ShadowDecision blocked(ShadowDecision d, String p, String reason, String note) {
        d.setPriority(p);
        d.setDecisionState(S_BLOCKED);
        d.setAction(A_HOLD);
        d.setBlockedReason(reason);
        d.setAnalysisNote(note);
        return d;
    }

    private ShadowDecision review(ShadowDecision d) {
        // EXECUTABLE_DRAFT 仅表示"可人工确认执行的草稿"，永不自动执行；命中冲突则须人工审核
        d.setDecisionState(d.getConflicts().isEmpty() ? S_EXECUTABLE : S_REVIEW);
        return d;
    }

    private boolean isTrue(Boolean b) { return Boolean.TRUE.equals(b); }
    private boolean isBlank(String s) { return s == null || s.isEmpty() || "NEEDS_DATA".equals(s); }
    private boolean isPositive(BigDecimal b) { return b != null && b.compareTo(BigDecimal.ZERO) > 0; }
    private String nz(String s) { return s == null ? "" : s; }
}
