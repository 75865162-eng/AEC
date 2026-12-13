package com.aec.amazon.dq;

import com.aec.amazon.dq.engine.DqDetectEngine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 检测引擎只读安全单测：扫描过程绝不修改业务数据。
 */
public class DqDetectEngineTest {

    private final DqDetectEngine engine = new DqDetectEngine(null, null);

    @Test
    public void acceptsReadOnlySelect() {
        assertTrue(engine.isReadOnlySelect("SELECT sku FROM t_product_info WHERE sku IS NULL"));
        assertTrue(engine.isReadOnlySelect("  select count(*) from db_amazon.t_dq_rule  "));
    }

    @Test
    public void rejectsWriteKeywords() {
        assertFalse(engine.isReadOnlySelect("UPDATE t_product_info SET sku='x'"));
        assertFalse(engine.isReadOnlySelect("DELETE FROM t_product_info"));
        assertFalse(engine.isReadOnlySelect("SELECT 1; DROP TABLE t_product_info"));
        assertFalse(engine.isReadOnlySelect("INSERT INTO t_dq_issue VALUES(...)"));
        assertFalse(engine.isReadOnlySelect("TRUNCATE t_dq_issue"));
    }

    @Test
    public void rejectsNonSelectAndNull() {
        assertFalse(engine.isReadOnlySelect(null));
        assertFalse(engine.isReadOnlySelect(""));
        assertFalse(engine.isReadOnlySelect("SHOW TABLES"));
    }

    @Test
    public void columnNamesWithForbiddenSubstringAreAllowed() {
        // created_at / update_time 等列名含 create/update 子串但非独立关键字，不应被误伤
        assertTrue(engine.isReadOnlySelect("SELECT created_at, updated_at FROM t_dq_issue ORDER BY created_at"));
    }
}
