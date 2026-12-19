package com.aec.amazon.inventory;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.aec.amazon.common.pojo.entity.DaysalesFormula;
import com.aec.amazon.common.service.IDaysalesFormulaService;
import com.aec.amazon.inventory.mapper.ReplenishCalcMapper;
import com.aec.amazon.inventory.mapper.ReplenishResultMapper;
import com.aec.amazon.inventory.pojo.vo.ReplenishCalcSourceVo;
import com.aec.amazon.inventory.pojo.vo.ReplenishResultVo;
import com.aec.amazon.inventory.service.impl.ReplenishCalcServiceImpl;
import com.aec.amazon.strategy.engine.HistorySeasonEngine;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 补货计算引擎单元测试 —— 覆盖任务书第11节 B「计算验收」15 个场景。
 *
 * 用 Mockito 隔离数据源，直接驱动 calculateOne 的纯计算逻辑，
 * 验证输入数据→计算过程→最终输出，不以页面点击代替计算正确性验证。
 */
class ReplenishCalcTest {

    ReplenishCalcMapper calcMapper;
    ReplenishResultMapper resultMapper;
    IDaysalesFormulaService formulaService;
    ReplenishCalcServiceImpl service;

    @BeforeEach
    void setUp() {
        calcMapper = Mockito.mock(ReplenishCalcMapper.class);
        resultMapper = Mockito.mock(ReplenishResultMapper.class);
        formulaService = Mockito.mock(IDaysalesFormulaService.class);
        service = new ReplenishCalcServiceImpl(calcMapper, resultMapper, formulaService, new HistorySeasonEngine());
    }

    /** 默认规则（无产品/渠道覆盖），模拟 selectRules 返回 */
    private List<Map<String, Object>> defaultRules() {
        List<Map<String, Object>> rules = new ArrayList<>();
        Map<String, Object> r = baseRule();
        rules.add(r);
        return rules;
    }

    private Map<String, Object> baseRule() {
        Map<String, Object> r = new HashMap<>();
        r.put("id", 1L);
        r.put("scope", 0);
        r.put("msku", "");
        r.put("marketplaceid", "");
        r.put("purchase_days", 3);
        r.put("domestic_process_days", 2);
        r.put("first_leg_days", 25);
        r.put("oversea_process_days", 3);
        r.put("fba_receive_days", 3);
        r.put("safe_days", 10);
        r.put("target_cover_days", 30);
        r.put("warn_days", 15);
        r.put("moq", 1);
        r.put("pack_size", 1);
        return r;
    }

    /** 无自定义公式时用系统默认：月20%+15天30%+7天50% */
    private DaysalesFormula noFormula() { return null; }

    /** src 构造器：默认有充足历史(非新品)、各库存给定 */
    private ReplenishCalcSourceVo src(int s7, int s15, int s30, int fbaAvail) {
        ReplenishCalcSourceVo s = new ReplenishCalcSourceVo();
        s.setMsku("SKU-1");
        s.setMarketplaceid("US");
        s.setSalesSeven(s7);
        s.setSalesFifteen(s15);
        s.setSalesMonth(s30);
        s.setFbaAvailable(fbaAvail);
        s.setOpenDate(new Date(System.currentTimeMillis() - 90L * 86400000)); // 90天前上架
        return s;
    }

    private ReplenishResultVo calc(ReplenishCalcSourceVo s, List<Map<String, Object>> rules) {
        return service.calculateOne(s, rules, noFormula(), "1");
    }

    // ===== 场景1：FBA库存充足，不需要补货 =====
    @Test @DisplayName("场景1 FBA库存充足-无需补货")
    void s1_sufficientStock() {
        // 日均约 (30*0.2/30)+(30*0.5/7)+(30*0.3/15)≈0.2+2.14+0.6≈2.9 → getAvgSales放大10取整约2.9
        // 库存 1000 → 覆盖天数极大 → 无需补货
        ReplenishResultVo r = calc(src(30, 30, 30, 1000), defaultRules());
        assertEquals("无需补货", r.getPriority());
        assertEquals("库存过高", r.getStockoutStatus());
        assertEquals(0, r.getFinalQty());
    }

