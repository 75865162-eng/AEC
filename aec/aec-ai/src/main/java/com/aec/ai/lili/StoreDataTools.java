package com.aec.ai.lili;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;

import com.aec.ai.lili.RuntimeTools.ExtraSkillTool;

/**
 * P0 数据底座三件套：data_list_tables / data_describe_table / data_query。
 *
 * <p>移植多宝鱼 MCP 的 data_* 语义到 AEC：在【独立的业务库只读连接】上执行 MySQL 方言的
 * 只读 SQL。以 ExtraSkillTool 形式注入现有 lili MCP，工具名保持标准名（无 provider 前缀）。</p>
 *
 * <p>安全三闸门：
 * <ol>
 *   <li>连接层：专用只读 DB 账号（GRANT SELECT），见 deploy/aec-p0/mysql-init/25-mcp-readonly.sql；</li>
 *   <li>语句层：{@link #guardReadOnly(String)} 只允许单条 SELECT/SHOW/DESCRIBE/EXPLAIN，
 *       拒绝多语句、写关键字、危险函数与注释绕过；</li>
 *   <li>结果层：强制 200 行上限，会话级 SET TRANSACTION READ ONLY。</li>
 * </ol>
 *
 * <p>本类不进城任何业务断言，不造假数据；查询失败原样返回错误信息供调用方决策。</p>
 */
public final class StoreDataTools {

    private static final int MAX_ROWS = 200;
    private static final int MAX_SQL_LEN = 8000;
    private static final int MAX_TABLES = 20;

    /** 可在配置中收紧的表名前缀黑名单（逗号分隔，默认空=全表暴露）。 */
    private final Set<String> blockedPrefixes;

    private final JdbcTemplate jdbc;

    public StoreDataTools(JdbcTemplate jdbc) {
        this(jdbc, "");
    }

    public StoreDataTools(JdbcTemplate jdbc, String blockedPrefixCsv) {
        this.jdbc = jdbc;
        this.blockedPrefixes = new LinkedHashSet<>();
        if (blockedPrefixCsv != null) {
            for (String s : blockedPrefixCsv.split(",")) {
                String p = s.trim().toLowerCase(Locale.ROOT);
                if (!p.isEmpty()) this.blockedPrefixes.add(p);
            }
        }
    }

    // ---------------- 工具定义（ExtraSkillTool）----------------

    private static final Map<String, Object> NO_ARGS_SCHEMA =
        Ports.jsonObject("type", "object", "properties", new LinkedHashMap<String, Object>());

