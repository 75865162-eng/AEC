package com.aec.amazon.adv.strategy.service;

import com.aec.amazon.adv.strategy.engine.FunnelDiagnosisService;
import com.aec.amazon.adv.strategy.engine.MatrixStrategyResolver;
import com.aec.amazon.adv.strategy.pojo.dto.StrategyDecision;
import com.aec.amazon.adv.strategy.pojo.dto.StrategyInput;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * P2 广告策略决策引擎（核心，无状态纯计算，可单测）。
 *
 * <p>口径（P0-P4 规划 6.3/6.5）：</p>
 * <ul>
 *   <li>四层决策链 L1产品→L2 Campaign→L3关键词→L4库存，相互校验，禁止跳层。</li>
 *   <li>跨层冲突红线：L1扩量 但 L4马上断货 → 以断货为约束，不扩量。</li>
 *   <li>三态输出：EXECUTABLE_DRAFT / NEEDS_REVIEW / BLOCKED。</li>
 *   <li>Draft 不直接写亚马逊：state/bid 互斥，P 列备注含原价/库存/规则，人工审核后 confirm。</li>
 * </ul>
 */
@Service
public class AdStrategyDecisionService {

    public static final String RULE_VERSION = "v1.0.0-p2";

    // 三态
    public static final String STATE_EXECUTABLE = "EXECUTABLE_DRAFT";
    public static final String STATE_REVIEW = "NEEDS_REVIEW";
    public static final String STATE_BLOCKED = "BLOCKED";

    private final MatrixStrategyResolver matrix = new MatrixStrategyResolver();
    private final FunnelDiagnosisService funnel = new FunnelDiagnosisService();