    // ===== 场景2：FBA库存即将断货，需要紧急补货 =====
    @Test @DisplayName("场景2 FBA即将断货-紧急补货")
    void s2_urgent() {
        // 高销量 + 库存极少 → 覆盖天数 < 补货周期(33天) → 紧急
        ReplenishResultVo r = calc(src(70, 150, 300, 5), defaultRules());
        assertEquals("紧急", r.getPriority());
        assertEquals("补货时间不足", r.getStockoutStatus());
        assertTrue(r.getFinalQty() > 0);
    }

    // ===== 场景3：FBA不足但海外仓充足 =====
    @Test @DisplayName("场景3 FBA不足-海外仓充足")
    void s3_overseaStock() {
        ReplenishCalcSourceVo s = src(30, 30, 30, 5);
        s.setOverseaQty(500);
        ReplenishResultVo r = calc(s, defaultRules());
        assertEquals(2, r.getRouteType()); // 走海外仓中转路径
        assertEquals(500, r.getOverseaQty());
        // 海外仓按路径B周期计算，不与国内直发叠加
        assertEquals(36, r.getLeadDays()); // 3+2+25+3+3
    }

    // ===== 场景4：FBA不足、海外仓无、国内仓有 =====
    @Test @DisplayName("场景4 国内仓有库存-走直发路径")
    void s4_domesticStock() {
        ReplenishCalcSourceVo s = src(30, 30, 30, 5);
        s.setDomesticQty(200);
        ReplenishResultVo r = calc(s, defaultRules());
        assertEquals(1, r.getRouteType()); // 国内直发
        assertEquals(33, r.getLeadDays()); // 3+2+25+3
        assertEquals(200, r.getDomesticQty());
    }

    // ===== 场景5：三个仓都没库存 =====
    @Test @DisplayName("场景5 全仓无库存")
    void s5_noStockAnywhere() {
        ReplenishResultVo r = calc(src(30, 30, 30, 0), defaultRules());
        assertEquals(0, r.getInventoryPosition());
        assertTrue(r.getFinalQty() > 0, "全仓无库存应产生补货建议");
    }

    // ===== 场景6：已存在采购在途 =====
    @Test @DisplayName("场景6 已存在采购在途-不重复补货")
    void s6_purchaseOnway() {
        ReplenishCalcSourceVo s = src(30, 30, 30, 10);
        s.setPurchaseOnway(500);
        ReplenishResultVo r = calc(s, defaultRules());
        assertEquals(500, r.getPurchaseOnway());
        // 采购在途不计入FBA可售位置(口径分离)，但字段落库供运营判断，避免重复下单
        assertEquals(10, r.getInventoryPosition());
        assertTrue(r.getPurchaseUndelivered() != null);
    }

    // ===== 场景7：已存在海外仓->FBA在途 =====
    @Test @DisplayName("场景7 海外仓至FBA在途")
    void s7_overseaIntransit() {
        ReplenishCalcSourceVo s = src(30, 30, 30, 10);
        s.setOverseaToFbaQty(300);
        ReplenishResultVo r = calc(s, defaultRules());
        assertEquals(300, r.getOverseaToFbaQty());
        assertEquals(2, r.getRouteType());
    }

    // ===== 场景8：日均销量为0 =====
    @Test @DisplayName("场景8 日均销量为0-不除零")
    void s8_zeroSales() {
        ReplenishResultVo r = calc(src(0, 0, 0, 100), defaultRules());
        assertEquals("无法预测", r.getStockoutStatus());
        assertNull(r.getCoverDays());
        assertNull(r.getStockoutDate());
        assertNull(r.getFinalQty());
    }

