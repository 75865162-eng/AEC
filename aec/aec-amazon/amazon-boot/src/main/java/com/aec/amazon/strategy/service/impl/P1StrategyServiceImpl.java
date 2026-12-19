package com.aec.amazon.strategy.service.impl;

import com.aec.amazon.strategy.engine.InventoryHealthEngine;
import com.aec.amazon.strategy.engine.SeasonalityWeightEngine;
import com.aec.amazon.strategy.engine.DemandForecastEngine;
import com.aec.amazon.strategy.mapper.StrategyMapper;
import com.aec.amazon.strategy.pojo.entity.ProductInventoryHealth;
import com.aec.amazon.strategy.pojo.entity.ProductStrategyTag;
import com.aec.amazon.strategy.pojo.entity.ProductSeasonalityWeights;
import com.aec.amazon.strategy.pojo.entity.ProductDemandForecast;
import com.aec.amazon.strategy.service.IP1StrategyService;
import com.aec.common.mvc.FileUpload;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
    @Resource
    private SeasonalityWeightEngine seasonEngine;
    @Resource
    private DemandForecastEngine forecastEngine;
    @Resource
    private FileUpload fileUpload;

    @Override
    public List<ProductInventoryHealth> queryHealth(String sku, String status, Integer riskLevel, String marketplaceid, Integer limit) {
        LambdaQueryWrapper<ProductInventoryHealth> qw = new LambdaQueryWrapper<>();
        qw.eq(sku != null && !sku.isEmpty(), ProductInventoryHealth::getSku, sku);
        qw.eq(status != null && !status.isEmpty(), ProductInventoryHealth::getHealthStatus, status);
        qw.eq(riskLevel != null, ProductInventoryHealth::getRiskLevel, riskLevel);
        qw.eq(marketplaceid != null && !marketplaceid.isEmpty(), ProductInventoryHealth::getMarketplaceid, marketplaceid);
        // 修复：NEEDS_DATA 行 risk_level 为 NULL，MySQL 升序会把 NULL 排最前导致默认前 200 条全是 NEEDS_DATA。
        // 改为非 NULL 风险等级优先升序(1马上断货→4冗余)，NULL(数据不足)排最后；无 limit 也需稳定排序。
        qw.last("ORDER BY (risk_level IS NULL), risk_level ASC, sku ASC"
                + (limit != null && limit > 0 ? " LIMIT " + limit : ""));
        List<ProductInventoryHealth> list = this.list(qw);
        fillDisplayFields(list);
        return list;
    }

    /**
     * 展示字段补齐（非计算/非落库）：按 sku+marketplaceid 补产品图片，按 groupid 补店铺名。
     * 图片 URL 复用全系统统一的 FileUpload.getPictureImage；无图片时不伪造 URL，留空由前端显示占位图。
     * 任何查询失败都不影响主数据返回，只让展示字段留空（G-DATA：不补造）。
     */
    private void fillDisplayFields(List<ProductInventoryHealth> list) {
        if (list == null || list.isEmpty()) return;
        List<String> skus = new ArrayList<>();
        List<Long> groupids = new ArrayList<>();
        for (ProductInventoryHealth h : list) {
            if (h.getSku() != null && !skus.contains(h.getSku())) skus.add(h.getSku());
            if (h.getGroupid() != null && !groupids.contains(h.getGroupid())) groupids.add(h.getGroupid());
        }
        Map<String, String> imgMap = queryImageMap(skus);
        Map<Long, String> nameMap = queryGroupNameMap(groupids);
        for (ProductInventoryHealth h : list) {
            String key = h.getSku() + "|" + (h.getMarketplaceid() == null ? "" : h.getMarketplaceid());
            String raw = imgMap.get(key);
            if (raw != null) h.setImage(fileUpload.getPictureImage(raw));
            if (h.getGroupid() != null) h.setGroupname(nameMap.get(h.getGroupid()));
            h.setMarketplacename(marketCode(h.getMarketplaceid()));
        }
    }

    private void fillDisplayFieldsForForecast(List<ProductDemandForecast> list) {
        if (list == null || list.isEmpty()) return;
        List<String> skus = new ArrayList<>();
        for (ProductDemandForecast f : list) {
            if (f.getSku() != null && !skus.contains(f.getSku())) skus.add(f.getSku());
        }
        Map<String, String> imgMap = queryImageMap(skus);
        for (ProductDemandForecast f : list) {
            String key = f.getSku() + "|" + (f.getMarketplaceid() == null ? "" : f.getMarketplaceid());
            String raw = imgMap.get(key);
            if (raw != null) f.setImage(fileUpload.getPictureImage(raw));
            f.setMarketplacename(marketCode(f.getMarketplaceid()));
        }
    }

    private Map<String, String> queryImageMap(List<String> skus) {
        Map<String, String> out = new HashMap<>();
        if (skus == null || skus.isEmpty()) return out;
        try {
            for (Map<String, Object> row : baseMapper.selectProductImages(skus)) {
                String sku = row.get("sku") == null ? "" : String.valueOf(row.get("sku"));
                String fnsku = row.get("fnsku") == null ? "" : String.valueOf(row.get("fnsku"));
                String asin = row.get("asin") == null ? "" : String.valueOf(row.get("asin"));
                String mkt = row.get("marketplaceid") == null ? "" : String.valueOf(row.get("marketplaceid"));
                Object img = row.get("image");
                if (img == null) continue;
                String v = String.valueOf(img);
                // 同一行的 sku/fnsku/asin 指向同一商品图片；三者都建键，
                // 这样前端按 FNSKU(X00) 或 ASIN(B0) 取图都能命中，不再只认平台 SKU。
                if (!sku.isEmpty()) out.put(sku + "|" + mkt, v);
                if (!fnsku.isEmpty()) out.put(fnsku + "|" + mkt, v);
                if (!asin.isEmpty()) out.put(asin + "|" + mkt, v);
            }
        } catch (Exception e) {
            log.warn("补商品图片失败（不影响主数据）: " + e.getMessage());
        }
        return out;
    }

    /**
     * 全站复用的 SKU 产品图片批量查询（国家-店铺名规则的配套能力）。
     * 返回 sku|marketplaceid -> 可访问图片URL；无图不返回该键，前端显示占位图，不补造URL。
     */
    @Override
    public Map<String, String> queryProductImageUrls(List<String> skus) {
        Map<String, String> raw = queryImageMap(skus);
        Map<String, String> out = new HashMap<>();
        for (Map.Entry<String, String> e : raw.entrySet()) {
            String url = fileUpload.getPictureImage(e.getValue());
            if (url == null || url.isEmpty()) continue;
            out.put(e.getKey(), url); // sku|marketplaceid 精确键
            String sku = e.getKey().split("\\|")[0];
            // 仅当该 sku 尚无映射时放置 sku 简键，保证只按 sku 展示的页面也能复用
            if (!out.containsKey(sku)) out.put(sku, url);
        }
        return out;
    }

    private Map<Long, String> queryGroupNameMap(List<Long> groupids) {
        Map<Long, String> out = new HashMap<>();
        if (groupids == null || groupids.isEmpty()) return out;
        try {
            for (Map<String, Object> row : baseMapper.selectGroupNames(groupids)) {
                Object gid = row.get("groupid");
                Object name = row.get("groupname");
                if (gid != null && name != null) out.put(Long.valueOf(String.valueOf(gid)), String.valueOf(name));
            }
        } catch (Exception e) {
            log.warn("补店铺名失败（不影响主数据）: " + e.getMessage());
        }
        return out;
    }

    /** marketplaceid → 国家码（复用前端 getCountryCode 同一映射，用于"国家-店铺名"展示）。 */
    private String marketCode(String marketplaceid) {
        if (marketplaceid == null) return "";
        switch (marketplaceid) {
            case "ATVPDKIKX0DER": return "US";
            case "A2EUQ1WTGCTBG2": return "CA";
            case "A1AM78C64UM0Y8": return "MX";
            case "A1F83G8C2ARO7P": return "UK";
            case "A1PA6795UKMFR9": return "DE";
            case "A13V1IB3VIYZZH": return "FR";
            case "A1VC38T7YXB528": return "JP";
            case "A21TJRUUN4KGV": return "IN";
            case "A1RKKUPIHCS9HS": return "ES";
            case "APJ6JRA9NG5V4": return "IT";
            case "A39IBJ37TRP1C6": return "AU";
            case "A2Q3Y263D00KWC": return "BR";
            case "A1805IZSGTT6HS": return "NL";
            case "A19VAU5U5O7RUS": return "SG";
            case "A2VIGQ35RCS4UG": return "AE";
            case "A17E79C6D8DWNP": return "SA";
            case "A33AVAJ2PDY3EV": return "TR";
            case "A1C3SOZRARQ6R3": return "PL";
            case "A2NODRKZP88ZB9": return "SE";
            case "ARBP9OOSHTCHU": return "EG";
            default: return marketplaceid;
        }
    }

    @Override
    public List<ProductStrategyTag> queryTags(String sku, String asin, String marketplaceid, String dimension, Integer limit) {
        return baseMapper.selectTagsByFilter(sku, asin, marketplaceid, dimension, limit);
    }

    // ===== 人工标签维护（标签选择闭环）=====

    /** 合法标签代码白名单：与 A/B/C/F 四维引擎输出严格一致，防臆造（季节 D 维已下线） */
    private static final Map<String, java.util.Set<String>> VALID_TAGS = new HashMap<>();
    static {
        VALID_TAGS.put("A", new java.util.HashSet<>(java.util.Arrays.asList(
                "A_NEW", "A_GROWTH", "A_MATURE", "A_DECLINE", "NEEDS_DATA")));
        VALID_TAGS.put("B", new java.util.HashSet<>(java.util.Arrays.asList(
                "B_OUT_OF_STOCK", "B_LOW", "B_HEALTHY", "B_OVERSTOCK", "NEEDS_DATA")));
        VALID_TAGS.put("C", new java.util.HashSet<>(java.util.Arrays.asList(
                "C_NEW_PROTECT", "C_NEW_ACCELERATE", "C_NEW_TEST", "C_DECLINE_REVIEW",
                "C_CONTROL", "C_DEFEND", "C_CLEAR", "C_BALANCE", "NEEDS_DATA")));
        VALID_TAGS.put("F", new java.util.HashSet<>(java.util.Arrays.asList(
                "F_GROWTH", "F_PROFIT", "F_CLEARANCE", "F_HOLD", "NEEDS_DATA")));
    }

    @Override
    public Map<String, Object> saveManualTag(ProductStrategyTag tag, Long operator) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (tag == null || str(tag.getSku()).isEmpty()) {
            r.put("ok", false); r.put("reason", "SKU 不能为空"); return r;
        }
        String dim = str(tag.getDimension()).toUpperCase();
        String code = str(tag.getTagCode()).toUpperCase();
        java.util.Set<String> valid = VALID_TAGS.get(dim);
        if (valid == null) { r.put("ok", false); r.put("reason", "维度仅支持 A/B/C/F"); return r; }
        if (!valid.contains(code)) { r.put("ok", false); r.put("reason", "标签代码非法: " + code); return r; }

        // 唯一键 uk_sku_market_dim 含 marketplaceid；MySQL 唯一键中 NULL 互不相等，
        // 传 NULL 会导致 ON DUPLICATE KEY 失效、重复导入产生重复行。统一规范化为空串。
        if (tag.getMarketplaceid() == null) tag.setMarketplaceid("");

        tag.setDimension(dim);
        tag.setTagCode(code);
        tag.setSource("MANUAL");
        tag.setLocked(true);
        tag.setOperator(operator);
        tag.setCalcTime(new Date());
        tag.setRuleVersion("MANUAL-" + InventoryHealthEngine.CALC_VERSION);
        if (str(tag.getReason()).isEmpty()) tag.setReason("人工选择标签");

        // 旧值（同 sku+market+dim）用于变化历史；market 为空按空串匹配
        String market = tag.getMarketplaceid() == null ? "" : tag.getMarketplaceid();
        String oldCode = null;
        for (ProductStrategyTag t : baseMapper.selectTags(tag.getSku(), dim, null, 500)) {
            String tm = t.getMarketplaceid() == null ? "" : t.getMarketplaceid();
            if (market.equals(tm)) { oldCode = t.getTagCode(); break; }
        }

        baseMapper.upsertManualTag(tag);
        if (oldCode != null && !oldCode.equals(code)) {
            baseMapper.insertHistory(tag.getSellerAccountId(), tag.getSku(), tag.getMarketplaceid(),
                    dim, oldCode, code, tag.getReason(), "MANUAL", operator);
        }
        r.put("ok", true);
        r.put("sku", tag.getSku());
        r.put("dimension", dim);
        r.put("tagCode", code);
        r.put("locked", true);
        r.put("changed", oldCode != null && !oldCode.equals(code));
        r.put("oldCode", oldCode);
        return r;
    }

    /**
     * 批量导入：逐行复用单条口径（校验白名单→幂等落库→锁定→变化历史）。
     * 单行失败只记录原因，不中断其它行；空行/非法标签不臆造、不补零。
     * 上限 5000 行防滥用。
     */
    @Override
    public Map<String, Object> batchImportTags(List<ProductStrategyTag> rows, Long operator) {
        Map<String, Object> r = new LinkedHashMap<>();
        List<Map<String, Object>> details = new ArrayList<>();
        if (rows == null || rows.isEmpty()) {
            r.put("total", 0); r.put("success", 0); r.put("failed", 0);
            r.put("details", details); r.put("reason", "无导入数据");
            return r;
        }
        int limit = Math.min(rows.size(), 5000);
        int success = 0, failed = 0;
        for (int i = 0; i < limit; i++) {
            ProductStrategyTag row = rows.get(i);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("row", i + 1);
            d.put("sku", row == null ? null : row.getSku());
            d.put("dimension", row == null ? null : row.getDimension());
            d.put("tagCode", row == null ? null : row.getTagCode());
            try {
                Map<String, Object> one = saveManualTag(row, operator);
                boolean ok = Boolean.TRUE.equals(one.get("ok"));
                d.put("ok", ok);
                if (!ok) d.put("reason", one.get("reason"));
                if (ok) d.put("changed", one.get("changed"));
                if (ok) success++; else failed++;
            } catch (Exception e) {
                d.put("ok", false);
                d.put("reason", "系统异常：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                failed++;
            }
            details.add(d);
        }
        r.put("total", limit);
        r.put("received", rows.size());
        r.put("success", success);
        r.put("failed", failed);
        r.put("details", details);
        return r;
    }

    @Override
    public List<Map<String, Object>> queryProfiles(String sku, Integer limit) {
        List<Map<String, Object>> all = baseMapper.selectAllProfiles();
        if (sku != null && !sku.isEmpty()) {
            all.removeIf(p -> !sku.equals(str(p.get("sku"))));
        }
        if (limit != null && limit > 0 && all.size() > limit) return new ArrayList<>(all.subList(0, limit));
        return all;
    }

    @Override
    public Map<String, Object> saveProfile(Map<String, Object> profile) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (profile == null || str(profile.get("sku")).isEmpty()) {
            r.put("ok", false); r.put("reason", "SKU 不能为空"); return r;
        }
        String goal = profile.get("goal") == null ? null : str(profile.get("goal"));
        if (goal != null && !goal.isEmpty()) {
            java.util.Set<String> goals = new java.util.HashSet<>(java.util.Arrays.asList(
                    "F_GROWTH", "F_PROFIT", "F_CLEARANCE", "F_HOLD"));
            if (!goals.contains(goal)) { r.put("ok", false); r.put("reason", "经营目标非法: " + goal); return r; }
        }
        java.math.BigDecimal minProfit = null;
        if (profile.get("minProfit") != null && !str(profile.get("minProfit")).isEmpty()) {
            try { minProfit = new java.math.BigDecimal(str(profile.get("minProfit"))); }
            catch (Exception e) { r.put("ok", false); r.put("reason", "最低利润格式非法"); return r; }
        }
        java.sql.Date deadline = null;
        if (profile.get("deadline") != null && !str(profile.get("deadline")).isEmpty()) {
            try { deadline = java.sql.Date.valueOf(str(profile.get("deadline"))); }
            catch (Exception e) { r.put("ok", false); r.put("reason", "截止日格式非法(YYYY-MM-DD)"); return r; }
        }
        int rows = baseMapper.upsertProfile(
                str(profile.get("sku")), (String) profile.get("asin"), (String) profile.get("marketplaceid"),
                (String) profile.get("owner"), goal, (Boolean) profile.get("locked"), minProfit, deadline,
                (String) profile.get("notes"));
        r.put("ok", rows > 0);
        r.put("sku", profile.get("sku"));
        r.put("goal", goal);
        return r;
    }

    @Override
    public Map<String, Object> recalculate(boolean dryRun) {
        long t0 = System.currentTimeMillis();
        List<Map<String, Object>> src = baseMapper.selectReplenishSource();

        // 经营主档索引（C/F维标签来源）：sku+market -> goal/owner
        Map<String, Map<String, Object>> profileMap = new HashMap<>();
        for (Map<String, Object> p : baseMapper.selectAllProfiles()) {
            profileMap.put(tagKey(str(p.get("sku")), str(p.get("marketplaceid"))), p);
        }
        Map<String, Integer> statusCount = new LinkedHashMap<>();
        int scanned = 0, written = 0, needsData = 0, overstock = 0, skipped = 0;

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

            // ---- 无数据跳过：既无销售数据、也无库存数据（FBA可售 + 确认在途）----
            // 这类行不做库存健康分档、不刷新库存健康表、不写/不覆盖任何经营标签，
            // 完全保留其原有标签状态（含此前历史重算写入的标签），只有任一数据的行才参与打标。
            int salesQty = h.getSalesMonth() == null ? 0 : h.getSalesMonth();
            int fbaQty = h.getFbaAvailable() == null ? 0 : h.getFbaAvailable();
            int inboundQty = h.getInboundConfirmed() == null ? 0 : h.getInboundConfirmed();
            if (salesQty <= 0 && fbaQty <= 0 && inboundQty <= 0) {
                skipped++;
                continue;
            }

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

                // ---- A 维生命周期标签（openDays 由 SQL LEFT JOIN 直接算出）----
                Integer openDays = toInt(row.get("openDays"));
                String aCode = engine.lifecycleTagCode(openDays, h.getSalesMonth());
                writeTag(h.getSellerAccountId(), sku, h.getAsin(), h.getMarketplaceid(), "A",
                        aCode, "SYSTEM", "上架天数:" + openDays + "/月销:" + h.getSalesMonth(), false);

                // ---- C 维经营策略 / F 维经营目标标签（来自主档，缺省 NEEDS_DATA）----
                Map<String, Object> prof = profileMap.get(tagKey(sku, str(row.get("marketplaceid"))));
                String goal = prof == null ? "" : str(prof.get("goal"));
                String owner = prof == null ? "" : str(prof.get("owner"));
                // C维：由生命周期+库存健康组合推导的经营策略（组合式，非写死几十种）
                String cCode = strategyTagCode(aCode, st);
                writeTag(h.getSellerAccountId(), sku, h.getAsin(), h.getMarketplaceid(), "C",
                        cCode, "SYSTEM", "组合:" + aCode + "+" + st, false);
                // F维：经营目标（主档配置，未配置 NEEDS_DATA）
                writeTag(h.getSellerAccountId(), sku, h.getAsin(), h.getMarketplaceid(), "F",
                        forecastEngine.goalTagCode(goal), "SYSTEM",
                        goal.isEmpty() ? "主档未配置经营目标" : "主档目标:" + goal + "/负责人:" + owner, false);
                written++;
            }
        }

        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("dryRun", dryRun);
        stat.put("calcVersion", InventoryHealthEngine.CALC_VERSION);
        stat.put("scanned", scanned);
        stat.put("skipped", skipped);
        stat.put("written", written);
        stat.put("needsData", needsData);
        stat.put("overstock", overstock);
        stat.put("statusCount", statusCount);
        stat.put("elapsedMs", System.currentTimeMillis() - t0);
        return stat;
    }

    /** C维经营策略：A生命周期 × B库存健康 组合推导（组合式，不写死几十种） */
    private String strategyTagCode(String aCode, String healthStatus) {
        if ("A_NEW".equals(aCode)) {
            if (InventoryHealthEngine.S_OUT.equals(healthStatus)) return "C_NEW_PROTECT";
            if (InventoryHealthEngine.S_HIGH.equals(healthStatus)) return "C_NEW_ACCELERATE";
            return "C_NEW_TEST";
        }
        if ("A_DECLINE".equals(aCode)) return "C_DECLINE_REVIEW";
        // 成熟/成长期：按库存状态
        if (InventoryHealthEngine.S_OUT.equals(healthStatus)) return "C_CONTROL";
        if (InventoryHealthEngine.S_LOW.equals(healthStatus)) return "C_DEFEND";
        if (InventoryHealthEngine.S_HIGH.equals(healthStatus)) return "C_CLEAR";
        return "C_BALANCE";
    }

    /** 标签/索引复合键：sku + '|' + market */
    private String tagKey(String sku, String market) {
        return sku + "|" + (market == null ? "" : market);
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

    // ===== 需求预测 =====
    @Override
    public List<ProductDemandForecast> queryForecasts(String sku, String confidence, String marketplaceid, Integer limit) {
        List<ProductDemandForecast> list = baseMapper.selectForecasts(sku, confidence, marketplaceid, limit);
        fillDisplayFieldsForForecast(list);
        return list;
    }

    @Override
    public Map<String, Object> recalculateForecast(int targetMonth, boolean dryRun) {
        long t0 = System.currentTimeMillis();
        if (targetMonth < 1 || targetMonth > 12) targetMonth = java.time.LocalDate.now().getMonthValue();

        List<Map<String, Object>> src = baseMapper.selectForecastSource();
        // 断货信号索引（低基数保护）：sku+market -> dataEnough/status
        Map<String, Map<String, Object>> signalMap = new HashMap<>();
        for (Map<String, Object> s : baseMapper.selectStockoutSignals()) {
            signalMap.put(tagKey(str(s.get("sku")), str(s.get("marketplaceid"))), s);
        }
        // 权重索引（按 ASIN 关联）：权重表的 sku 实为 ASIN（B0...），
        // 而补货结果 sku 是卖家 SKU（7W-... / FNSKU），用 sku 关联永远落空。
        // 策略：asin+market 精确优先 → asin 任意一条回灌(同 asin 多站点共享权重) → 父级继承。
        Map<String, ProductSeasonalityWeights> weightByAsinMarket = new HashMap<>();
        Map<String, ProductSeasonalityWeights> weightByAsin = new HashMap<>();
        Map<String, ProductSeasonalityWeights> parentMap = new HashMap<>();
        for (ProductSeasonalityWeights w : baseMapper.selectAllWeights()) {
            String asin = str(w.getAsin());
            String wSku = str(w.getSku());
            String keyAsin = asin.isEmpty() ? wSku : asin;  // 兼容无 asin 的旧行用 sku
            // 精确站点优先：不覆盖已存在的精确匹配（保留首条有效）
            weightByAsinMarket.putIfAbsent(tagKey(keyAsin, str(w.getMarketplaceid())), w);
            // asin 回灌兜底：任取一条有 12 月权重的行
            weightByAsin.putIfAbsent(keyAsin, w);
            if (Boolean.TRUE.equals(w.getIsParent())) parentMap.put(keyAsin, w);
        }

        int scanned = 0, written = 0, lowBase = 0, needsData = 0, histCompleteCount = 0;
        Map<String, Integer> confCount = new LinkedHashMap<>();

        for (Map<String, Object> row : src) {
            String sku = str(row.get("sku"));
            if (sku.isEmpty()) continue;
            scanned++;

            ProductDemandForecast f = new ProductDemandForecast();
            f.setSku(sku);
            f.setAsin(str(row.get("asin")));
            f.setMarketplaceid(str(row.get("marketplaceid")));
            f.setSalesToday(toInt(row.get("salesToday")));
            f.setSalesSeven(toInt(row.get("salesSeven")));
            f.setSalesFifteen(toInt(row.get("salesFifteen")));
            f.setSalesMonth(toInt(row.get("salesMonth")));
            // 唯一基数：P0 加权日均 avg_sales（店铺日销公式）与 P0 data_enough
            f.setAvgSales(toDecimal(row.get("avgSales")));
            Object dataEnoughObj = row.get("dataEnough");
            f.setDataEnough(dataEnoughObj == null ? Boolean.FALSE
                    : (dataEnoughObj instanceof Boolean ? (Boolean) dataEnoughObj
                    : (dataEnoughObj instanceof Number ? ((Number) dataEnoughObj).intValue() != 0
                    : "1".equals(String.valueOf(dataEnoughObj)) || "true".equalsIgnoreCase(String.valueOf(dataEnoughObj)))));

            // ---- 去年同窗口(目标月+后2月)销量：置信度诊断展示 + 降级判定，不参与预测公式 ----
            // 数据来自 P2 已落库的 t_replenish_result.history_detail（HistorySeasonEngine 权威口径）；
            // 解析失败/无数据 → histComplete=false → 置信度最多 MEDIUM（缺失不报错、不阻断补货）。
            HistoryWindow hist = parseHistoryWindow(row.get("historyDetail"), str(row.get("historyDataStatus")));
            f.setHistRefMonths(hist.refMonths);
            f.setHistMonthQty(hist.monthQtyJson);
            f.setHistDataStatus(hist.status);
            f.setHistComplete(hist.complete);

            // 季节权重：asin+站点精确 → asin 回灌(同 asin 其它站点权重) → 父级继承
            String asin = str(row.get("asin"));
            String keyAsin = asin.isEmpty() ? sku : asin;
            ProductSeasonalityWeights sw = weightByAsinMarket.get(tagKey(keyAsin, str(row.get("marketplaceid"))));
            if (sw == null) sw = weightByAsin.get(keyAsin);
            if (sw == null) sw = parentMap.get(keyAsin);
            // 单一 P0 基数口径：基准月权重=当前月权重；到货/目标月权重用于 R
            int currentMonth = java.time.LocalDate.now().getMonthValue();
            Integer curW = seasonEngine.weightOf(sw, currentMonth);
            f.setBaseWeight(curW == null ? null : java.math.BigDecimal.valueOf(curW));

            // 生命周期低基数（openDays<=30 新品）
            Integer openDays = toInt(row.get("openDays"));
            boolean lifecycleLow = openDays != null && openDays <= 30;
            // 断货导致低基数：data_enough=0 或异常状态
            Map<String, Object> sig = signalMap.get(tagKey(sku, str(row.get("marketplaceid"))));
            boolean stockoutLow = false;
            if (sig != null) {
                Object de = sig.get("dataEnough");
                stockoutLow = (de instanceof Number && ((Number) de).intValue() == 0)
                        || "无法预测".equals(str(sig.get("sourceStatus")));
            }

            // 广告增量预测：本轮不臆造广告增量（t_amz广告归因不重复计入），默认 0
            // 后续 P2 决策引擎可回传真实的 adIncremental
            forecastEngine.evaluate(f, sw, targetMonth, lifecycleLow, stockoutLow, null, hist.complete);
            if (Boolean.TRUE.equals(hist.complete)) histCompleteCount++;

            String conf = f.getConfidence();
            confCount.merge(conf, 1, Integer::sum);
            if (Boolean.TRUE.equals(f.getLowBaseRisk())) lowBase++;
            if (DemandForecastEngine.CONF_NEEDS_DATA.equals(f.getConfidence()) || f.getForecast30() == null) needsData++;

            if (!dryRun) {
                baseMapper.upsertForecast(f);
                // D维标签已在 recalculate(库存健康) 生成；需求预测不重复写，只更新预测表
                written++;
            }
        }

        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("dryRun", dryRun);
        stat.put("mode", DemandForecastEngine.MODE_P0_AVG_DAILY);
        stat.put("targetMonth", targetMonth);
        stat.put("formulaVersion", DemandForecastEngine.CALC_VERSION);
        stat.put("scanned", scanned);
        stat.put("written", written);
        stat.put("lowBaseRisk", lowBase);
        stat.put("needsData", needsData);
        stat.put("histComplete", histCompleteCount);
        stat.put("confidenceCount", confCount);
        stat.put("elapsedMs", System.currentTimeMillis() - t0);
        return stat;
    }

    // ===== 季节权重 =====
    @Override
    public List<ProductSeasonalityWeights> queryWeights() {
        return baseMapper.selectAllWeights();
    }

    @Override
    public ProductSeasonalityWeights getWeight(String sku, String marketplaceid) {
        return baseMapper.selectWeight(sku, marketplaceid);
    }

    @Override
    public Map<String, Object> saveWeight(ProductSeasonalityWeights w) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (w == null || w.getSku() == null || w.getSku().isEmpty()) {
            r.put("ok", false); r.put("reason", "SKU 不能为空");
            return r;
        }
        // 校验权重范围（10~100，NULL 允许=NEEDS_DATA）
        Integer[] all = weightArray(w);
        for (Integer v : all) {
            if (!seasonEngine.validWeight(v)) {
                r.put("ok", false); r.put("reason", "权重必须在 10~100 之间");
                return r;
            }
        }
        // 唯一键 uk_sku_market(sku,marketplaceid)：MySQL 唯一键中 NULL 互不相等，
        // marketplaceid 传 NULL 会导致 ON DUPLICATE KEY 失效、重复保存产生重复行。统一规范化为空串。
        if (w.getMarketplaceid() == null) w.setMarketplaceid("");
        if (w.getSource() == null || w.getSource().isEmpty()) w.setSource("MANUAL");
        // 字段长度兜底：product_seasonality_weights.source VARCHAR(20)、reason VARCHAR(255)。
        // AI 提案常带完整来源URL/长推理文本，超出会触发 MysqlDataTruncation 导致整行导入失败。
        // 权重表只保留短枚举来源；完整文本由调用方写入本地产品工作簿 improvement.seasonEvidence（LONGTEXT）。
        String src = w.getSource();
        if (src.length() > 20) {
            String up = src.toUpperCase(java.util.Locale.ROOT);
            w.setSource(up.contains("MANUAL") ? "MANUAL" : up.contains("SYSTEM") ? "SYSTEM" : "AGENT_PROPOSAL");
        }
        if (w.getReason() != null && w.getReason().length() > 255) {
            w.setReason(w.getReason().substring(0, 255));
        }
        String market = w.getMarketplaceid();
        ProductSeasonalityWeights old = baseMapper.selectWeight(w.getSku(), market);
        w.setVersion(SeasonalityWeightEngine.CALC_VERSION);
        w.setCalcTime(new java.util.Date());
        // 置信度：配置月份数 >= 12 为 HIGH，>=6 为 MEDIUM，否则 LOW
        int cnt = 0; for (Integer v : all) if (v != null) cnt++;
        String confidence = cnt >= 12 ? "HIGH" : cnt >= 6 ? "MEDIUM" : "LOW";
        w.setConfidence(confidence);
        int rows = baseMapper.upsertWeight(w);
        // 变化历史：新增（old=null，old_weights 记 null 表示新增前无值）或权重/来源实质变化都记录，支撑审计与回滚。
        String oldW = weightJson(old), newW = weightJson(w);
        boolean changed = old == null
                || !oldW.equals(newW)
                || !str(old.getSource()).equalsIgnoreCase(str(w.getSource()));
        if (changed) {
            baseMapper.insertWeightHistory(w.getSellerAccountId(), w.getSku(), market,
                oldW, newW, old == null ? null : old.getSource(), w.getSource(),
                old == null ? null : old.getConfidence(), confidence,
                str(w.getReason()).isEmpty() ? (old == null ? "初始导入权重" : "人工保存权重") : w.getReason(),
                w.getSellerAccountId());
        }
        r.put("ok", rows > 0);
        r.put("configuredMonths", cnt);
        r.put("version", w.getVersion());
        r.put("changed", changed);
        return r;
    }

    /** 12 月权重数组（固定顺序 w1..w12）。 */
    private Integer[] weightArray(ProductSeasonalityWeights w) {
        return new Integer[]{w.getW1(),w.getW2(),w.getW3(),w.getW4(),w.getW5(),w.getW6(),
                             w.getW7(),w.getW8(),w.getW9(),w.getW10(),w.getW11(),w.getW12()};
    }

    /** 12 月权重序列化为 JSON 数组字符串（null 保留为 null，不补零）。 */
    private String weightJson(ProductSeasonalityWeights w) {
        if (w == null) return null;
        StringBuilder sb = new StringBuilder("[");
        Integer[] a = weightArray(w);
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(a[i] == null ? "null" : a[i].toString());
        }
        return sb.append(']').toString();
    }

    /**
     * 批量导入淡旺季权重：逐行复用 saveWeight 口径（校验→幂等→历史），单行失败不中断其它行。
     * AI 提案来源 AGENT_PROPOSAL；MANUAL 锁定行默认跳过，防止 AI 覆盖人工结果。
     */
    @Override
    public Map<String, Object> batchImportWeights(List<ProductSeasonalityWeights> rows, Long operator, boolean skipLocked) {
        Map<String, Object> r = new LinkedHashMap<>();
        List<Map<String, Object>> details = new ArrayList<>();
        if (rows == null || rows.isEmpty()) {
            r.put("total", 0); r.put("success", 0); r.put("failed", 0); r.put("skipped", 0);
            r.put("details", details); r.put("reason", "无导入数据");
            return r;
        }
        int limit = Math.min(rows.size(), 5000);
        int success = 0, failed = 0, skipped = 0;
        for (int i = 0; i < limit; i++) {
            ProductSeasonalityWeights row = rows.get(i);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("row", i + 1);
            d.put("sku", row == null ? null : row.getSku());
            d.put("marketplaceid", row == null ? null : row.getMarketplaceid());
            try {
                if (row == null || str(row.getSku()).isEmpty()) {
                    d.put("ok", false); d.put("reason", "SKU 不能为空"); failed++; details.add(d); continue;
                }
                String market = row.getMarketplaceid() == null ? "" : row.getMarketplaceid();
                row.setMarketplaceid(market);
                ProductSeasonalityWeights existing = baseMapper.selectWeight(row.getSku(), market);
                // MANUAL 人工锁定：AI 提案不得覆盖（skipLocked=true 且现有来源为 MANUAL）
                if (skipLocked && existing != null && "MANUAL".equalsIgnoreCase(str(existing.getSource()))) {
                    d.put("ok", false); d.put("skipped", true);
                    d.put("reason", "人工锁定行跳过（source=MANUAL），AI 提案不覆盖");
                    skipped++; details.add(d); continue;
                }
                // 来源：调用方指定（AGENT_PROPOSAL/MANUAL/SYSTEM），缺省按 AGENT_PROPOSAL
                if (str(row.getSource()).isEmpty()) row.setSource("AGENT_PROPOSAL");
                if (operator != null) row.setSellerAccountId(row.getSellerAccountId() == null ? operator : row.getSellerAccountId());
                // saveWeight 会把 source/reason 截断到权重表字段长度内，故先留存完整文本，
                // 成功落库后写入本地产品工作簿 improvement.seasonEvidence（长文本不丢失，可在详情页查看/编辑）。
                String fullReason = row.getReason();
                String fullConfidence = row.getConfidence();
                String fullSource = row.getSource();
                Map<String, Object> one = saveWeight(row);
                boolean ok = Boolean.TRUE.equals(one.get("ok"));
                d.put("ok", ok);
                d.put("source", row.getSource());
                d.put("confidence", row.getConfidence());
                if (!ok) d.put("reason", one.get("reason"));
                if (ok) {
                    d.put("changed", one.get("changed"));
                    int ev = writeSeasonEvidence(row.getSku(), fullReason, fullConfidence, fullSource);
                    d.put("evidenceWritten", ev > 0);
                    success++;
                } else failed++;
            } catch (Exception e) {
                d.put("ok", false);
                d.put("reason", "系统异常：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                failed++;
            }
            details.add(d);
        }
        r.put("total", limit);
        r.put("received", rows.size());
        r.put("success", success);
        r.put("failed", failed);
        r.put("skipped", skipped);
        r.put("details", details);
        return r;
    }

    /**
     * 把完整的推理依据(reason)/置信度(confidence)/来源(source)写入本地产品工作簿的
     * improvement.seasonEvidence 节点。db_erp.t_erp_material.workbook_detail 为 LONGTEXT，
     * 无长度限制，且正是本地产品详情页「旺季表格」所在工作簿，天然同源、可编辑。
     * 采用读-合并-写回，仅覆盖 seasonEvidence 节点，保留工作簿其余内容。
     * 产品主档按 sku(=ASIN, 系统统一口径) 匹配；匹配不到(非本地产品)返回 0，不影响权重导入。
     */
    private int writeSeasonEvidence(String sku, String reason, String confidence, String source) {
        if (sku == null || sku.isEmpty()) return 0;
        try {
            String raw = baseMapper.selectWorkbookDetail(sku);
            JsonObject wb;
            if (raw == null || raw.trim().isEmpty()) {
                wb = new JsonObject(); // 无工作簿：新建载体
            } else {
                // 已有工作簿必须是合法 JSON 对象才合并；解析失败则跳过，绝不整段覆盖破坏业务数据
                try {
                    wb = JsonParser.parseString(raw).getAsJsonObject();
                } catch (Exception bad) {
                    return 0;
                }
            }
            JsonObject improvement = wb.has("improvement") && wb.get("improvement").isJsonObject()
                    ? wb.getAsJsonObject("improvement") : new JsonObject();
            JsonObject ev = new JsonObject();
            ev.addProperty("reason", reason == null ? "" : reason);
            ev.addProperty("confidence", confidence == null ? "" : confidence);
            ev.addProperty("source", source == null ? "" : source);
            ev.addProperty("calcTime", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date()));
            improvement.add("seasonEvidence", ev);
            wb.add("improvement", improvement);
            return baseMapper.updateSeasonEvidence(sku, wb.toString());
        } catch (Exception e) {
            // 证据写入失败不影响权重导入主流程
            return 0;
        }
    }

    @Override
    public List<Map<String, Object>> queryWeightHistory(String sku, String marketplaceid, Integer limit) {
        int lim = limit == null || limit <= 0 ? 50 : Math.min(limit, 500);
        return baseMapper.selectWeightHistory(sku, marketplaceid, lim);
    }

    @Override
    public Map<String, Object> restoreWeightFromHistory(Long historyId) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (historyId == null) { r.put("ok", false); r.put("reason", "历史ID不能为空"); return r; }
        Map<String, Object> h = baseMapper.selectWeightHistoryById(historyId);
        if (h == null) { r.put("ok", false); r.put("reason", "历史记录不存在"); return r; }
        String sku = str(h.get("sku"));
        String market = h.get("marketplaceid") == null ? "" : str(h.get("marketplaceid"));
        String oldWeights = h.get("old_weights") == null ? null : str(h.get("old_weights"));
        if (sku.isEmpty() || oldWeights == null || oldWeights.isEmpty() || "null".equalsIgnoreCase(oldWeights)) {
            r.put("ok", false); r.put("reason", "该历史为初始新增（无旧值），无法回滚到更早版本"); return r;
        }
        Integer[] arr = parseWeightJson(oldWeights);
        if (arr == null) { r.put("ok", false); r.put("reason", "历史权重格式非法"); return r; }
        ProductSeasonalityWeights w = new ProductSeasonalityWeights();
        w.setSku(sku); w.setMarketplaceid(market);
        Object asin = h.get("asin"); w.setAsin(asin == null ? null : str(asin));
        Object sa = h.get("seller_account_id"); w.setSellerAccountId(sa == null ? null : parseLong(sa));
        Integer[] keys = arr;
        w.setW1(keys[0]); w.setW2(keys[1]); w.setW3(keys[2]); w.setW4(keys[3]);
        w.setW5(keys[4]); w.setW6(keys[5]); w.setW7(keys[6]); w.setW8(keys[7]);
        w.setW9(keys[8]); w.setW10(keys[9]); w.setW11(keys[10]); w.setW12(keys[11]);
        String src = h.get("old_source") == null ? "SYSTEM" : str(h.get("old_source"));
        w.setSource(src.isEmpty() ? "SYSTEM" : src);
        w.setReason("回滚到历史记录 #" + historyId + " 的旧值");
        Map<String, Object> saved = saveWeight(w);
        boolean ok = Boolean.TRUE.equals(saved.get("ok"));
        r.put("ok", ok);
        r.put("sku", sku);
        r.put("restoredFromHistoryId", historyId);
        r.put("reason", ok ? null : saved.get("reason"));
        return r;
    }

    /** 解析 [100,null,90,...] 形式的12月权重JSON数组；非法返回 null。 */
    private Integer[] parseWeightJson(String json) {
        String s = json == null ? "" : json.trim();
        if (!s.startsWith("[") || !s.endsWith("]")) return null;
        String body = s.substring(1, s.length() - 1).trim();
        if (body.isEmpty()) return null;
        String[] parts = body.split(",", -1);
        if (parts.length != 12) return null;
        Integer[] out = new Integer[12];
        for (int i = 0; i < 12; i++) {
            String p = parts[i].trim();
            if ("null".equalsIgnoreCase(p) || p.isEmpty()) { out[i] = null; continue; }
            try { out[i] = Integer.valueOf(p); } catch (NumberFormatException e) { return null; }
        }
        return out;
    }

    // ===== 去年同窗口销量解析（供置信度诊断 + 降级判定）=====
    /** 解析结果：refMonths=月份列表, monthQtyJson=三月销量JSON, status=数据质量, complete=三月是否齐全 */
    private static class HistoryWindow {
        String refMonths;
        String monthQtyJson;
        String status;
        boolean complete;
        HistoryWindow(String refMonths, String monthQtyJson, String status, boolean complete) {
            this.refMonths = refMonths; this.monthQtyJson = monthQtyJson;
            this.status = status; this.complete = complete;
        }
    }

    /**
     * 解析 t_replenish_result.history_detail（HistorySeasonEngine.toDetail 产出的 JSON）。
     * 口径：仅当 dataStatus=VALID 且 refMonths 三个月在 monthlyQty 中均存在且 >0 → complete=true；
     * 其余（无数据/部分/为0/异常/解析失败）→ complete=false（置信度最多 MEDIUM），但不报错、不阻断。
     */
    private HistoryWindow parseHistoryWindow(Object rawDetail, String dataStatus) {
        String status = (dataStatus == null || dataStatus.isEmpty()) ? "NO_HISTORY" : dataStatus;
        if (rawDetail == null) return new HistoryWindow(null, null, status, false);
        try {
            JsonObject d = JsonParser.parseString(String.valueOf(rawDetail)).getAsJsonObject();
            StringBuilder months = new StringBuilder();
            if (d.has("refMonths") && d.get("refMonths").isJsonArray()) {
                for (com.google.gson.JsonElement e : d.getAsJsonArray("refMonths")) {
                    if (months.length() > 0) months.append(',');
                    months.append(e.getAsString());
                }
            }
            String refMonths = months.length() > 0 ? months.toString() : null;
            com.google.gson.JsonObject qty = d.has("monthlyQty") && d.get("monthlyQty").isJsonObject()
                    ? d.getAsJsonObject("monthlyQty") : null;
            String qtyJson = qty == null ? null : qty.toString();
            boolean complete = false;
            if ("VALID".equals(status) && qty != null) {
                complete = true;
                if (d.has("refMonths") && d.get("refMonths").isJsonArray()) {
                    for (com.google.gson.JsonElement e : d.getAsJsonArray("refMonths")) {
                        String m = e.getAsString();
                        if (qty.get(m) == null || !qty.get(m).isJsonPrimitive()
                                || !qty.get(m).getAsJsonPrimitive().isNumber() || qty.get(m).getAsInt() <= 0) {
                            complete = false; break;
                        }
                    }
                } else {
                    complete = false;
                }
            }
            return new HistoryWindow(refMonths, qtyJson, status, complete);
        } catch (Exception ignore) {
            return new HistoryWindow(null, null, status, false);
        }
    }

    // ===== 类型转换辅助 =====
    private String str(Object o) { return o == null ? "" : o.toString().trim(); }
    @Override
    public Map<String, Object> batchQueryForExport(List<String> skus) {
        Map<String, Object> r = new LinkedHashMap<>();
        Map<String, Object> weights = new LinkedHashMap<>();
        Map<String, Object> tags = new LinkedHashMap<>();
        r.put("weights", weights);
        r.put("tags", tags);
        if (skus == null || skus.isEmpty()) return r;
        java.util.Set<String> wanted = new java.util.HashSet<>();
        for (String s : skus) { if (str(s).trim().length() > 0) wanted.add(str(s).trim()); }
        if (wanted.isEmpty()) return r;

        // 权重：唯一事实源，按 sku 匹配（本地产品 sku 即 ASIN；存量子SKU权重按 sku 精确匹配，与详情页口径一致）
        for (ProductSeasonalityWeights w : baseMapper.selectAllWeights()) {
            if (w == null) continue;
            String key = str(w.getSku());
            if (!wanted.contains(key)) continue;
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("w1", w.getW1()); one.put("w2", w.getW2()); one.put("w3", w.getW3());
            one.put("w4", w.getW4()); one.put("w5", w.getW5()); one.put("w6", w.getW6());
            one.put("w7", w.getW7()); one.put("w8", w.getW8()); one.put("w9", w.getW9());
            one.put("w10", w.getW10()); one.put("w11", w.getW11()); one.put("w12", w.getW12());
            one.put("source", w.getSource()); one.put("confidence", w.getConfidence()); one.put("reason", w.getReason());
            // 一个 sku 多站点：优先 MANUAL，其次首个，避免覆盖
            if (!weights.containsKey(key) || "MANUAL".equalsIgnoreCase(str(w.getSource()))) weights.put(key, one);
        }
        // 经营标签：按 sku/asin 桥接，取每维 tagCode；MANUAL 优先
        for (ProductStrategyTag t : baseMapper.selectTags(null, null, null, 5000)) {
            if (t == null) continue;
            String key = str(t.getAsin());
            if (str(key).isEmpty()) key = str(t.getSku());
            if (!wanted.contains(key)) continue;
            String dim = str(t.getDimension()).toUpperCase();
            if (!java.util.Arrays.asList("A","B","C","F").contains(dim)) continue;
            Map<String, Object> row = (Map<String, Object>) tags.get(key);
            if (row == null) { row = new LinkedHashMap<>(); tags.put(key, row); }
            Object prev = row.get(dim);
            if (prev == null || "MANUAL".equalsIgnoreCase(str(t.getSource()))) row.put(dim, str(t.getTagCode()));
        }
        return r;
    }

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
        if (o instanceof CharSequence) {
            try { return java.sql.Timestamp.valueOf(o.toString().trim()); } catch (Exception ignore) {}
        }
        return null;
    }
}
