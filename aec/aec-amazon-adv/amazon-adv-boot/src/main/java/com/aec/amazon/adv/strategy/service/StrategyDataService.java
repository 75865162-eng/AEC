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

    /** 读广告漏斗 7 天真实数据，组装 StrategyInput（标签字段留空待补）。 */
    public List<StrategyInput> loadAdFunnel(int limit) {
        String url = System.getenv("AI_DATASOURCE_BIZ_URL");
        String user = System.getenv("AI_DATASOURCE_BIZ_USERNAME");
        String pass = System.getenv("AI_DATASOURCE_BIZ_PASSWORD");
        if (url == null || url.isEmpty()) return new ArrayList<>();
        String sql = "SELECT pid, adv_impr7, adv_sales7, adv_clicks7, adv_spend7, "
                + "adv_ctr7, adv_acos7, adv_cpc7 FROM t_product_in_adv "
                + "WHERE adv_spend7 > 0 ORDER BY adv_spend7 DESC LIMIT "
                + Math.max(1, Math.min(limit, 500));
        List<StrategyInput> out = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                StrategyInput in = new StrategyInput();
                Object pid = rs.getObject("pid");
                in.setSku(pid == null ? null : String.valueOf(pid));
                in.setImpressions7(toInt(rs.getObject("adv_impr7")));
                in.setClicks7(toInt(rs.getObject("adv_clicks7")));
                in.setSales7(toDec(rs.getObject("adv_sales7")));
                in.setSpend7(toDec(rs.getObject("adv_spend7")));
                in.setCtr7(toDec(rs.getObject("adv_ctr7")));
                in.setAcos7(toDec(rs.getObject("adv_acos7")));
                in.setCpc7(toDec(rs.getObject("adv_cpc7")));
                out.add(in);
            }
        } catch (Exception e) {
            return new ArrayList<>();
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