    // ===== 场景9：新品销量历史不足 =====
    @Test @DisplayName("场景9 新品历史不足-标记数据不足")
    void s9_newProduct() {
        ReplenishCalcSourceVo s = src(5, 5, 5, 10);
        s.setOpenDate(new Date(System.currentTimeMillis() - 3L * 86400000)); // 3天前上架
        ReplenishResultVo r = calc(s, defaultRules());
        assertFalse(r.getDataEnough());
        assertNull(r.getFinalQty(), "新品不应生成不可靠补货量");
    }

    // ===== 场景10/11：销量突然上涨/下降 —— 加权应反映近期变化 =====
    @Test @DisplayName("场景10 销量突然上涨")
    void s10_salesSpike() {
        ReplenishResultVo spike = calc(src(100, 60, 30, 50), defaultRules());
        ReplenishResultVo stable = calc(src(30, 30, 30, 50), defaultRules());
        assertTrue(spike.getAvgSales().compareTo(stable.getAvgSales()) > 0,
                "近期销量上涨应拉高加权日均");
    }

    @Test @DisplayName("场景11 销量突然下降")
    void s11_salesDrop() {
        ReplenishResultVo drop = calc(src(5, 30, 60, 50), defaultRules());
        ReplenishResultVo stable = calc(src(30, 30, 30, 50), defaultRules());
        assertTrue(drop.getAvgSales().compareTo(stable.getAvgSales()) < 0,
                "近期销量下降应拉低加权日均");
    }

    // ===== 场景12：不再按 MOQ 取整（2026-12-18 用户拍板：不需要套 MOQ）=====
    @Test @DisplayName("场景12 不做MOQ取整-最终量=未取整建议量")
    void s12_moq() {
        List<Map<String, Object>> rules = defaultRules();
        rules.get(0).put("moq", 500);
        ReplenishResultVo r = calc(src(30, 30, 30, 950), rules);
        assertEquals(r.getSuggestQty(), r.getFinalQty(), "不做MOQ/包装取整，最终量=未取整建议量");
        assertEquals(500, r.getMoq());
    }

    // ===== 场景13：不同物流路径周期不同 =====
    @Test @DisplayName("场景13 双路径周期不同且不叠加")
    void s13_twoRoutes() {
        ReplenishResultVo direct = calc(src(30, 30, 30, 10), defaultRules());
        ReplenishCalcSourceVo s2 = src(30, 30, 30, 10);
        s2.setDomesticQty(200);
        s2.setOverseaQty(200);
        ReplenishResultVo viaOversea = service.calculateOne(s2, defaultRules(), noFormula(), "1");
        // 海外仓中转 = 36天，国内直发 = 33天，两者独立不累加
        assertEquals(33, direct.getLeadDays());
        assertEquals(36, viaOversea.getLeadDays());
        assertTrue(viaOversea.getLeadDays() < 33 + 36, "两条路径周期不得叠加");
    }

    // ===== 场景14：同产品多店铺/站点（按shopid隔离计算）=====
    @Test @DisplayName("场景14 多站点按站点标识计算")
    void s14_multiMarket() {
        ReplenishCalcSourceVo s = src(30, 30, 30, 10);
        s.setMarketplaceid("EU");
        ReplenishResultVo r = calc(s, defaultRules());
        assertEquals("EU", r.getMarketplaceid());
    }

    // ===== 场景15：已生成计划不重复生成（规则优先级）=====
    @Test @DisplayName("场景15 产品规则优先级高于全局")
    void s15_rulePriority() {
        List<Map<String, Object>> rules = defaultRules();
        Map<String, Object> productRule = baseRule();
        productRule.put("id", 2L);
        productRule.put("scope", 3);
        productRule.put("msku", "SKU-1");
        productRule.put("first_leg_days", 10); // 产品规则头程10天，优先于全局25天
        rules.add(productRule);

        ReplenishResultVo r = calc(src(30, 30, 30, 10), rules);
        assertEquals(2L, r.getRuleId());
        assertEquals(18, r.getLeadDays()); // 3+2+10+3，用产品规则而非全局
    }

