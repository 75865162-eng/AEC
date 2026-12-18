package com.aec.amazon.dq;

import com.aec.amazon.dq.service.impl.DqRepairServiceImpl;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DHC 首页补录闭环单测：能力声明白名单 / 未知规则拒绝 / 空 issueKey 防御 / 模式判定。
 * 仅测无外部依赖的纯逻辑，DB/Feign 写入路径由受控 migration + 生产只读验收覆盖。
 */
public class DqRepairServiceTest {

    private final DqRepairServiceImpl svc = new DqRepairServiceImpl();

    @Test
    public void capabilitySeasonIsFieldMode() {
        Map<String, Object> c = svc.repairCapability("SEASON_WEIGHT_RANGE");
        assertEquals(Boolean.TRUE, c.get("supported"));
        assertEquals("FIELD", c.get("mode"));
        assertEquals("product_seasonality_weights", c.get("targetTable"));
        Collection<?> fields = (Collection<?>) c.get("fields");
        assertTrue(fields.contains("w1"));
        assertTrue(fields.contains("w12"));
    }

    @Test
    public void capabilityPurchaseCostTargetsSourceTableNotDerived() {
        Map<String, Object> c = svc.repairCapability("PROFIT_COST_MISSING");
        assertEquals(Boolean.TRUE, c.get("supported"));
        // 关键：必须写真实成本源表（本地物料主档 price，事实层/ProfitV2 均以此兜底），不能写派生利润结果表
        assertEquals("db_erp.t_erp_material.price", c.get("targetTable"));
        assertTrue(((Collection<?>) c.get("fields")).contains("purchaseCost"));
    }

    @Test
    public void capabilityProductKeyAndAdReport() {
        assertEquals("t_product_info", svc.repairCapability("PRODUCT_KEY_MISSING").get("targetTable"));
        Map<String, Object> ad = svc.repairCapability("AD_REPORT_STALE");
        assertEquals(Boolean.TRUE, ad.get("supported"));
        assertEquals("REPULL", ad.get("mode"));
    }

    @Test
    public void unknownRuleIsNotSupported() {
        Map<String, Object> c = svc.repairCapability("SOMETHING_NEW");
        assertEquals(Boolean.FALSE, c.get("supported"));
        assertEquals("REDIRECT", c.get("mode"));
        assertTrue(String.valueOf(c.get("reason")).contains("首页补录"));
    }

    @Test
    public void nullRuleIsNotSupported() {
        assertEquals(Boolean.FALSE, svc.repairCapability(null).get("supported"));
    }

    /** 空 issueKey 在触碰 DB 前即拒绝，验证前端无法无对象补录。 */
    @Test
    public void emptyIssueKeyRejectedBeforeDb() {
        Map<String, Object> r = svc.repair(null, Map.of("w1", 50), "tester");
        assertEquals(Boolean.FALSE, r.get("ok"));
        assertTrue(String.valueOf(r.get("reason")).contains("issueKey"));
        Map<String, Object> r2 = svc.repair("   ", Map.of("w1", 50), "tester");
        assertEquals(Boolean.FALSE, r2.get("ok"));
    }
}
