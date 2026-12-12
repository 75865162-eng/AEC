package com.aec.amazon.profit.engine;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 统一利润计算引擎（P0，唯一权威口径）。
 *
 * <p>系统内所有页面、报表、导出、广告/库存决策必须调用本引擎，禁止各自实现公式。
 * 严格实现 PROFIT-FORMULA-SPEC.md 的唯一标准公式：</p>
 *
 * <pre>
 * 毛利润 = 销售收入 + 销售调整收入 + 其他收入
 *        - 平台交易费用 - 退款及退款相关费用 - 广告推广费用
 *        - 仓储及服务费用 - 产品采购成本 - 头程物流费用 - 自定义费用
 * 毛利率 = 毛利润 / 销售收入 × 100%
 * </pre>
 *
 * <p>关键纪律：</p>
 * <ul>
 *   <li>毛利润与毛利率一次计算同时产出，二者同源，杜绝"毛利润0/毛利率68%"双链路问题。</li>
 *   <li>销售收入 &lt;= 0 时，毛利率返回 null（展示层显示 --），不返回 0% 或 Infinity。</li>
 *   <li><b>NEEDS_DATA 口径（用户2026-12-12确认）：任一必需成本项缺失时，毛利润与毛利率本身返回 null</b>（展示层显示 --/NEEDS_DATA），
 *       绝不把缺失成本按 0 代入算出看似完整的毛利率——"缺失成本不能按零视为完整利润"。
 *       缺失项仍记入 missingItems，dataCompleteness 照常量化，estimated=true。</li>
 *   <li>金额保留原始精度，内部不做截断；毛利率按 8 位小数计算，展示精度由展示层控制。</li>
 *   <li><b>四态统一（任务书 3.2）：dataStatus 取值 COMPLETE / NEEDS_DATA / NOT_APPLICABLE / INVALID</b>，
 *       区分"真实为0、缺少数据、分母为0、计算错误"，供 API/前端/导出单一入口判定，禁止 NULL 自动转 0。</li>
 * </ul>
 *
 * <p>【P0-3 收敛声明 2026-12-12】本引擎是系统内"已实现毛利(ACTUAL)"的<b>唯一权威口径</b>。
 * 所有"实际毛利"展示（利润中心 v2 / 产品分析 / SKU 详情毛利弹窗）与经营决策必须消费本引擎产出
 * （经 ProfitV2ServiceImpl 写入 t_profit_result_v2），前端不得自行按行重算毛利/毛利率。
 * 另两类实现业务域不同、不得混用为本口径：</p>
 * <ul>
 *   <li>ProfitServiceImpl + 各站点实现：定价测算器(ESTIMATED)，反推建议售价，非实际毛利；</li>
 *   <li>aec-finance 结算/损益策略：会计凭证结转(财务口径)，非商品毛利展示。</li>
 * </ul>
 *
 * <p>无状态、纯计算，可安全单例。</p>
 */
@Component
public class UniformProfitEngine {

