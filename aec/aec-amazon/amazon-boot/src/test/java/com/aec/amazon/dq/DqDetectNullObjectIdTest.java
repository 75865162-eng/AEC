package com.aec.amazon.dq;

import com.aec.amazon.dq.engine.DqDetectEngine;
import com.aec.amazon.dq.mapper.DqIssueMapper;
import com.aec.amazon.dq.pojo.entity.DqIssue;
import com.aec.amazon.dq.pojo.entity.DqRule;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 回归单测：PRODUCT_KEY_MISSING 命中行的 object_id 为 NULL 时，
 * runRule 不得抛 NPE（历史 bug：issueTitle 拼接处 objectId.isEmpty()）。
 */
public class DqDetectNullObjectIdTest {

    @Test
    public void nullObjectIdDoesNotThrowAndStillUpserts() {
        // 假 JdbcTemplate：返回一行 object_id=NULL、marketplace=NULL 的检测结果
        // （引擎调用单参 queryForList(String)，故覆盖单参重载；若 check_sql 真失败会向上抛标记规则失败）
        JdbcTemplate jdbc = new JdbcTemplate() {
            @Override
            public List<Map<String, Object>> queryForList(String sql) throws DataAccessException {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("object_id", null);
                row.put("marketplace", null);
                row.put("current_value", "MOOCY drift sock");
                return List.of(row);
            }
        };

        AtomicInteger upserts = new AtomicInteger();
        AtomicInteger evidences = new AtomicInteger();
        DqIssueMapper mapper = (DqIssueMapper) Proxy.newProxyInstance(
                DqIssueMapper.class.getClassLoader(),
                new Class<?>[]{DqIssueMapper.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "upsertIssue":
                            DqIssue i = (DqIssue) args[0];
                            assertNotNull(i.getIssueTitle(), "issueTitle 不应为 null");
                            assertNotNull(i.getIssueKey(), "issueKey 不应为 null");
                            upserts.incrementAndGet();
                            return 1;
                        case "insertEvidence":
                            evidences.incrementAndGet();
                            return 1;
                        default:
                            return null;
                    }
                });

        DqRule rule = new DqRule();
        rule.setRuleCode("PRODUCT_KEY_MISSING");
        rule.setRuleVersion("v1.0");
        rule.setRuleName("商品关键字段缺失");
        rule.setDomainCode("PRODUCT");
        rule.setIssueType("MISSING");
        rule.setSeverity("P1");
        rule.setCheckSql("SELECT id AS object_id, name AS current_value FROM db_amazon.t_product_info WHERE sku IS NULL");
        rule.setEnabled(1);

        DqDetectEngine engine = new DqDetectEngine(jdbc, mapper);
        assertDoesNotThrow(() -> engine.runRule(rule), "NULL object_id 不应导致 NPE");
        assertEquals(1, upserts.get(), "应写入 1 条问题");
        // 核心回归点：NULL object_id 不再抛 NPE，且问题被正常写入
        assertTrue(upserts.get() >= 1);
    }
}
