package com.aec.amazon.adv.strategy.engine;

import com.aec.amazon.adv.strategy.pojo.dto.StrategyInput;
import org.springframework.stereotype.Component;

/**
 * P2 四维策略矩阵解析器（核心，无状态纯计算，可单测）。
 *
 * <p>口径（P0-P4 规划 6.2）：横轴=库存状态，纵轴=生命周期，经营策略标签作为覆盖规则，季节属性调节节奏。
 * 新品期不套成熟期 ACOS/点击门槛；清库存为独立特殊策略。</p>
 */
@Component
public class MatrixStrategyResolver {

    /** 决策结果三元组 */
    public static class Matrix {
        public String adGoal;
        public String bidStrategy;
        public String budgetStrategy;
        public Matrix(String g, String b, String budget) {
            this.adGoal = g; this.bidStrategy = b; this.budgetStrategy = budget;
        }
    }

    /**
     * 解析策略矩阵。经营策略标签(goalTag/strategyTag)优先覆盖，然后按生命周期分支，
     * 季节阶段调节预算节奏。
     */
    public Matrix resolve(StrategyInput in) {
        String goal = nvl(in.getGoalTag());
        String lifecycle = nvl(in.getLifecycleTag());
        String health = in.getHealthStatus();

        // ---- 清库存：独立特殊策略，最高优先级覆盖 ----
        if ("F_CLEARANCE".equals(goal) || "C_CLEAR".equals(nvl(in.getStrategyTag()))) {
            return new Matrix("加速去库存(利润约束内)", "有利润约束的扩量", "阶段性增加");
        }

        // ---- 新品期矩阵（不套成熟期门槛）----
        if ("A_NEW".equals(lifecycle) || "A_GROWTH".equals(lifecycle)) {
            return newProductMatrix(health);
        }

        // ---- 衰退期：谨慎，去化优先 ----
        if ("A_DECLINE".equals(lifecycle)) {
            return new Matrix("控量观察", "低效词降价/暂停", "严格控制");
        }

        // ---- 成熟期矩阵 ----
        return matureMatrix(health);
    }

    private Matrix newProductMatrix(String health) {
        if ("马上断货".equals(health)) return new Matrix("保护库存", "控制广告", "严格控制");
        if ("库存不足".equals(health)) return new Matrix("控扩量", "保留有效词", "不盲目增加");
        if ("库存冗余".equals(health)) return new Matrix("加速新品成长", "增加有效流量", "适度增加");
        // 库存合适 / 观望 / 未知：获取流量和订单，低成本验证，不一因ACOS高暂停
        return new Matrix("获取流量和订单", "适度测试", "正常预算");
    }

    private Matrix matureMatrix(String health) {
        if ("马上断货".equals(health)) return new Matrix("控制销售速度", "低效词降价/暂停,优质词谨慎保留", "严格控制");
        if ("库存不足".equals(health)) return new Matrix("保利润防断货", "高效词维持,低效词降价", "不盲目增加");
        if ("库存冗余".equals(health)) return new Matrix("加快周转", "有效词适度提价", "向高效广告倾斜");
        // 严重积压(overstock_flag)由 healthTag=B_OVERSTOCK 传入时可判为去库存
        return new Matrix("利润与销量平衡", "按ACOS/转化率调整", "正常预算");
    }

    /** 季节属性调节：旺季适度加预算节奏，淡季收敛（仅返回调节后缀，不写死到矩阵） */
    public String seasonAdjustment(String seasonTag) {
        if ("D_PEAK".equals(seasonTag)) return "旺季临近:预算节奏前移,提前锁定海运窗口";
        if ("D_LOW".equals(seasonTag)) return "淡季:收敛预算,控制库存积压";
        return "";
    }

    /** 清库存策略校验：授权/利润底线（P2-A5） */
    public String clearanceGuard(StrategyInput in) {
        StringBuilder sb = new StringBuilder();
        if (Boolean.TRUE.equals(in.getClearanceAuthLoss()) == false
                && in.getClearanceMinProfit() != null
                && in.getClearanceMinProfit().compareTo(java.math.BigDecimal.ZERO) < 0) {
            sb.append("清仓最低利润为负但未授权亏损清仓; ");
        }
        if (in.getClearanceDeadline() == null || in.getClearanceDeadline().isEmpty()) {
            sb.append("清库存缺少截止日期; ");
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private String nvl(String s) { return s == null ? "" : s; }
}