    /** 对单个商品做完整经营决策 */
    public StrategyDecision decide(StrategyInput in) {
        StrategyDecision d = new StrategyDecision();
        d.setSku(in.getSku()); d.setAsin(in.getAsin()); d.setMarketplaceid(in.getMarketplaceid());
        d.setRuleVersion(RULE_VERSION);

        // ---- 数据充分性：缺关键标签/数据 → BLOCKED，不臆造决策 ----
        List<String> missing = new ArrayList<>();
        if (isBlank(in.getLifecycleTag()) || "NEEDS_DATA".equals(in.getLifecycleTag())) missing.add("生命周期标签");
        if (isBlank(in.getHealthStatus())) missing.add("库存健康状态");
        if (Boolean.FALSE.equals(in.getDataEnough())) missing.add("数据不足标记");
        if (!missing.isEmpty()) {
            d.setDecisionState("BLOCKED");
            d.setReason("关键数据缺失,不生成广告动作: " + String.join("/", missing)
                    + (isNotBlank(in.getNeedsDataReason()) ? "(" + in.getNeedsDataReason() + ")" : ""));
            d.setSummary("数据不足,阻断决策,等待补数据");
            d.setL1Product("BLOCKED-数据不足");
            return d;
        }

        // ---- 策略矩阵 ----
        MatrixStrategyResolver.Matrix mx = matrix.resolve(in);
        d.setAdGoal(mx.adGoal); d.setBidStrategy(mx.bidStrategy); d.setBudgetStrategy(mx.budgetStrategy);

        // ---- L1 产品级：是否加速/控广告 ----
        boolean outOfStock = "马上断货".equals(in.getHealthStatus()) || "B_OUT_OF_STOCK".equals(nvl(in.getHealthTag()))
                || (in.getGapDays() != null && in.getGapDays() > 0);
        // 扩量倾向：加快周转 / 加速新品成长 / 加速去库存（清库存也有扩量倾向）
        boolean expand = "加快周转".equals(mx.adGoal) || "加速新品成长".equals(mx.adGoal)
                || "加速去库存(利润约束内)".equals(mx.adGoal);
        String l1;
        if (outOfStock) l1 = "控销售速度:库存即将断货,优先保障供给";
        else if (expand) l1 = "积极扩量:库存充裕,提升有效流量";
        else l1 = "维持节奏:" + mx.adGoal;
        d.setL1Product(l1);

        // ---- L2 Campaign 级 ----
        String l2;
        if (outOfStock) l2 = "严格控制预算,削减低效Campaign";
        else if (expand) l2 = "预算向高转化Campaign倾斜,检查预算是否不足";
        else l2 = mx.budgetStrategy;
        d.setL2Campaign(l2);

        // ---- 漏斗诊断 → L3 关键词级 ----
        FunnelDiagnosisService.Diagnosis diag = new FunnelDiagnosisService().diagnose(in);
        d.setFunnelDiagnosis(diag.status + ": " + diag.problem);
        d.setFunnelAction(diag.action);
        d.setL3Keyword(buildKeywordAction(diag.status, in));

        // ---- L4 库存级 ----
        String l4;
        if (outOfStock) {
            l4 = "库存告急" + (in.getGapDays() != null ? "(断货缺口" + in.getGapDays() + "天)" : "")
                 + ":立即查补货/最晚发货,暂停非必要采购";
        } else if ("库存冗余".equals(in.getHealthStatus()) || "B_OVERSTOCK".equals(nvl(in.getHealthTag()))) {
            l4 = "库存冗余:评估加速销售,减采购";
        } else {
            l4 = "库存正常:按目标供给3个月节奏";
        }
        d.setL4Inventory(l4);

        // ---- 跨层冲突检测（红线）----
        if (expand && outOfStock) {
            d.getConflicts().add("L1扩量 vs L4马上断货 → 以断货为约束,不扩量");
        }
        // 清库存利润底线（P2-A5）
        if ("F_CLEARANCE".equals(nvl(in.getGoalTag()))) {
            String guard = matrix.clearanceGuard(in);
            if (guard != null) d.getConflicts().add("清库存策略校验: " + guard);
        }

        // ---- 冲突消解后重定 L1/L2 ----
        if (!d.getConflicts().isEmpty() && expand && outOfStock) {
            d.setL1Product("冲突消解:断货优先 → 控广告,不扩量");
            d.setL2Campaign("严格控制预算");
        }

        // ---- 三态判定 ----
        if (!d.getConflicts().isEmpty()) {
            d.setDecisionState(STATE_REVIEW);
            d.setReason("存在跨层冲突,需人工审查: " + String.join("; ", d.getConflicts()));
        } else if ("NEEDS_DATA".equals(diag.status) || "ZERO_ORDER".equals(diag.status)) {
            d.setDecisionState(STATE_REVIEW);
            d.setReason("广告漏斗数据受限,生成草稿但需人工复核");
        } else {
            d.setDecisionState(STATE_EXECUTABLE);
            d.setReason("数据充分且策略明确");
        }

        // ---- 决策摘要（完整语句，不是单点竞价）----
        d.setSummary(buildSummary(in, mx, diag, outOfStock));

        // ---- Draft 草稿（不写亚马逊；state/bid 互斥 + P列备注）----
        if (!STATE_BLOCKED.equals(d.getDecisionState())) {
            d.setDraftActions(buildDrafts(in, d, diag));
        }
        return d;
    }

    /** L3 关键词动作：按漏斗阶段定位，不一看到ACOS高就降价 */
    private String buildKeywordAction(String funnelStatus, StrategyInput in) {
        switch (funnelStatus) {
            case "LOW_IMPRESSION": return "曝光不足:查投放资格/加词/适度提竞价,不一味加价";
            case "LOW_CTR": return "高曝光低CTR:优化主图/相关性,关键词先观察不降价";
            case "ZERO_ORDER": return "高花费无订单:降价或暂停低效词,保护预算";
            case "ACOS_HIGH": return "ACOS高于盈亏平衡:先查转化和利润,高效词保护/低效词降价";
            case "NEEDS_DATA": return "数据不足:不调价,保留观察";
            default: return "按ACOS/转化率微调:高效词保护,低效词降价,拓展相关词";
        }
    }

