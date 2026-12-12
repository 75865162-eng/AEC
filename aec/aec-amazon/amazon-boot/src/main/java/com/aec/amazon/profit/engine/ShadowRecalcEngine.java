package com.aec.amazon.profit.engine;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * D7 影子重算差异引擎（无状态纯计算，可单测）。
 *
 * <p>冻结口径 D7：新计算逻辑先影子（dryRun）运行——读取真实数据、运行新逻辑、
 * 与现有逻辑差异对比、输出异常和差异报告，但不修改任何业务数据、不自动生成经营操作。</p>
 *
 * <p>本引擎对比"旧口径（缺成本按0估算）"与"新口径（缺成本 NEEDS_DATA）"的毛利差异，
 * 标记哪些 SKU 因口径切换产生差异，供影子观察期核对。纯计算，不写库。</p>
 */
@Component
public class ShadowRecalcEngine {

    public static final String CALC_VERSION = "v1.0.0-d7-shadow";
    public static final String VERDICT_SAME = "SAME";
    public static final String VERDICT_NEEDS_DATA = "NEW_NEEDS_DATA";
    public static final String VERDICT_DIFF = "DIFF";

    public static class Input {
        public String sku;
        public String marketplace;
        public BigDecimal salesIncome;
        public BigDecimal oldGrossProfit;      // 旧口径（缺成本按0）
        public BigDecimal newGrossProfit;      // 新口径（缺成本NULL）
        public List<String> missingItems;      // 新口径记录的缺失成本项
    }

    public static class DiffRow {
        public String sku;
        public String marketplace;
        public String verdict;
        public BigDecimal gap;                 // old - new
        public List<String> missingItems;
    }

    /** 对比单行新旧结果，产出差异判定。 */
    public DiffRow compare(Input in) {
        DiffRow r = new DiffRow();
        r.sku = in.sku;
        r.marketplace = in.marketplace;
        r.missingItems = in.missingItems == null ? new ArrayList<>() : in.missingItems;

        boolean newIsNull = in.newGrossProfit == null;
        boolean oldIsNull = in.oldGrossProfit == null;
        boolean newNeedsData = newIsNull || !r.missingItems.isEmpty();

        if (newNeedsData && !oldIsNull) {
            r.verdict = VERDICT_NEEDS_DATA;   // 旧口径有虚假利润，新口径正确标记缺数据
            r.gap = in.oldGrossProfit;         // 差异 = 旧虚假利润全额
        } else if (newIsNull && oldIsNull) {
            r.verdict = VERDICT_SAME;          // 两边都无值，一致
            r.gap = BigDecimal.ZERO;
        } else {
            // 两边都有值：按数值比较，相同才 SAME
            BigDecimal o = oldIsNull ? BigDecimal.ZERO : in.oldGrossProfit;
            BigDecimal n = newIsNull ? BigDecimal.ZERO : in.newGrossProfit;
            r.gap = o.subtract(n);
            r.verdict = r.gap.compareTo(BigDecimal.ZERO) == 0 ? VERDICT_SAME : VERDICT_DIFF;
        }
        return r;
    }

    /** 汇总影子差异：统计 NEEDS_DATA 数 / DIFF 数 / 相同数。 */
    public String summarize(List<DiffRow> rows) {
        int needsData = 0, diff = 0, same = 0;
        BigDecimal totalGap = BigDecimal.ZERO;
        if (rows != null) {
            for (DiffRow r : rows) {
                switch (r.verdict) {
                    case VERDICT_NEEDS_DATA: needsData++; break;
                    case VERDICT_DIFF: diff++; break;
                    default: same++;
                }
                if (r.gap != null) totalGap = totalGap.add(r.gap.abs());
            }
        }
        return "rows=" + (rows == null ? 0 : rows.size())
                + ",newNeedsData=" + needsData + ",diff=" + diff + ",same=" + same
                + ",absGapSum=" + totalGap.toPlainString();
    }
}
