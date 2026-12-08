package com.aec.ai.lili;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** StoreDataTools 只读安全闸门的确定性测试：不连数据库，纯校验逻辑。 */
class StoreDataToolsTest {

    @Test
    void allowsReadOnlyQueries() {
        assertNull(StoreDataTools.guardReadOnly("SELECT * FROM orders LIMIT 10"));
        assertNull(StoreDataTools.guardReadOnly("select count(*) from products"));
        assertNull(StoreDataTools.guardReadOnly("SHOW TABLES"));
        assertNull(StoreDataTools.guardReadOnly("DESCRIBE orders"));
        assertNull(StoreDataTools.guardReadOnly("WITH t AS (SELECT 1) SELECT * FROM t"));
        assertNull(StoreDataTools.guardReadOnly("SELECT updated_at FROM orders;")); // 列名含 update 不误伤
    }

    @Test
    void rejectsWriteKeywords() {
        // 写语句要么被前缀闸门拦、要么被关键字闸门拦——只要拒绝即可
        assertNotNull(StoreDataTools.guardReadOnly("INSERT INTO orders VALUES (1)"));
        assertNotNull(StoreDataTools.guardReadOnly("UPDATE orders SET x=1"));
        assertNotNull(StoreDataTools.guardReadOnly("DELETE FROM orders"));
        assertNotNull(StoreDataTools.guardReadOnly("DROP TABLE orders"));
        assertNotNull(StoreDataTools.guardReadOnly("ALTER TABLE orders ADD x INT"));
        assertNotNull(StoreDataTools.guardReadOnly("TRUNCATE orders"));
        // 以 SELECT 开头但含写关键字的（如 CTE 内）必须走关键字闸门
        assertTrue(StoreDataTools.guardReadOnly("SELECT 1; UPDATE orders SET x=1") != null);
    }

    @Test
    void rejectsWriteInsideCte() {
        // WITH 前缀放行，但其中的写关键字仍必须被拦
        assertTrue(StoreDataTools.guardReadOnly("WITH t AS (DELETE FROM orders) SELECT * FROM t") != null);
    }

    @Test
    void rejectsMultipleStatements() {
        assertEquals("multiple_statements",
            StoreDataTools.guardReadOnly("SELECT 1; DROP TABLE orders"));
        assertEquals("multiple_statements",
            StoreDataTools.guardReadOnly("SELECT 1; SELECT 2"));
    }

    @Test
    void rejectsNonSelectPrefix() {
        assertEquals("only_select_show_describe_explain_allowed",
            StoreDataTools.guardReadOnly("CALL some_proc()"));
        assertEquals("only_select_show_describe_explain_allowed",
            StoreDataTools.guardReadOnly("SET GLOBAL x=1"));
    }

    @Test
    void rejectsOutfileAndDangerousFunctions() {
        assertTrue(StoreDataTools.guardReadOnly("SELECT * FROM orders INTO OUTFILE '/tmp/x'") != null);
        assertTrue(StoreDataTools.guardReadOnly("SELECT LOAD_FILE('/etc/passwd')") != null);
    }

    @Test
    void stripsCommentsBeforeGuard() {
        // 注释里藏写语句，去注释后仍是 SELECT，应放行
        assertNull(StoreDataTools.guardReadOnly("/* INSERT INTO x */ SELECT 1"));
        // 用注释拼接绕过前缀，去注释后是 DELETE，应拒绝
        assertEquals("only_select_show_describe_explain_allowed",
            StoreDataTools.guardReadOnly("/* SELECT 1 */ DELETE FROM orders"));
    }

    @Test
    void blocksConfiguredTablePrefixes() {
        StoreDataTools tools = new StoreDataTools(null, "secret_,internal_");
        Map<String, Object> r = (Map<String, Object>) tools.describeTable(new java.util.HashMap<>(Map.of("table", "secret_tokens")));
        List<?> tables = (List<?>) r.get("tables");
        Map<?, ?> first = (Map<?, ?>) tables.get(0);
        assertEquals("table_not_allowed", first.get("error"));
    }

    @Test
    void describeRequiresTable() {
        StoreDataTools tools = new StoreDataTools(null, "");
        Map<String, Object> r = (Map<String, Object>) tools.describeTable(new java.util.HashMap<String, Object>());
        assertEquals("table_or_tables_required", r.get("error"));
    }
}