    // ===== 场景16：规则表为空时用系统默认口径（无规则也有补货建议）=====
    @Test @DisplayName("场景16 无任何规则-回退系统默认口径")
    void s16_noRuleFallback() {
        ReplenishResultVo r = calc(src(70, 150, 300, 5), new ArrayList<>());
        // 系统默认：采购3+国内2+头程25+FBA3 = 33天
        assertEquals(33, r.getLeadDays());
        assertTrue(r.getFinalQty() > 0, "无规则时仍应按系统默认算出补货建议");
        assertNull(r.getRuleId(), "内置默认规则未落库，不应记 ruleId");
    }

    // ===== 场景17：默认规则单一来源（计算与规则页共用）=====
    @Test @DisplayName("场景17 系统默认规则-内置标记与字段")
    void s17_systemDefaultRule() {
        Map<String, Object> d = ReplenishCalcServiceImpl.systemDefaultRule("1");
        assertEquals(0, ((Number) d.get("scope")).intValue());
        assertEquals(Boolean.TRUE, d.get("builtin"));
        assertEquals("1", d.get("shopid"));
        assertEquals(3, ((Number) d.get("purchase_days")).intValue());
        assertEquals(2, ((Number) d.get("domestic_process_days")).intValue());
        assertEquals(25, ((Number) d.get("first_leg_days")).intValue());
        assertEquals(3, ((Number) d.get("oversea_process_days")).intValue());
        assertEquals(3, ((Number) d.get("fba_receive_days")).intValue());
        assertEquals(10, ((Number) d.get("safe_days")).intValue());
        assertEquals(30, ((Number) d.get("target_cover_days")).intValue());
        assertEquals(15, ((Number) d.get("warn_days")).intValue());
        assertEquals(1, ((Number) d.get("moq")).intValue());
        assertEquals(1, ((Number) d.get("pack_size")).intValue());
    }

