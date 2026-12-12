package com.aec.amazon.p4agent.engine;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * P4 效果学习引擎（纯计算，可单测）。
 *
 * <p>学习项（规划 8.5）：预测与实际偏差、补货预警命中率、权重校准建议。
 * 核心红线：校准只产出"建议 + 新候选版本"，保留历史版本，绝不自动改经营规则；
 * 权重变化只触发重算，不自动放大预算/采购（P4-A5 / E05）。低基数样本不参与校准放大。</p>
 */
@Component
public class EffectLearningEngine {

    public static final String RULE_VERSION = "v1.0.0-p4-learning";
    private static final int SCALE = 4;
    /** 校准所需最小样本数：低于此不出建议（避免小样本放大） */
    public static final int MIN_SAMPLES = 5;
    /** 单次权重调整幅度上限（相对），防止 20→100 这类突变被采纳 */
    private static final BigDecimal MAX_DELTA = new BigDecimal("0.30");

    /**
     * 预测偏差分析：给定 N 组 (预测, 实际)，返回偏差指标。
     * 偏差 = (实际-预测)/预测，MAPE = 平均|偏差|。样本不足返回 needsData。
     */
    public Map<String, Object> forecastBias(List<BigDecimal> forecast, List<BigDecimal> actual) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (forecast == null || actual == null || forecast.size() != actual.size() || forecast.size() < MIN_SAMPLES) {
            r.put("needsData", true);
            r.put("reason", "样本不足(" + (forecast == null ? 0 : forecast.size()) + ")，需≥" + MIN_SAMPLES + "组");
            r.put("ruleVersion", RULE_VERSION);
            return r;
        }
        BigDecimal sumAbsPct = BigDecimal.ZERO;
        BigDecimal sumSigned = BigDecimal.ZERO;
        int valid = 0;
        for (int i = 0; i < forecast.size(); i++) {
            BigDecimal f = forecast.get(i), a = actual.get(i);
            if (f == null || a == null || f.compareTo(BigDecimal.ZERO) <= 0) continue; // 不除零，缺失跳过
            BigDecimal dev = a.subtract(f).divide(f, SCALE, RoundingMode.HALF_UP); // (实际-预测)/预测
            sumAbsPct = sumAbsPct.add(dev.abs());
            sumSigned = sumSigned.add(dev);
            valid++;
        }
        r.put("needsData", valid < MIN_SAMPLES);
        if (valid == 0) {
            r.put("reason", "有效样本不足（预测为0或缺失不参与）");
            r.put("ruleVersion", RULE_VERSION);
            return r;
        }
        BigDecimal mape = sumAbsPct.divide(BigDecimal.valueOf(valid), SCALE, RoundingMode.HALF_UP);
        BigDecimal meanBias = sumSigned.divide(BigDecimal.valueOf(valid), SCALE, RoundingMode.HALF_UP);
        r.put("sampleCount", valid);
        r.put("mape", mape);            // 平均绝对偏差率
        r.put("meanBias", meanBias);    // 有符号偏差：>0 系统性低估，<0 系统性高估
        r.put("ruleVersion", RULE_VERSION);
        return r;
    }

    /**
     * 季节权重校准建议：基于偏差给出"候选权重"，不直接改库、不放大。
     *
     * @param currentWeight 当前月权重 10~100
     * @param meanBias      预测有符号偏差（>0 低估 → 建议上调权重）
     * @param sampleCount   样本数
     * @param lowBase       是否低基数（低基数不参与放大）
     * @return 含建议权重/是否需人工审核；任何情况下都不自动生效
     */
    public Map<String, Object> weightCalibration(int currentWeight, BigDecimal meanBias,
                                                 int sampleCount, boolean lowBase) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("currentWeight", currentWeight);
        r.put("ruleVersion", RULE_VERSION);
        r.put("autoApplied", false); // 恒不自动生效
        r.put("keepHistoryVersion", true);

        if (lowBase) {
            r.put("needsReview", true);
            r.put("suggestWeight", currentWeight);
            r.put("reason", "低基数样本，禁止权重放大，保持原值");
            return r;
        }
        if (sampleCount < MIN_SAMPLES || meanBias == null) {
            r.put("needsReview", true);
            r.put("suggestWeight", currentWeight);
            r.put("reason", "样本不足或偏差缺失，不出校准建议");
            return r;
        }

        // 偏差方向：系统性低估(meanBias>0) → 上调；高估 → 下调；幅度受限
        BigDecimal factor = BigDecimal.ONE.add(meanBias);
        factor = factor.max(BigDecimal.ONE.subtract(MAX_DELTA))
                       .min(BigDecimal.ONE.add(MAX_DELTA)); // 单次调整 ≤ ±30%
        int suggested = BigDecimal.valueOf(currentWeight).multiply(factor)
                .setScale(0, RoundingMode.HALF_UP).intValue();
        suggested = Math.max(10, Math.min(100, suggested)); // 权重域 10~100

        r.put("needsReview", true); // 必须人工审核，绝不自动生效
        r.put("suggestWeight", suggested);
        r.put("deltaPct", factor.subtract(BigDecimal.ONE));
        r.put("reason", "基于预测偏差的候选权重，须人工审核后走版本化重算；不自动放大预算/采购");
        return r;
    }

    /** 断货预警命中率：预警命中断货次数 / 预警总次数 */
    public Map<String, Object> stockoutHitRate(int alerted, int hit) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("alerted", alerted);
        r.put("hit", hit);
        r.put("needsData", alerted < MIN_SAMPLES);
        r.put("hitRate", alerted == 0 ? null
                : BigDecimal.valueOf(hit).divide(BigDecimal.valueOf(alerted), SCALE, RoundingMode.HALF_UP));
        r.put("ruleVersion", RULE_VERSION);
        return r;
    }
}
