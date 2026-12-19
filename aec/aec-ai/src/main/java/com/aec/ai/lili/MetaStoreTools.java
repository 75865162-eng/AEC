package com.aec.ai.lili;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

import com.aec.ai.lili.RuntimeTools.ExtraSkillTool;

/**
 * meta_list_stores：列出本账号已连接的 Amazon 店铺与 store_scope（profile id）。
 *
 * <p>远端 P2 的 StoreCommerceTools（transport 口径，走 ERP 端点）未覆盖此工具，
 * 而多宝鱼 meta_* 标准流程需要它作为「店铺清单 → 拿 store_scope → 传给 ads/restock 工具」
 * 的起点。本类只补这 1 个工具，查 AEC 已落库授权表（db_amazon_adv profile/auth +
 * db_admin 店铺组），与 ads_get_connection_status 同口径、与 transport 端点不重叠。</p>
 *
 * <p>只读、参数化、200 行上限；以 ExtraSkillTool 注入，工具名保持标准名，零回归。</p>
 */
public final class MetaStoreTools {

    private static final int MAX_ROWS = 200;

    private final JdbcTemplate jdbc;

    public MetaStoreTools(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final Map<String, Object> EMPTY_SCHEMA =
        Ports.jsonObject("type", "object", "properties", new LinkedHashMap<String, Object>());

    /** 供 LiliMcpController 注入 RuntimeTools.Options.extraSkillTools。 */
    public List<ExtraSkillTool> extraSkillTools() {
        List<ExtraSkillTool> out = new ArrayList<>();
        out.add(new ExtraSkillTool(
            new Ports.ToolDefinition("meta_list_stores",
                "列出本账号已连接的 Amazon 店铺与 store_scope（ads profile id，传给 ads_* 工具）。来源：AEC 已落库授权表（t_amz_adv_profile/t_amz_adv_auth 关联店铺组），非实时接口。store_scope=profileid，label 为店铺名。只读。",
                EMPTY_SCHEMA, Ports.annotations(true)),
            (name, args) -> listStores()));
        return out;
    }

    /** 授权 profile join auth join 店铺组，返回真实店铺与 group/shop 映射。 */
    public Object listStores() {
        String sql = "SELECT p.id AS profileid, p.countryCode, p.marketplaceId, p.currencyCode, "
            + "a.groupid, a.shopid, g.name AS storeName "
            + "FROM db_amazon_adv.t_amz_adv_profile p "
            + "LEFT JOIN db_amazon_adv.t_amz_adv_auth a ON a.id = p.advauthId "
            + "LEFT JOIN db_admin.t_sys_app_store_group g ON g.id = a.groupid "
            + "ORDER BY p.id LIMIT " + MAX_ROWS;
        List<Map<String, Object>> rows = normalize(jdbc.queryForList(sql));
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql",
            "note", "来自 AEC 已落库授权表，非实时接口；store_scope=profileid，用于 ads_* 工具。",
            "stores", rows, "total", rows.size());
    }

    private static List<Map<String, Object>> normalize(List<Map<String, Object>> in) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (in == null) return out;
        for (Map<String, Object> row : in) {
            Map<String, Object> r = new LinkedHashMap<>();
            if (row != null) {
                for (Map.Entry<String, Object> e : row.entrySet())
                    r.put(e.getKey(), jsonSafe(e.getValue()));
            }
            out.add(r);
        }
        return out;
    }

    private static Object jsonSafe(Object v) {
        if (v == null) return null;
        if (v instanceof String || v instanceof Boolean || v instanceof Integer || v instanceof Long) return v;
        // MySQL BIGINT UNSIGNED 经 JDBC 返回 BigInteger；转 double 会丢精度（如 groupid 102184196314759643 被四舍五入成 ...648），
        // 超过 JS 安全整数的 ID 必须以字符串返回，否则模型复制 groupid 调后续工具时查不到数据。
        if (v instanceof java.math.BigInteger) {
            java.math.BigInteger bi = (java.math.BigInteger) v;
            if (bi.abs().compareTo(java.math.BigInteger.valueOf(9007199254740991L)) <= 0) return bi.longValue();
            return bi.toString();
        }
        if (v instanceof java.math.BigDecimal) {
            java.math.BigDecimal bd = (java.math.BigDecimal) v;
            if (bd.scale() <= 0) {
                java.math.BigInteger bi = bd.toBigIntegerExact();
                if (bi.abs().compareTo(java.math.BigInteger.valueOf(9007199254740991L)) <= 0) return bi.longValue();
                return bd.toPlainString();
            }
        }
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isFinite(d) && d == Math.rint(d) && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE)
                return (long) d;
            return d;
        }
        if (v instanceof java.sql.Timestamp || v instanceof java.util.Date) return String.valueOf(v);
        if (v instanceof byte[]) return java.util.Base64.getEncoder().encodeToString((byte[]) v);
        return String.valueOf(v);
    }
}