    private static Map<String, Object> describeSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("table", Ports.jsonObject("type", "string"));
        props.put("tables", Ports.jsonObject("type", "array", "items", Ports.jsonObject("type", "string")));
        return Ports.jsonObject("type", "object", "properties", props);
    }

    private static Map<String, Object> querySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("sql", Ports.jsonObject("type", "string"));
        return Ports.jsonObject("type", "object", "properties", props, "required", List.of("sql"));
    }

    /** 供 LiliMcpController 注入 RuntimeTools.Options.extraSkillTools。 */
    public List<ExtraSkillTool> extraSkillTools() {
        List<ExtraSkillTool> out = new ArrayList<>();
        out.add(new ExtraSkillTool(
            new Ports.ToolDefinition("data_list_tables",
                "START HERE for any question about the seller's Amazon business. Lists SQL tables in the real store extract with row counts and descriptions. Then data_describe_table for columns, then data_query for SQL.",
                NO_ARGS_SCHEMA, Ports.annotations(true)),
            (name, args) -> listTables()));
        out.add(new ExtraSkillTool(
            new Ports.ToolDefinition("data_describe_table",
                "Column names, types and meanings for one or several tables. Pass tables:[...] (up to 20) to describe many in one call, or table:'name' for one.",
                describeSchema(), Ports.annotations(true)),
            (name, args) -> describeTable(args)));
        out.add(new ExtraSkillTool(
            new Ports.ToolDefinition("data_query",
                "Answer any question about the seller's real Amazon store data with one read-only MySQL SQL query. Aggregations, joins and trends. Capped at 200 rows. Writes and multi-statements are rejected.",
                querySchema(), Ports.annotations(true)),
            (name, args) -> query(args)));
        return out;
    }

    // ---------------- 实现 ----------------

    /** data_list_tables：information_schema 自动暴露业务库所有表（含行数与注释）。 */
    public Object listTables() {
        String sql = "SELECT TABLE_SCHEMA AS `schema`, TABLE_NAME AS `table`, TABLE_ROWS AS approx_rows, "
            + "TABLE_COMMENT AS comment FROM information_schema.TABLES "
            + "WHERE TABLE_SCHEMA = DATABASE() ORDER BY TABLE_NAME";
        List<Map<String, Object>> rows = raw(sql);
        List<Map<String, Object>> visible = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            String t = String.valueOf(r.get("table"));
            if (!isBlocked(t)) visible.add(r);
        }
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql", "dialect", "mysql",
            "tables", visible, "total", visible.size(),
            "note", "全表自动暴露；如需收紧可配置 ai.datasource.biz.blockedPrefixes。行数为估算。");
    }

    /** data_describe_table：支持 tables[]（≤20）批量，或 table 单表。 */
    public Object describeTable(Map<String, Object> args) {
        List<String> names = new ArrayList<>();
        Object tablesObj = args == null ? null : args.get("tables");
        if (tablesObj instanceof List) {
            for (Object o : (List<?>) tablesObj) if (o != null) names.add(String.valueOf(o));
        } else {
            Object one = args == null ? null : args.get("table");
            if (one != null) names.add(String.valueOf(one));
        }
        if (names.isEmpty())
            return Ports.jsonObject("ok", false, "error", "table_or_tables_required");
        if (names.size() > MAX_TABLES)
            return Ports.jsonObject("ok", false, "error", "too_many_tables", "max", MAX_TABLES);

        List<Map<String, Object>> out = new ArrayList<>();
        for (String name : names) {
            if (!isSafeIdentifier(name) || isBlocked(name)) {
                out.add(Ports.jsonObject("table", name, "error", "table_not_allowed"));
                continue;
            }
            String sql = "SELECT COLUMN_NAME AS `column`, DATA_TYPE AS `type`, "
                + "CHARACTER_MAXIMUM_LENGTH AS max_len, IS_NULLABLE AS nullable, COLUMN_KEY AS `key`, "
                + "COLUMN_DEFAULT AS `default`, COLUMN_COMMENT AS comment "
                + "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                + "AND TABLE_NAME = '" + name.replace("'", "''") + "' ORDER BY ORDINAL_POSITION";
            List<Map<String, Object>> cols = raw(sql);
            out.add(Ports.jsonObject("table", name, "columns", cols, "columnCount", cols.size()));
        }
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql", "tables", out);
    }

    /** data_query：只读 MySQL 查询，200 行上限。 */
    public Object query(Map<String, Object> args) {
        Object sqlObj = args == null ? null : args.get("sql");
        if (!(sqlObj instanceof String))
            return Ports.jsonObject("ok", false, "error", "sql_required");
        String sql = ((String) sqlObj).trim();
        if (sql.isEmpty())
            return Ports.jsonObject("ok", false, "error", "empty_sql");
        if (sql.length() > MAX_SQL_LEN)
            return Ports.jsonObject("ok", false, "error", "sql_too_long", "max", MAX_SQL_LEN);

        String problem = guardReadOnly(sql);
        if (problem != null)
            return Ports.jsonObject("ok", false, "error", "read_only_violation", "reason", problem);

        // 单条语句的聚合/分页查询也强制行数上限，避免大结果集拖垮生产库。
        String capped = sql.endsWith(";") ? sql.substring(0, sql.length() - 1).trim() : sql;
        String limited = "SELECT * FROM (" + capped + ") AS __aec_ro LIMIT " + MAX_ROWS;

        try {
            jdbc.execute("SET SESSION TRANSACTION READ ONLY");
        } catch (RuntimeException ignored) {
            // 只读账号下 SET SESSION 可能被拒；连接层只读才是最终防线，此处尽力而为。
        }
        long start = System.currentTimeMillis();
        List<Map<String, Object>> rows = raw(limited);
        long ms = System.currentTimeMillis() - start;
        return Ports.jsonObject("ok", true, "source", "aec-biz-mysql", "dialect", "mysql",
            "rows", rows.size(), "truncated", rows.size() >= MAX_ROWS, "elapsedMs", ms,
            "data", rows);
    }

    // ---------------- 安全闸门 ----------------

    /** 返回 null=安全；否则返回拒绝原因。 */
    static String guardReadOnly(String sql) {
        String s = stripComments(sql).trim();
        if (s.isEmpty()) return "empty_after_strip";
        // 多语句：除末尾一个分号外不允许任何分号。
        String body = s.endsWith(";") ? s.substring(0, s.length() - 1) : s;
        if (body.indexOf(';') >= 0) return "multiple_statements";
        String lower = body.toLowerCase(Locale.ROOT);
        if (!(lower.startsWith("select") || lower.startsWith("show")
            || lower.startsWith("describe") || lower.startsWith("desc ") || lower.startsWith("explain")
            || lower.startsWith("with "))) // WITH ... CTE 是合法只读查询，多宝鱼 SQL playbook 大量使用
            return "only_select_show_describe_explain_allowed";
        // 写/DDL/权限关键字（作为独立词出现才拦截，避免误伤列名 like updated_at）
        String[] forbidden = {
            "insert", "update", "delete", "drop", "alter", "create", "truncate", "replace",
            "grant", "revoke", "commit", "rollback", "call", "procedure", "trigger", "event",
            "load_file", "outfile", "dumpfile", "into outfile", "into dumpfile",
            "set global", "set session", "set @@", "lock tables", "unlock tables",
            "handler", "prepare ", "execute ", "deallocate"
        };
        for (String kw : forbidden) {
            if (Pattern.compile("\\b" + Pattern.quote(kw.trim()) + "\\b", Pattern.CASE_INSENSITIVE).matcher(body).find())
                return "forbidden_keyword:" + kw.trim();
        }
        // SELECT ... INTO OUTFILE / DUMPFILE / @variable
        if (Pattern.compile("\\binto\\s+(outfile|dumpfile|@)", Pattern.CASE_INSENSITIVE).matcher(body).find())
            return "forbidden_into_clause";
        return null;
    }

    /** 去掉 -- 、# 、/* *\/ 注释，防止注释里藏写语句骗过前缀检查。 */
    static String stripComments(String sql) {
        String s = sql.replaceAll("/\\*.*?\\*/", " ");
        s = s.replaceAll("--[^\n\r]*", " ");
        s = s.replaceAll("#[^\n\r]*", " ");
        return s.trim();
    }

    private boolean isBlocked(String table) {
        String t = table.toLowerCase(Locale.ROOT);
        for (String p : blockedPrefixes) if (t.startsWith(p)) return true;
        return false;
    }

    private static boolean isSafeIdentifier(String name) {
        return name != null && name.matches("[A-Za-z0-9_]{1,128}");
    }

    /** 用 JdbcTemplate 执行只读查询，结果转为 List<Map>，不依赖任何业务类型。 */
    private List<Map<String, Object>> raw(String sql) {
        return jdbc.query(sql, rs -> {
            List<Map<String, Object>> out = new ArrayList<>();
            int cols = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                for (int i = 1; i <= cols; i++) {
                    String label = rs.getMetaData().getColumnLabel(i);
                    m.put(label == null ? ("col" + i) : label, jsonSafe(rs.getObject(i)));
                }
                out.add(m);
            }
            return out;
        });
    }

    /** JDBC 原生类型 → JsonSupport 安全类型，避免 Date/Timestamp/BigDecimal 序列化失败。 */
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
            if (Double.isFinite(d) && d == Math.rint(d) && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
                return (long) d;   // 显式分支，避免三元运算符把 long/double 提升为 Double
            }
            return d;
        }
        if (v instanceof java.sql.Timestamp || v instanceof java.util.Date) return String.valueOf(v);
        if (v instanceof byte[]) return java.util.Base64.getEncoder().encodeToString((byte[]) v);
        return String.valueOf(v);
    }
}
