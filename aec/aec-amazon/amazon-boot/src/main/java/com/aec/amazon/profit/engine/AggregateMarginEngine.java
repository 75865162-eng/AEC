package com.aec.amazon.profit.engine;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * 合计毛利率统一计算引擎（冻结字典 M003，决策 D2+D3）。
 *
 * <p>口径（不可变更，来源 AEC-METRIC-DICTIONARY-v1.0-FROZEN.md）：
 * <ul>
 *   <li>合计毛利率 = SUM(gross_profit) / SUM(sales_income) × 100，按站点(marketplace)+币种(currency)分组（D2/D3）。</li>
 *   <li>禁止跨币种相加；禁止对各行毛利率取算术平均（第二轮复算：算术33.08% vs 加权35.25%，取加权）。</li>
 *   <li>剔除 NEEDS_DATA 行（gross_profit=null）与收入<=0 行；单列有效行/缺失行/覆盖率，不伪装成全量真实利润。</li>
 * </ul>
 *
 * <p>本引擎为纯计算类，不依赖数据库，可被独立单测与独立复算程序复用，保证页面/API/导出同口径。</p>
 */
@Component
public final class AggregateMarginEngine {

    private static final int SCALE = 8;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /** 单行输入：站点、币种、毛利（null=NEEDS_DATA）、销售收入 */
    public static final class Row {
        private final String marketplace;
        private final String currency;
        private final BigDecimal grossProfit; // null = NEEDS_DATA，剔除
        private final BigDecimal salesIncome;

        public Row(String marketplace, String currency, BigDecimal grossProfit, BigDecimal salesIncome) {
            this.marketplace = marketplace;
            this.currency = currency;
            this.grossProfit = grossProfit;
            this.salesIncome = salesIncome;
        }
    }

    /** 单个站点的聚合结果 */
    public static final class Result {
        private final String marketplace;
        private final String currency;
        private final BigDecimal sumProfit;
        private final BigDecimal sumIncome;
        private final BigDecimal aggregateMargin; // null = 无可计算数据
        private final int validRows;
        private final int needsDataRows;
        private final int totalRows;
        private final BigDecimal coverage; // 有效行/总行 ×100

        Result(String marketplace, String currency, BigDecimal sumProfit, BigDecimal sumIncome,
               BigDecimal aggregateMargin, int validRows, int needsDataRows, int totalRows, BigDecimal coverage) {
            this.marketplace = marketplace;
            this.currency = currency;
            this.sumProfit = sumProfit;
            this.sumIncome = sumIncome;
            this.aggregateMargin = aggregateMargin;
            this.validRows = validRows;
            this.needsDataRows = needsDataRows;
            this.totalRows = totalRows;
            this.coverage = coverage;
        }

        public String getMarketplace() { return marketplace; }
        public String getCurrency() { return currency; }
        public BigDecimal getSumProfit() { return sumProfit; }
        public BigDecimal getSumIncome() { return sumIncome; }
        public BigDecimal getAggregateMargin() { return aggregateMargin; }
        public int getValidRows() { return validRows; }
        public int getNeedsDataRows() { return needsDataRows; }
        public int getTotalRows() { return totalRows; }
        public BigDecimal getCoverage() { return coverage; }
    }

    /**
     * 按 (marketplace, currency) 分组计算合计毛利率。
     * 分组键同时含币种，确保不同币种不相加（D3）。
     */
    public List<Result> aggregate(List<Row> rows) {
        Map<String, List<Row>> groups = new LinkedHashMap<>();
        if (rows == null) return Collections.emptyList();
        for (Row r : rows) {
            if (r == null) continue;
            String key = key(r.marketplace, r.currency);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }
        List<Result> out = new ArrayList<>();
        for (List<Row> g : groups.values()) {
            out.add(aggregateOne(g));
        }
        return out;
    }

    private Result aggregateOne(List<Row> g) {
        String marketplace = g.get(0).marketplace;
        String currency = g.get(0).currency;
        BigDecimal sumProfit = BigDecimal.ZERO;
        BigDecimal sumIncome = BigDecimal.ZERO;
        int valid = 0, needsData = 0;

        for (Row r : g) {
            boolean profitMissing = r.grossProfit == null;
            boolean incomeInvalid = r.salesIncome == null || r.salesIncome.compareTo(BigDecimal.ZERO) <= 0;
            if (profitMissing || incomeInvalid) {
                needsData++;
                continue;
            }
            sumProfit = sumProfit.add(r.grossProfit);
            sumIncome = sumIncome.add(r.salesIncome);
            valid++;
        }

        BigDecimal margin = null;
        if (valid > 0 && sumIncome.compareTo(BigDecimal.ZERO) > 0) {
            margin = sumProfit.multiply(HUNDRED).divide(sumIncome, SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal coverage = g.isEmpty() ? BigDecimal.ZERO
                : BigDecimal.valueOf(valid).multiply(HUNDRED)
                    .divide(BigDecimal.valueOf(g.size()), 2, RoundingMode.HALF_UP);

        return new Result(marketplace, currency, sumProfit, sumIncome, margin,
                valid, needsData, g.size(), coverage);
    }

    private static String key(String marketplace, String currency) {
        return (marketplace == null ? "" : marketplace) + "|" + (currency == null ? "" : currency);
    }
}
