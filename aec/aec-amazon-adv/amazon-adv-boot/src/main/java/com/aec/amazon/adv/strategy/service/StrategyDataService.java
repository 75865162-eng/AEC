package com.aec.amazon.adv.strategy.service;

import com.aec.amazon.adv.strategy.pojo.dto.StrategyInput;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * P2 决策数据装配：从 t_product_in_adv 读真实广告漏斗数据。
 * P1 标签/预测由调用方（前端/编排层）传入或经跨服务 API 补齐——本模块不臆造标签。
 */
@Service
@RequiredArgsConstructor
public class StrategyDataService {

    private final JdbcTemplate jdbcTemplate;

    /**
     * 读广告漏斗 7 天真实数据，组装 StrategyInput（标签字段留空待补）。
     */
    public List<StrategyInput> loadAdFunnel(int limit) {
        String sql = "SELECT pid, adv_impr7, adv_sales7, adv_clicks7, adv_spend7, "
                + "adv_ctr7, adv_acos7, adv_cpc7 FROM t_product_in_adv "
                + "WHERE adv_spend7 > 0 ORDER BY adv_spend7 DESC LIMIT " + Math.max(1, Math.min(limit, 500));
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);
        List<StrategyInput> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            StrategyInput in = new StrategyInput();
            Object pid = r.get("pid");
            in.setSku(pid == null ? null : String.valueOf(pid));
            in.setImpressions7(toInt(r.get("adv_impr7")));
            in.setClicks7(toInt(r.get("adv_clicks7")));
            in.setSales7(toDec(r.get("adv_sales7")));
            in.setSpend7(toDec(r.get("adv_spend7")));
            in.setCtr7(toDec(r.get("adv_ctr7")));
            in.setAcos7(toDec(r.get("adv_acos7")));
            in.setCpc7(toDec(r.get("adv_cpc7")));
            out.add(in);
        }
        return out;
    }

    private Integer toInt(Object o) {
        if (o == null) return null;
        try { return ((Number) o).intValue(); } catch (Exception e) { return null; }
    }
    private BigDecimal toDec(Object o) {
        if (o == null) return null;
        try { return new BigDecimal(o.toString()); } catch (Exception e) { return null; }
    }
}
