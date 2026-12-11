package com.aec.amazon.strategy.service.impl;

import com.aec.amazon.strategy.engine.InventoryHealthEngine;
import com.aec.amazon.strategy.mapper.StrategyMapper;
import com.aec.amazon.strategy.pojo.entity.ProductInventoryHealth;
import com.aec.amazon.strategy.pojo.entity.ProductStrategyTag;
import com.aec.amazon.strategy.service.IP1StrategyService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * P1 商品经营策略服务实现。
 *
 * <p>重算流程：读 t_replenish_result 真实结果 → 映射到 ProductInventoryHealth
 * → 调用 {@link InventoryHealthEngine} 分档（唯一口径）→ 幂等写库存健康表 + 自动生成
 * A维生命周期 / B维库存健康标签（人工锁定行由 SQL 保护不覆盖）+ 记录变化历史。</p>
 */
@Service("p1StrategyService")
@RequiredArgsConstructor
public class P1StrategyServiceImpl extends ServiceImpl<StrategyMapper, ProductInventoryHealth> implements IP1StrategyService {

    @Resource
    private InventoryHealthEngine engine;

    @Override
    public List<ProductInventoryHealth> queryHealth(String sku, String status, Integer riskLevel, Integer limit) {
        LambdaQueryWrapper<ProductInventoryHealth> qw = new LambdaQueryWrapper<>();
        qw.eq(sku != null && !sku.isEmpty(), ProductInventoryHealth::getSku, sku);
        qw.eq(status != null && !status.isEmpty(), ProductInventoryHealth::getHealthStatus, status);
        qw.eq(riskLevel != null, ProductInventoryHealth::getRiskLevel, riskLevel);
        qw.orderByAsc(ProductInventoryHealth::getRiskLevel);
        if (limit != null && limit > 0) qw.last("LIMIT " + limit);
        return this.list(qw);
    }

    @Override
    public List<ProductStrategyTag> queryTags(String sku, String dimension, Integer limit) {
        return baseMapper.selectTags(sku, dimension, limit);
    }

    @Override
    public Map<String, Object> recalculate(boolean dryRun) {
        long t0 = System.currentTimeMillis();
        List<Map<String, Object>> src = baseMapper.selectReplenishSource();

        // 商品上架时间索引：sku -> openDate
        Map<String, Date> openDateMap = new HashMap<>();
        for (Map<String, Object> p : baseMapper.selectProductOpenDates()) {
            Object sku = p.get("sku");
            Object od = p.get("openDate");
            if (sku != null && od instanceof Date) {
                openDateMap.put(sku.toString(), (Date) od);
            }
        }

        Map<String, Integer> statusCount = new LinkedHashMap<>();
        int scanned = 0, written = 0, needsData = 0, overstock = 0;

        for (Map<String, Object> row : src) {
            String sku = str(row.get("sku"));
            if (sku.isEmpty()) continue;
            scanned++;

            ProductInventoryHealth h = new ProductInventoryHealth();
            h.setSku(sku);
            h.setAsin(str(row.get("asin")));
            h.setMarketplaceid(str(row.get("marketplaceid")));
            h.setShopid(parseLong(row.get("shopid")));
            h.setGroupid(parseLong(row.get("groupid")));
            h.setSalesMonth(toInt(row.get("salesMonth")));
            h.setFbaAvailable(toInt(row.get("fbaAvailable")));
            h.setInboundConfirmed(toInt(row.get("inboundConfirmed")));
            h.setCoverDays(toDecimal(row.get("coverDays")));
            h.setSourceCoverDays(toDecimal(row.get("coverDays")));
            h.setSourceStatus(str(row.get("sourceStatus")));
            h.setStockoutDate(toSqlDate(row.get("stockoutDate")));
            h.setArriveDate(toSqlDate(row.get("arriveDate")));
            h.setCalcTime(new Date());

            // 唯一分档引擎
            engine.evaluate(h);

            String st = h.getHealthStatus();
            statusCount.merge(st, 1, Integer::sum);
            if (InventoryHealthEngine.S_NEEDS_DATA.equals(st)) needsData++;
            if (Boolean.TRUE.equals(h.getOverstockFlag())) overstock++;

            if (!dryRun) {
                baseMapper.upsertHealth(h);

                // ---- B 维库存健康标签 ----
                writeTag(h.getSellerAccountId(), sku, h.getAsin(), h.getMarketplaceid(), "B",
                        engine.healthTagCode(st), "SYSTEM", "库存健康分档:" + st + "/" + h.getCalcVersion(), false);

                // ---- A 维生命周期标签 ----
                Integer openDays = null;
                Date od = openDateMap.get(sku);
                if (od != null) {
                    LocalDate openLd = od.toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDate();
                    openDays = (int) ChronoUnit.DAYS.between(openLd, LocalDate.now());
                }
                String aCode = engine.lifecycleTagCode(openDays, h.getSalesMonth());
                writeTag(h.getSellerAccountId(), sku, h.getAsin(), h.getMarketplaceid(), "A",
                        aCode, "SYSTEM", "上架天数:" + openDays + "/月销:" + h.getSalesMonth(), false);
                written++;
            }
        }

        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("dryRun", dryRun);
        stat.put("calcVersion", InventoryHealthEngine.CALC_VERSION);
        stat.put("scanned", scanned);
        stat.put("written", written);
        stat.put("needsData", needsData);
        stat.put("overstock", overstock);
        stat.put("statusCount", statusCount);
        stat.put("elapsedMs", System.currentTimeMillis() - t0);
        return stat;
    }

    private void writeTag(Long sellerAccountId, String sku, String asin, String marketplaceid,
                          String dim, String code, String source, String reason, boolean locked) {
        ProductStrategyTag t = new ProductStrategyTag();
        t.setSellerAccountId(sellerAccountId);
        t.setSku(sku);
        t.setAsin(asin);
        t.setMarketplaceid(marketplaceid);
        t.setDimension(dim);
        t.setTagCode(code);
        t.setSource(source);
        t.setLocked(locked);
        t.setReason(reason);
        t.setRuleVersion(InventoryHealthEngine.CALC_VERSION);
        t.setCalcTime(new Date());
        baseMapper.upsertTag(t);
    }

    // ===== 类型转换辅助 =====
    private String str(Object o) { return o == null ? "" : o.toString().trim(); }
    private Long parseLong(Object o) {
        if (o == null) return null;
        try { return Long.parseLong(o.toString().trim()); } catch (Exception e) { return null; }
    }
    private Integer toInt(Object o) {
        if (o == null) return null;
        try { return ((Number) o).intValue(); } catch (Exception e) { return null; }
    }
    private BigDecimal toDecimal(Object o) {
        if (o == null) return null;
        try { return new BigDecimal(o.toString()); } catch (Exception e) { return null; }
    }
    private java.util.Date toSqlDate(Object o) {
        if (o instanceof java.util.Date) return new java.util.Date(((java.util.Date) o).getTime());
        if (o instanceof LocalDate) return java.sql.Date.valueOf((LocalDate) o);
        return null;
    }
}
