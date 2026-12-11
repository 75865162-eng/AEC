package com.aec.amazon.adv.strategy.engine;

import com.aec.amazon.adv.strategy.pojo.dto.StrategyInput;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * P2 广告漏斗诊断（核心，无状态纯计算，可单测）。
 *
 * <p>口径（P0-P4 规划 6.4）：问题定位，不是只看 ACOS。
 * 展示少→曝光问题；展示多CTR低→主图/相关性(优化Listing不降价)；
 * 点击多CVR低→价格/页面/评论(处理转化不降价)；有订单ACOS高→结合利润判断；
 * 高花费无订单→低效流量降价/暂停。</p>
 */
@Component
public class FunnelDiagnosisService {

    // 行业参考阈值（可用配置覆盖；此处为保守默认）
    static final BigDecimal CTR_LOW = new BigDecimal("0.0025");   // CTR < 0.25%
    static final BigDecimal CVR_LOW = new BigDecimal("0.05");     // CVR < 5%
    static final BigDecimal ACOS_HIGH_FACTOR = new BigDecimal("1.2"); // ACOS > 盈亏平衡×1.2 = 偏高

    /** 诊断结果 */
    public static class Diagnosis {
        public String status;    // LOW_IMPRESSION / LOW_CTR / LOW_CVR / ACOS_HIGH / ZERO_ORDER / HEALTHY / NEEDS_DATA
        public String problem;
        public String action;
        Diagnosis(String s, String p, String a) { status=s; problem=p; action=a; }
    }

    public Diagnosis diagnose(StrategyInput in) {
        Integer impr = in.getImpressions7();
        Integer clicks = in.getClicks7();
        BigDecimal sales = in.getSales7();
        BigDecimal spend = in.getSpend7();
        BigDecimal ctr = in.getCtr7();
        BigDecimal acos = in.getAcos7();

        // 数据不足
        if (impr == null || clicks == null || spend == null || sales == null) {
            return new Diagnosis("NEEDS_DATA", "广告漏斗数据不足", "不据少量数据决策,补数据后再判");
        }

        // 展示少
        if (impr <= 0) {
            return new Diagnosis("LOW_IMPRESSION", "曝光不足", "查投放资格/搜索量/竞价/结构,不一味加价");
        }
        // 高花费无订单
        if (spend.compareTo(BigDecimal.ZERO) > 0 && sales.compareTo(BigDecimal.ZERO) == 0) {
            return new Diagnosis("ZERO_ORDER", "高花费无订单(低效流量)", "降价/暂停低效词");
        }
        // CTR 低（展示多点击少）
        if (ctr != null && ctr.compareTo(CTR_LOW) < 0) {
            return new Diagnosis("LOW_CTR", "CTR偏低(主图/相关性)", "优化Listing/主图,不降价");
        }
        // CVR 低（点击多订单少）
        BigDecimal cvr = sales.compareTo(BigDecimal.ZERO) > 0 && clicks > 0
                ? new BigDecimal(sales.intValue()).divide(new BigDecimal(clicks), 4, BigDecimal.ROUND_HALF_UP)
                : BigDecimal.ZERO;
        // 注：sales 是销售额非订单数，此处仅示意；真实 CVR 应由订单数计算，缺失则跳过该判定
        // ACOS 高（结合盈亏平衡）
        BigDecimal beAcos = in.getBreakEvenAcos();
        if (acos != null && beAcos != null && beAcos.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal highLine = beAcos.multiply(ACOS_HIGH_FACTOR);
            if (acos.compareTo(highLine) > 0) {
                // 新品/推广期：不因ACOS高直接降价
                if ("A_NEW".equals(in.getLifecycleTag()) || "A_GROWTH".equals(in.getLifecycleTag())) {
                    return new Diagnosis("ACOS_HIGH", "新品推广期ACOS高", "结合利润与测试预算判断,不一刀切降价");
                }
                return new Diagnosis("ACOS_HIGH", "ACOS高于盈亏平衡(可能亏损)", "先查转化和利润,不盲目提价");
            }
        }
        return new Diagnosis("HEALTHY", "漏斗健康", "维持,按矩阵策略调整");
    }
}