    /** 引擎版本，写入结果用于追溯（v2 NEEDS_DATA 口径：成本缺失则毛利为 null） */
    public static final String CALC_VERSION = "v2.0.0-p0-needsdata";

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /**
     * 执行统一利润计算，就地填充 grossProfit / grossMargin / completeness / missingItems / estimated。
     *
     * <p>约定（NEEDS_DATA 口径）：收入项 null 视为"无该笔收入"按 0 计；成本/费用项 null 视为"未采集"。
     * <b>任一必需成本项缺失时，毛利润与毛利率直接返回 null（NEEDS_DATA），不再用 0 代入估算</b>，
     * 缺失项记入 missingItems，dataCompleteness 照常量化，estimated=true 供下游识别。
     * 仅在全部成本项均已采集、且销售收入 &gt; 0 时，才产出确定性的毛利润/毛利率。</p>
     *
     * @param r 输入：收入项 + 扣减项；输出：毛利润/毛利率等（同一实例返回）
     * @return 同一个 result 实例
     */
    public ProfitEngineResult calculate(ProfitEngineResult r) {
        if (r == null) {
            return null;
        }
        r.setDataStatus(null); // 先清空，四态在计算路径各分支显式赋值

        // 1) 收入侧：缺失按 0（收入侧数据审计已确认完整，null 表示无该笔收入）
        BigDecimal income = nz(r.getSalesIncome())
                .add(nz(r.getSalesAdjust()))
                .add(nz(r.getOtherIncome()));

        // 2) 成本侧：逐项判断。已采集(非null)计入扣减；未采集(null)记入 missingItems。
        //    NEEDS_DATA 口径：缺失项不再以 0 参与估算毛利，而是令毛利整体置为 null。
        List<String> missing = new ArrayList<>();
        int collected = 0;

        // 平台交易费、退款按既有口径：已确认落库，null 视作无该笔费用按 0 计（非"未采集成本项"）
        BigDecimal platformFee = nz(r.getPlatformFee());
        BigDecimal refundFee = nz(r.getRefundFee());

        BigDecimal adFee = collect(r.getAdFee(), ProfitEngineResult.ITEM_AD_FEE, missing);
        if (r.getAdFee() != null) collected++;
        BigDecimal storageFee = collect(r.getStorageFee(), ProfitEngineResult.ITEM_STORAGE_FEE, missing);
        if (r.getStorageFee() != null) collected++;
        BigDecimal purchaseCost = collect(r.getPurchaseCost(), ProfitEngineResult.ITEM_PURCHASE_COST, missing);
        if (r.getPurchaseCost() != null) collected++;
        BigDecimal inboundCost = collect(r.getInboundCost(), ProfitEngineResult.ITEM_INBOUND_COST, missing);
        if (r.getInboundCost() != null) collected++;
        BigDecimal customFee = collect(r.getCustomFee(), ProfitEngineResult.ITEM_FINANCE_FEE, missing);
        if (r.getCustomFee() != null) collected++;

        // 5) 数据完整率 = 已采集成本项 / 应采集成本项（无论毛利是否 NEEDS_DATA 都照常量化）
        BigDecimal completeness = new BigDecimal(collected)
                .multiply(HUNDRED)
                .divide(new BigDecimal(ProfitEngineResult.REQUIRED_COST_ITEM_COUNT), 2, RoundingMode.HALF_UP);
        r.setDataCompleteness(completeness);
        r.setMissingItems(missing);
        r.setEstimated(!missing.isEmpty());

        // 3) NEEDS_DATA 口径：任一必需成本项缺失 → 毛利/毛利率本身为 null，不用 0 代入估算。
        //    缺失成本按零算出的"完整毛利率"会误导经营决策，必须拒绝产出。
        if (!missing.isEmpty()) {
            r.setGrossProfit(null);
            r.setGrossMargin(null);
            r.setCalcVersion(CALC_VERSION);
            r.setDataStatus(ProfitEngineResult.STATUS_NEEDS_DATA);
            return r;
        }

        // 全部成本项齐备，才计算确定性毛利 = 收入 - 各扣减项
        BigDecimal totalCost = platformFee.add(refundFee)
                .add(adFee).add(storageFee).add(purchaseCost).add(inboundCost).add(nz(customFee));
        BigDecimal grossProfit = income.subtract(totalCost);
        r.setGrossProfit(grossProfit);

        // 4) 毛利率 = 毛利润 / 销售收入 × 100；销售收入 <= 0 时为 null（展示 --）
        BigDecimal salesIncome = nz(r.getSalesIncome());
        if (salesIncome.compareTo(ZERO) <= 0) {
            // 成本齐备但收入<=0：毛利率不适用（NOT_APPLICABLE），毛利本身按公式仍算出
            r.setGrossMargin(null);
            r.setDataStatus(ProfitEngineResult.STATUS_NOT_APPLICABLE);
        } else {
            r.setGrossMargin(grossProfit.multiply(HUNDRED)
                    .divide(salesIncome, 8, RoundingMode.HALF_UP));
            r.setDataStatus(ProfitEngineResult.STATUS_COMPLETE);
        }

        // 6) 版本追溯
        r.setCalcVersion(CALC_VERSION);

        return r;
    }

    /** 未采集(null)记入 missing 并返回 0（该返回值在缺失路径不会被用于产出毛利）；已采集原样返回 */
    private BigDecimal collect(BigDecimal v, String itemName, List<String> missing) {
        if (v == null) {
            missing.add(itemName);
            return ZERO;
        }
        return v;
    }

    /** null -> 0 */
    private BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v;
    }
}
