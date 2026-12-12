package com.aec.amazon.profit;

import com.aec.amazon.profit.engine.AggregateMarginEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 合计毛利率引擎单测（D2+D3，冻结字典 M003） */
public class AggregateMarginEngineTest {

    private final AggregateMarginEngine engine = new AggregateMarginEngine();

    private AggregateMarginEngine.Row row(String mp, String cur, BigDecimal profit, BigDecimal income) {
        return new AggregateMarginEngine.Row(mp, cur, profit, income);
    }

    @Test
    public void weightedNotArithmeticAverage() {
        // 两行：毛利率分别 10% 和 50%；收入 100 与 900
        // 算术平均 = 30%；加权 = (10+450)/1000*100 = 46%
        List<AggregateMarginEngine.Row> rows = Arrays.asList(
                row("US", "USD", new BigDecimal("10"), new BigDecimal("100")),
                row("US", "USD", new BigDecimal("450"), new BigDecimal("900")));
        AggregateMarginEngine.Result r = engine.aggregate(rows).get(0);
        assertEquals(0, new BigDecimal("460").compareTo(r.getSumProfit()));
        assertEquals(0, new BigDecimal("1000").compareTo(r.getSumIncome()));
        // 46.00000000
        assertEquals(0, new BigDecimal("46").compareTo(r.getAggregateMargin()));
        assertNotEquals(0, new BigDecimal("30").compareTo(r.getAggregateMargin()), "不得等于算术平均30%");
    }

    @Test
    public void needsDataRowsExcludedAndCounted() {
        // 3 行：2 有效 + 1 缺失成本(profit=null)
        List<AggregateMarginEngine.Row> rows = Arrays.asList(
                row("US", "USD", new BigDecimal("10"), new BigDecimal("100")),
                row("US", "USD", new BigDecimal("20"), new BigDecimal("100")),
                row("US", "USD", null, new BigDecimal("100")));
        AggregateMarginEngine.Result r = engine.aggregate(rows).get(0);
        assertEquals(2, r.getValidRows());
        assertEquals(1, r.getNeedsDataRows());
        assertEquals(3, r.getTotalRows());
        assertEquals(0, new BigDecimal("15").compareTo(r.getAggregateMargin())); // (10+20)/200*100
        assertEquals(0, new BigDecimal("66.67").compareTo(r.getCoverage()));
    }

    @Test
    public void differentCurrencyNeverSummed() {
        List<AggregateMarginEngine.Row> rows = Arrays.asList(
                row("US", "USD", new BigDecimal("10"), new BigDecimal("100")),
                row("DE", "EUR", new BigDecimal("20"), new BigDecimal("100")));
        List<AggregateMarginEngine.Result> res = engine.aggregate(rows);
        assertEquals(2, res.size(), "不同币种必须分成两组");
        assertEquals("USD", res.get(0).getCurrency());
        assertEquals("EUR", res.get(1).getCurrency());
    }

    @Test
    public void zeroIncomeRowExcluded_noDivisionByZero() {
        List<AggregateMarginEngine.Row> rows = Arrays.asList(
                row("US", "USD", new BigDecimal("10"), BigDecimal.ZERO),
                row("US", "USD", null, BigDecimal.ZERO));
        AggregateMarginEngine.Result r = engine.aggregate(rows).get(0);
        assertEquals(0, r.getValidRows());
        assertEquals(2, r.getNeedsDataRows());
        assertNull(r.getAggregateMargin(), "无有效数据不得返回0%或Infinity");
    }

    @Test
    public void emptyInputReturnsEmpty() {
        assertTrue(engine.aggregate(Collections.emptyList()).isEmpty());
        assertTrue(engine.aggregate(null).isEmpty());
    }
}
