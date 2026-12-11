package com.aec.amazon.adv.strategy.service;

import com.aec.amazon.adv.strategy.pojo.dto.StrategyInput;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/**
 * P2 决策数据装配：从 db_amazon.t_product_in_adv 读真实广告漏斗数据。
 * P1 标签/预测由调用方（前端/编排层）传入或经跨服务 API 补齐——本模块不臆造标签。
 *
 * <p>数据通道：t_product_in_adv 位于业务库 db_amazon，而 adv 服务自身数据源是 db_amazon_adv，
 * 且 aec-ai 的 bizJdbcTemplate 未打包进 adv 服务。因此复用生产已导出的
 * AI_DATASOURCE_BIZ_* 环境变量（只读账号 aec_mcp_ro），用 DriverManager 建一次性只读连接查询，
 * try-with-resources 用完即关，不新增全局数据源、不影响服务启动。环境变量缺失或查询异常时
 * 优雅返回空列表，绝不波及 decide/batch 纯计算决策链路。</p>
 */
@Service
public class StrategyDataService {

    /**
     * 读广告漏斗 7 天真实数据，并串接 P1 真实标签/库存健康/需求预测。
     * 链路：t_product_in_adv.pid = t_product_info.id → sku/asin/marketplaceid
     *      → product_strategy_tags(A/B/C/D/F) + product_inventory_health + product_demand_forecasts。
     * 缺标签时如实留空并置 needsDataReason，不臆造；决策引擎据此 BLOCKED，红线正确。
     */
    public List<StrategyInput> loadAdFunnel(int limit) {
        String url = System.getenv("AI_DATASOURCE_BIZ_URL");
        String user = System.getenv("AI_DATASOURCE_BIZ_USERNAME");
        String pass = System.getenv("AI_DATASOURCE_BIZ_PASSWORD");
        if (url == null || url.isEmpty()) return new ArrayList<>();
        String sql =
            "SELECT a.pid, a.adv_impr7, a.adv_sales7, a.adv_clicks7, a.adv_spend7, "
          + "a.adv_ctr7, a.adv_acos7, a.adv_cpc7, "
          + "p.sku AS sku, p.asin AS asin, p.marketplaceid AS market, "
          + "h.health_status AS health_status, h.cover_months AS cover_months, h.supply_months AS supply_months, "
          + "h.gap_days AS gap_days, h.data_enough AS data_enough, "
          + "f.forecast_30 AS forecast_30, f.confidence AS confidence, "
          + "MAX(CASE WHEN t.dimension='A' THEN t.tag_code END) AS tag_a, "
          + "MAX(CASE WHEN t.dimension='B' THEN t.tag_code END) AS tag_b, "
          + "MAX(CASE WHEN t.dimension='C' THEN t.tag_code END) AS tag_c, "
          + "MAX(CASE WHEN t.dimension='D' THEN t.tag_code END) AS tag_d, "
          + "MAX(CASE WHEN t.dimension='F' THEN t.tag_code END) AS tag_f "
          + "FROM t_product_in_adv a "
          + "JOIN t_product_info p ON a.pid = p.id "
          + "LEFT JOIN product_inventory_health h ON h.sku=p.sku AND h.marketplaceid=p.marketplaceid "
          + "LEFT JOIN product_demand_forecasts f ON f.sku=p.sku AND f.marketplaceid=p.marketplaceid "
          + "LEFT JOIN product_strategy_tags t ON t.sku=p.sku AND t.marketplaceid=p.marketplaceid "
          + "WHERE a.adv_spend7 > 0 AND p.sku IS NOT NULL AND p.sku <> '' "
          + "GROUP BY a.pid, a.adv_impr7, a.adv_sales7, a.adv_clicks7, a.adv_spend7, a.adv_ctr7, a.adv_acos7, a.adv_cpc7, "
          + "p.sku, p.asin, p.marketplaceid, h.health_status, h.cover_months, h.supply_months, h.gap_days, h.data_enough, "
          + "f.forecast_30, f.confidence "
          + "ORDER BY a.adv_spend7 DESC LIMIT " + Math.max(1, Math.min(limit, 500));
        List<StrategyInput> out = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                StrategyInput in = new StrategyInput();
                in.setSku(str(rs.getObject("sku")));
                in.setAsin(str(rs.getObject("asin")));
                in.setMarketplaceid(str(rs.getObject("market")));
                in.setImpressions7(toInt(rs.getObject("adv_impr7")));
                in.setClicks7(toInt(rs.getObject("adv_clicks7")));
                in.setSales7(toDec(rs.getObject("adv_sales7")));
                in.setSpend7(toDec(rs.getObject("adv_spend7")));
                in.setCtr7(toDec(rs.getObject("adv_ctr7")));
                in.setAcos7(toDec(rs.getObject("adv_acos7")));
                in.setCpc7(toDec(rs.getObject("adv_cpc7")));
                // P1 真实标签/库存健康/预测
                in.setLifecycleTag(str(rs.getObject("tag_a")));
                in.setHealthTag(str(rs.getObject("tag_b")));
                in.setStrategyTag(str(rs.getObject("tag_c")));
                in.setSeasonTag(str(rs.getObject("tag_d")));
                in.setGoalTag(str(rs.getObject("tag_f")));
                in.setHealthStatus(str(rs.getObject("health_status")));
                in.setCoverMonths(toDec(rs.getObject("cover_months")));
                in.setSupplyMonths(toDec(rs.getObject("supply_months")));
                in.setGapDays(toInt(rs.getObject("gap_days")));
                in.setForecast30(toDec(rs.getObject("forecast_30")));
                in.setDataEnough(toBool(rs.getObject("data_enough")));
                if (isBlank(in.getLifecycleTag()) || isBlank(in.getHealthStatus())) {
                    in.setNeedsDataReason("P1标签/库存健康未就绪，请到商品策略中心重算或人工补标签");
                }
                out.add(in);
            }
        } catch (Exception e) {
            return new ArrayList<>();
        }
        return out;
    }

    private String str(Object o) { return o == null ? null : String.valueOf(o).trim(); }
    private boolean isBlank(String s) { return s == null || s.isEmpty() || "NEEDS_DATA".equals(s); }
    private Boolean toBool(Object o) {
        if (o == null) return null;
        if (o instanceof Boolean) return (Boolean) o;
        try { return ((Number) o).intValue() != 0; } catch (Exception e) { return null; }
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
