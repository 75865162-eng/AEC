package com.aec.amazon.profit;

import com.aec.amazon.finances.service.IAmzSettlementSummarySkuMonthService;
import com.aec.amazon.profit.engine.AggregateMarginEngine;
import com.aec.amazon.profit.engine.UniformProfitEngine;
import com.aec.amazon.profit.mapper.ProfitResultV2Mapper;
import com.aec.amazon.profit.pojo.entity.ProfitResultV2;
import com.aec.amazon.profit.service.impl.ProfitV2ServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** ProfitV2ServiceImpl.aggregateMargin 集成单测：验证权威版本过滤 + 加权合计 + NEEDS_DATA 剔除 */
@SpringBootTest(classes = {ProfitV2ServiceImpl.class, AggregateMarginEngine.class, UniformProfitEngine.class})
public class ProfitV2AggregateMarginTest {

    @Autowired
    private ProfitV2ServiceImpl service;

    @MockBean
    private ProfitResultV2Mapper mapper;

    @MockBean
    private IAmzSettlementSummarySkuMonthService settlementService;

    @MockBean
    private JdbcTemplate jdbcTemplate;

    private ProfitResultV2 row(String mp, String cur, BigDecimal gp, BigDecimal inc, String ver) {
        ProfitResultV2 v = new ProfitResultV2();
        v.setMarketplace(mp); v.setCurrency(cur);
        v.setGrossProfit(gp); v.setSalesIncome(inc); v.setCalcVersion(ver);
        return v;
    }

    @Test
    public void aggregateFiltersAuthoritativeVersionAndExcludesNeedsData() {
        List<ProfitResultV2> src = Arrays.asList(
                row("US", "USD", new BigDecimal("10"), new BigDecimal("100"), "v2.0.0-p0-needsdata"),
                row("US", "USD", new BigDecimal("450"), new BigDecimal("900"), "v2.0.0-p0-needsdata"),
                row("US", "USD", null, new BigDecimal("100"), "v2.0.0-p0-needsdata"), // NEEDS_DATA
                row("US", "USD", new BigDecimal("999"), new BigDecimal("1000"), "v2.0.0-p0-backfill")); // 非权威
        when(mapper.selectList(any())).thenReturn(src);

        List<Map<String, Object>> out = service.aggregateMargin(null);
        assertEquals(1, out.size(), "仅一个站点分组");
        Map<String, Object> m = out.get(0);
        assertEquals("US", m.get("marketplace"));
        assertEquals(2, m.get("validRows"));
        assertEquals(1, m.get("needsDataRows"));
        assertEquals(3, m.get("totalRows"));
        assertEquals(0, new BigDecimal("460").compareTo((BigDecimal) m.get("sumProfit")), "backfill的999应被版本过滤");
        assertEquals(0, new BigDecimal("46").compareTo((BigDecimal) m.get("aggregateMargin")));
    }
}