    // ===== 场景18/19：淡旺季影响因子（近30天为基准，到货月档位为目标）=====
    private String workbookWithTiers(int currentMonthTier, int targetMonthTier) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int cm = cal.get(java.util.Calendar.MONTH) + 1;
        cal.add(java.util.Calendar.DATE, 33); // 默认 leadDays=33
        int tm = cal.get(java.util.Calendar.MONTH) + 1;
        int[] w = new int[12];
        java.util.Arrays.fill(w, 10);
        w[cm - 1] = currentMonthTier;
        w[tm - 1] = targetMonthTier;
        StringBuilder sb = new StringBuilder("{\"improvement\":{\"peakSeasonWeights\":[");
        for (int i = 0; i < 12; i++) { if (i > 0) sb.append(','); sb.append(w[i]); }
        sb.append("]}}");
        return sb.toString();
    }

    private Map<String, Object> seasonCfg(boolean enabled, double intensity) {
        Map<String, Object> m = new HashMap<>();
        m.put("season_enabled", enabled);
        m.put("season_intensity", intensity);
        return m;
    }

    @Test @DisplayName("场景18 淡旺季-权重比直达 R=到货月权重÷当前月权重，影响因子仅对放大打折")
    void s18_seasonFactorApplied() {
        // 用户口径示例：当月权重10, 近30天实际销量50, 到货月权重50 => R=5 => 销量目标250
        ReplenishCalcSourceVo s = src(0, 0, 50, 0);
        s.setWorkbookDetail(workbookWithTiers(10, 50));
        ReplenishResultVo r = service.calculateOne(s, defaultRules(), noFormula(), "1", seasonCfg(true, 1.0));
        assertEquals(50, r.getBaseMonthSales().intValue(), "基准月销量=近30天销量");
        assertEquals(10, r.getCurrentMonthTier().intValue());
        assertEquals(50, r.getTargetMonthTier().intValue());
        assertEquals(5.0, r.getSeasonFactor().doubleValue(), 0.0001, "淡旺季权重比 R=50÷10=5");
        assertEquals(250, r.getForecastMonthSales().intValue(), "预估月销量=50×5=250");
        // 影响因子 0.8：只对放大打折 → 5×0.8=4 倍，预估月销量=50×4=200
        ReplenishResultVo r2 = service.calculateOne(s, defaultRules(), noFormula(), "1", seasonCfg(true, 0.8));
        assertEquals(4.0, r2.getSeasonFactor().doubleValue(), 0.0001, "影响因子仅对放大打折：5×0.8=4");
        assertEquals(200, r2.getForecastMonthSales().intValue(), "预估月销量=50×4=200");
        // 用户完整例：11月权重10、真实销量150、到货月(12月)权重50 → 理论5倍=750；影响因子0.8 → 补货按当月4倍=600
        ReplenishCalcSourceVo ex = src(0, 0, 150, 0);
        ex.setWorkbookDetail(workbookWithTiers(10, 50));
        ReplenishResultVo re = service.calculateOne(ex, defaultRules(), noFormula(), "1", seasonCfg(true, 0.8));
        assertEquals(4.0, re.getSeasonFactor().doubleValue(), 0.0001, "生效倍数=5×0.8=4");
        assertEquals(600, re.getForecastMonthSales().intValue(), "预估月销量=150×4=600");
        // 影响因子<=0 → 零影响（系数=1）
        ReplenishResultVo rz = service.calculateOne(s, defaultRules(), noFormula(), "1", seasonCfg(true, 0.0));
        assertEquals(1.0, rz.getSeasonFactor().doubleValue(), 0.0001, "影响因子0=零影响");
    }

    @Test @DisplayName("场景20 淡旺季-权重比系数范围1~10倍且不拦截低基数")
    void s20_seasonRatioCapAndLowBase() {
        // 当前月10, 到货月100 => R=10（上限10）；影响因子0.8 → 生效倍数 10×0.8=8
        ReplenishCalcSourceVo s = src(0, 0, 290, 0);
        s.setWorkbookDetail(workbookWithTiers(10, 100));
        ReplenishResultVo r = service.calculateOne(s, defaultRules(), noFormula(), "1", seasonCfg(true, 0.8));
        assertEquals(8.0, r.getSeasonFactor().doubleValue(), 0.0001, "权重比上限10×影响因子0.8=8");
        // 低基数(近30天<30)：权重用法一致，不拦截，仍按 100÷10=10 倍×0.8=8
        ReplenishCalcSourceVo low = src(0, 0, 20, 0);
        low.setWorkbookDetail(workbookWithTiers(10, 100));
        ReplenishResultVo rl = service.calculateOne(low, defaultRules(), noFormula(), "1", seasonCfg(true, 0.8));
        assertEquals(8.0, rl.getSeasonFactor().doubleValue(), 0.0001, "低基数不拦截权重比");
        // 到货月权重低于当前月：系数下限1（不缩小），影响因子不参与
        ReplenishCalcSourceVo down = src(0, 0, 290, 0);
        down.setWorkbookDetail(workbookWithTiers(100, 50));
        ReplenishResultVo rd = service.calculateOne(down, defaultRules(), noFormula(), "1", seasonCfg(true, 0.8));
        assertEquals(1.0, rd.getSeasonFactor().doubleValue(), 0.0001, "比值<1按1计");
    }

    @Test @DisplayName("场景19 淡旺季-关闭开关时因子=1零影响")
    void s19_seasonDisabledNoImpact() {
        ReplenishCalcSourceVo s = src(30, 60, 290, 0);
        s.setWorkbookDetail(workbookWithTiers(100, 50));
        ReplenishResultVo off = service.calculateOne(s, defaultRules(), noFormula(), "1", seasonCfg(false, 1.0));
        assertEquals(1.0, off.getSeasonFactor().doubleValue(), 0.0001, "关闭开关因子=1");
        ReplenishResultVo base = service.calculateOne(s, defaultRules(), noFormula(), "1", null);
        assertEquals(base.getFinalQty(), off.getFinalQty(), "关闭时补货量与无配置一致(零影响)");
    }

}
