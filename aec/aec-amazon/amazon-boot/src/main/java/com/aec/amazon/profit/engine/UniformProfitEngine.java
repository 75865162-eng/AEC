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
 *   <li>缺失成本项保持 null，不补零；用 missingItems + dataCompleteness 标注，estimated=true。</li>
 *   <li>金额保留原始精度，内部不做截断；毛利率按 8 位小数计算，展示精度由展示层控制。</li>
 * </ul>
 *
 * <p>无状态、纯计算，可安全单例。</p>
 */
@Component
public class UniformProfitEngine {

    /** 引擎版本，写入结果用于追溯 */
    public static final String CALC_VERSION = "v2.0.0-p0";

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /**
     * 执行统一利润计算，就地填充 grossProfit / grossMargin / completeness / missingItems / estimated。
     *
     * <p>约定：收入项 null 视为"无该笔收入"按 0 计；成本/费用项 null 视为"未采集"，
     * 不补零，记入 missingItems，并以 0 参与"估算毛利润"的计算，同时 estimated=true 提示下游不可当完整值使用。</p>
     *
     * @param r 输入：收入项 + 扣减项；输出：毛利润/毛利率等（同一实例返回）
     * @return 同一个 result 实例
     */
    public ProfitEngineResult calculate(ProfitEngineResult r) {
        if (r == null) {
            return null;
        }

        // 1) 收入侧：缺失按 0（收入侧数据审计已确认完整，null 表示无该笔收入）
        BigDecimal income = nz(r.getSalesIncome())
                .add(nz(r.getSalesAdjust()))
                .add(nz(r.getOtherIncome()));

        // 2) 成本侧：逐项判断。已采集(非null)计入扣减；未采集(null)记缺失，按 0 参与估算。
        List<String> missing = new ArrayList<>();
        int collected = 0;

        BigDecimal platformFee = nz(r.getPlatformFee());   // 平台交易费：已确认落库，null 按 0
        BigDecimal refundFee = nz(r.getRefundFee());       // 退款：已确认落库，null 按 0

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

        // 3) 毛利润 = 收入 - 各扣减项
        BigDecimal totalCost = platformFee.add(refundFee)
                .add(adFee).add(storageFee).add(purchaseCost).add(inboundCost).add(customFee);
        BigDecimal grossProfit = income.subtract(totalCost);
        r.setGrossProfit(grossProfit);

        // 4) 毛利率 = 毛利润 / 销售收入 × 100；销售收入 <= 0 时为 null（展示 --）
        BigDecimal salesIncome = nz(r.getSalesIncome());
        if (salesIncome.compareTo(ZERO) <= 0) {
            r.setGrossMargin(null);
        } else {
            r.setGrossMargin(grossProfit.multiply(HUNDRED)
                    .divide(salesIncome, 8, RoundingMode.HALF_UP));
        }

        // 5) 数据完整率 = 已采集成本项 / 应采集成本项
        BigDecimal completeness = new BigDecimal(collected)
                .multiply(HUNDRED)
                .divide(new BigDecimal(ProfitEngineResult.REQUIRED_COST_ITEM_COUNT), 2, RoundingMode.HALF_UP);
        r.setDataCompleteness(completeness);
        r.setMissingItems(missing);
        r.setEstimated(!missing.isEmpty());

        // 6) 版本追溯
        r.setCalcVersion(CALC_VERSION);

        return r;
    }

    /** 未采集(null)记入 missing 并返回 0 参与估算；已采集原样返回 */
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