    /** Draft 动作行：state/bid 互斥，P列备注含原价/库存/规则 */
    private List<StrategyDecision.DraftAction> buildDrafts(StrategyInput in, StrategyDecision d,
                                                            FunnelDiagnosisService.Diagnosis diag) {
        List<StrategyDecision.DraftAction> list = new ArrayList<>();
        boolean outOfStock = "马上断货".equals(in.getHealthStatus());

        // 规则1：马上断货 → 暂停低效词(state)，保留利润词
        if (outOfStock) {
            StrategyDecision.DraftAction a = baseAction(in);
            a.setState("paused");
            a.setBid(null); // state/bid 互斥
            a.setRemark("P备注:马上断货/库存" + nvl(in.getHealthStatus())
                    + "/规则=控低效词;" + RULE_VERSION);
            list.add(a);
            return list;
        }

        // 规则2：库存冗余 + 低ACOS + 漏斗健康 → 提价扩量(bid)
        if ("库存冗余".equals(in.getHealthStatus())
                && in.getAcos7() != null && in.getBreakEvenAcos() != null
                && in.getAcos7().compareTo(in.getBreakEvenAcos()) < 0
                && "HEALTHY".equals(diag.status)) {
            StrategyDecision.DraftAction a = baseAction(in);
            // 提价 10%，但不超过盈亏平衡约束；有原价则算，无原价则只给方向不臆造数字
            if (in.getCpc7() != null && in.getCpc7().compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal newBid = in.getCpc7().multiply(new BigDecimal("1.10")).setScale(2, BigDecimal.ROUND_HALF_UP);
                a.setBid(newBid.toPlainString());
            }
            a.setState(in.getCpc7() == null ? "review_bid" : null); // 无原价不臆造竞价
            a.setRemark("P备注:原CPC=" + in.getCpc7() + "/库存冗余/低ACOS=" + in.getAcos7()
                    + "/规则=提价扩量;" + RULE_VERSION);
            list.add(a);
            return list;
        }

        // 规则3：高花费无订单 / ACOS高 → 降价或暂停，人工复核
        if ("ZERO_ORDER".equals(diag.status) || "ACOS_HIGH".equals(diag.status)) {
            StrategyDecision.DraftAction a = baseAction(in);
            a.setState("paused");
            a.setBid(null);
            a.setRemark("P备注:漏斗=" + diag.status + "/ACOS=" + in.getAcos7()
                    + "/盈亏平衡=" + in.getBreakEvenAcos() + "/规则=控低效;" + RULE_VERSION);
            list.add(a);
            return list;
        }

        // 默认：正常节奏，不生成强制动作，仅记录观察
        StrategyDecision.DraftAction a = baseAction(in);
        a.setState("observe");
        a.setBid(null);
        a.setRemark("P备注:正常节奏/暂不调整/规则=" + RULE_VERSION);
        list.add(a);
        return list;
    }

    private StrategyDecision.DraftAction baseAction(StrategyInput in) {
        StrategyDecision.DraftAction a = new StrategyDecision.DraftAction();
        a.setSku(in.getSku());
        a.setRemark("");
        return a;
    }

    private String buildSummary(StrategyInput in, MatrixStrategyResolver.Matrix mx,
                                FunnelDiagnosisService.Diagnosis diag, boolean outOfStock) {
        StringBuilder sb = new StringBuilder();
        sb.append(nvl(in.getLifecycleTag())).append("-").append(nvl(in.getHealthStatus()));
        if ("D_PEAK".equals(in.getSeasonTag())) sb.append(",未来旺季");
        if (in.getCoverMonths() != null) sb.append(",FBA覆盖").append(in.getCoverMonths()).append("月");
        sb.append(";广告目标=").append(mx.adGoal);
        sb.append(",竞价=").append(mx.bidStrategy);
        sb.append(";漏斗=").append(diag.problem);
        if (outOfStock) sb.append(";断货风险优先,控低效广告并立即查补货");
        sb.append(";需人工审核后confirm");
        return sb.toString();
    }

    private boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
    private boolean isNotBlank(String s) { return !isBlank(s); }
    private String nvl(String s) { return s == null ? "" : s; }
}
