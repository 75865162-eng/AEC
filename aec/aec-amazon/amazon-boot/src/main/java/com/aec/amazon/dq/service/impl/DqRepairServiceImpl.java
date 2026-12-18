package com.aec.amazon.dq.service.impl;

import com.aec.amazon.adv.api.AmazonAdvFeignClient;
import com.aec.common.result.Result;
import com.aec.amazon.dq.mapper.DqIssueMapper;
import com.aec.amazon.dq.pojo.entity.DqIssue;
import com.aec.amazon.dq.service.DqRepairService;
import com.aec.amazon.profit.engine.UniformProfitEngine;
import com.aec.amazon.profit.fact.ProfitFactService;
import com.aec.amazon.profit.service.IProfitV2Service;
import com.aec.amazon.strategy.pojo.entity.ProductSeasonalityWeights;
import com.aec.amazon.strategy.service.IP1StrategyService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.util.*;

/**
 * DHC 首页补录闭环实现。
 *
 * 纪律（G-NO-FAKE / 最小改动）：
 *  - 只按 issueKey 定位的真实问题对象补录，前端不能伪造对象/租户/站点；
 *  - 只写 real 源表（季节权重表 / 结算成本源表 / 商品主数据表），不写派生结果表；
 *  - 数值用字符串解析为 BigDecimal/Integer，非法值直接拒绝，不补 0；
 *  - 每次补录前后值 + 操作人写入 t_dq_repair_log 审计；失败也留痕；
 *  - 未知规则/无源表定位一律拒绝，返回明确 reason，绝不臆造。
 */
@Service
public class DqRepairServiceImpl implements DqRepairService {

    @Resource private DqIssueMapper issueMapper;
    @Resource private JdbcTemplate jdbcTemplate;
    @Resource private IP1StrategyService p1StrategyService;
    @Resource private IProfitV2Service profitV2Service;
    @Resource private ProfitFactService profitFactService;
    @Resource private AmazonAdvFeignClient amazonAdvFeignClient;

    /** 字段白名单：规则码 -> 允许补录的真实字段（防止前端塞任意列）。 */
    private static final Map<String, Set<String>> FIELD_WHITELIST = Map.of(
            "SEASON_WEIGHT_RANGE", Set.of("w1","w2","w3","w4","w5","w6","w7","w8","w9","w10","w11","w12","asin"),
            "SEASON_WEIGHT_MISSING", Set.of("w1","w2","w3","w4","w5","w6","w7","w8","w9","w10","w11","w12","asin"),
            "PROFIT_COST_MISSING", Set.of("purchaseCost"),
            "PRODUCT_KEY_MISSING", Set.of("sku","asin","marketplaceid"),
            "STRATEGY_GOAL_MISSING", Set.of("goal"),
            "PRODUCT_OPEN_DATE_MISSING", Set.of("openDate"),
            "AD_REPORT_STALE", Set.of("start","end")
    );
    /** 经营目标枚举（product_strategy_profile.goal），与 P1 策略口径一致。 */
    private static final Set<String> GOAL_ENUM = Set.of("GROWTH","PROFIT","CLEARANCE","HOLD");

    @Override
    public Map<String, Object> repairCapability(String ruleCode) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (ruleCode == null) { out.put("supported", false); out.put("mode", "REDIRECT"); out.put("reason", "未指定规则"); return out; }
        Set<String> fields = FIELD_WHITELIST.get(ruleCode);
        if (fields == null) {
            out.put("supported", false); out.put("mode", "REDIRECT");
            out.put("reason", "该类型暂无首页补录能力，请走既有修复入口");
            return out;
        }
        out.put("supported", true);
        out.put("ruleCode", ruleCode);
        out.put("mode", "AD_REPORT_STALE".equals(ruleCode) ? "REPULL" : "FIELD");
        out.put("fields", new ArrayList<>(fields));
        out.put("targetTable", targetTable(ruleCode));
        return out;
    }

    @Override
    public Map<String, Object> repairPreview(String issueKey) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ruleCode", null);
        if (issueKey == null || issueKey.trim().isEmpty()) {
            out.put("reason", "issueKey 不能为空");
            return out;
        }
        DqIssue issue = issueMapper.selectOne(new LambdaQueryWrapper<DqIssue>().eq(DqIssue::getIssueKey, issueKey));
        if (issue == null) { out.put("reason", "问题不存在或已被清除"); return out; }
        String rule = issue.getRuleCode();
        out.put("ruleCode", rule);
        Map<String, Object> existing = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        // B 类可补录规则：按真实记录带出已有字段，让用户看到当前值再补录。
        if ("PRODUCT_OPEN_DATE_MISSING".equals(rule)) {
            String sku = issue.getObjectId();
            String market = issue.getMarketplace();
            if (sku == null || sku.trim().isEmpty()) { out.put("reason", "问题缺少 SKU，无法预检"); return out; }
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT id, sku, asin, marketplaceid, name, openDate FROM db_amazon.t_product_info WHERE sku = ? AND marketplaceid = ? LIMIT 5",
                    sku, market == null ? "" : market);
            if (rows.isEmpty()) { out.put("reason", "商品主档未找到该 SKU/站点，禁止臆造（sku=" + sku + "）"); return out; }
            Map<String, Object> cur = rows.get(0);
            existing.put("sku", str(cur.get("sku")));
            existing.put("asin", firstNonBlank(issue.getAsin(), str(cur.get("asin"))));
            existing.put("marketplaceid", str(cur.get("marketplaceid")));
            existing.put("name", str(cur.get("name")));
            existing.put("openDate", str(cur.get("openDate")));
            existing.put("objectId", String.valueOf(cur.get("id")));
        } else if ("STRATEGY_GOAL_MISSING".equals(rule)) {
            String sku = issue.getObjectId();
            String market = issue.getMarketplace();
            if (sku == null || sku.trim().isEmpty()) { out.put("reason", "问题缺少 SKU，无法预检"); return out; }
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT goal FROM db_amazon.product_strategy_profile WHERE sku = ? AND marketplaceid = ? LIMIT 1",
                    sku, market == null ? "" : market);
            existing.put("sku", sku);
            existing.put("marketplaceid", market == null ? "" : market);
            existing.put("goal", rows.isEmpty() ? "" : str(rows.get(0).get("goal")));
            existing.put("objectId", sku);
        } else if ("SEASON_WEIGHT_MISSING".equals(rule)) {
            // 复用季节权重既有表：带出当前 12 月权重，用户只补缺失月份。
            String sku = issue.getObjectId();
            String market = issue.getMarketplace();
            if (sku == null || sku.trim().isEmpty()) { out.put("reason", "问题缺少 SKU，无法预检"); return out; }
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT w1,w2,w3,w4,w5,w6,w7,w8,w9,w10,w11,w12,asin FROM db_amazon.product_seasonality_weights WHERE sku = ? AND marketplaceid = ? LIMIT 1",
                    sku, market == null ? "" : market);
            existing.put("sku", sku);
            existing.put("marketplaceid", market == null ? "" : market);
            existing.put("asin", rows.isEmpty() ? str(issue.getAsin()) : str(rows.get(0).get("asin")));
            if (!rows.isEmpty()) {
                Map<String, Object> cur = rows.get(0);
                for (int i = 1; i <= 12; i++) { String k = "w" + i; existing.put(k, cur.get(k)); }
            }
            existing.put("objectId", sku);
        } else if ("PROFIT_COST_MISSING".equals(rule)) {
            String sku = issue.getObjectId();
            String market = issue.getMarketplace();
            if (sku == null || sku.trim().isEmpty()) { out.put("reason", "问题缺少 SKU，无法预检"); return out; }
            String mid = marketplaceIdByPointName(market);
            List<Map<String, Object>> rows = (mid == null || mid.isEmpty())
                    ? jdbcTemplate.queryForList(
                        "SELECT p.sku, p.asin, p.marketplaceid, p.name, m.id AS material_id, m.price "
                                + "FROM db_amazon.t_product_info p LEFT JOIN db_erp.t_erp_material m "
                                + "ON m.sku = p.asin AND m.isDelete = 0 WHERE p.sku = ? LIMIT 5", sku)
                    : jdbcTemplate.queryForList(
                        "SELECT p.sku, p.asin, p.marketplaceid, p.name, m.id AS material_id, m.price "
                                + "FROM db_amazon.t_product_info p LEFT JOIN db_erp.t_erp_material m "
                                + "ON m.sku = p.asin AND m.isDelete = 0 WHERE p.sku = ? AND p.marketplaceid = ? LIMIT 5",
                        sku, mid);
            if (rows.isEmpty()) { out.put("reason", "商品主档未找到该 SKU/站点，无法预检（sku=" + sku + "）"); return out; }
            Map<String, Object> cur = rows.get(0);
            String asin = firstNonBlank(issue.getAsin(), str(cur.get("asin")));
            BigDecimal price = cur.get("price") == null ? null : toDecimal(cur.get("price"));
            existing.put("sku", sku);
            existing.put("asin", asin);
            existing.put("marketplace", market == null ? "" : market);
            existing.put("marketplaceId", str(cur.get("marketplaceid")));
            existing.put("name", str(cur.get("name")));
            existing.put("purchaseCost", price == null ? "" : price.toPlainString());
            existing.put("materialId", cur.get("material_id") == null ? "" : String.valueOf(cur.get("material_id")));
            existing.put("objectId", sku);
            if (price == null || price.signum() <= 0) missing.add("purchaseCost");
        } else if ("PRODUCT_KEY_MISSING".equals(rule)) {
            String objId = issue.getObjectId();
            Long id;
            try { id = Long.valueOf(objId); }
            catch (Exception e) { out.put("reason", "商品对象标识不是真实主键ID，无法预检（object_id=" + str(objId) + "）"); return out; }
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT id, sku, asin, marketplaceid, name FROM db_amazon.t_product_info WHERE id = ?", id);
            if (rows.isEmpty()) { out.put("reason", "商品主数据未找到该ID，禁止臆造（id=" + id + "）"); return out; }
            Map<String, Object> cur = rows.get(0);
            // ASIN / 站点：按 issue 已带值优先，否则取主档真实值（不臆造、不补造）。
            String asin = firstNonBlank(issue.getAsin(), str(cur.get("asin")));
            String market = firstNonBlank(issue.getMarketplace(), str(cur.get("marketplaceid")));
            String sku = str(cur.get("sku"));
            existing.put("asin", asin);
            existing.put("marketplaceid", market);
            existing.put("sku", sku);
            existing.put("name", str(cur.get("name")));
            existing.put("objectId", String.valueOf(id));
            if (asin.isEmpty()) missing.add("asin");
            if (market.isEmpty()) missing.add("marketplaceid");
            if (sku.isEmpty()) missing.add("sku");
        }
        out.put("existing", existing);
        out.put("missing", missing);
        return out;
    }

    private static String firstNonBlank(String... vals) {
        for (String v : vals) if (v != null && !v.trim().isEmpty()) return v.trim();
        return "";
    }

    @Override
    public Map<String, Object> repair(String issueKey, Map<String, Object> values, String operator) {
        long t0 = System.currentTimeMillis();
        String op = (operator == null || operator.trim().isEmpty()) ? "unknown" : operator.trim();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("issueKey", issueKey);

        if (issueKey == null || issueKey.trim().isEmpty()) {
            out.put("reason", "issueKey 不能为空");
            return out;
        }
        // 1) 按 issueKey 定位真实问题（前端无法伪造对象）
        DqIssue issue = issueMapper.selectOne(new LambdaQueryWrapper<DqIssue>().eq(DqIssue::getIssueKey, issueKey));
        if (issue == null) { out.put("reason", "问题不存在或已被清除"); return out; }
        String rule = issue.getRuleCode();
        Set<String> allow = FIELD_WHITELIST.get(rule);
        if (allow == null) { out.put("reason", "规则 " + rule + " 不支持首页补录"); audit(issue, "", "", "", op, "FAILED", "规则不支持补录"); return out; }

        // 2) 过滤非法字段
        Map<String, Object> clean = new LinkedHashMap<>();
        if (values != null) {
            for (Map.Entry<String, Object> e : values.entrySet()) {
                if (e.getKey() != null && allow.contains(e.getKey()) && e.getValue() != null && !String.valueOf(e.getValue()).trim().isEmpty()) {
                    clean.put(e.getKey(), e.getValue());
                }
            }
        }
        if (clean.isEmpty() && !"AD_REPORT_STALE".equals(rule)) {
            out.put("reason", "没有可补录的有效字段"); return out;
        }

        try {
            switch (rule) {
                case "SEASON_WEIGHT_RANGE", "SEASON_WEIGHT_MISSING" -> repairSeason(issue, clean, op, out);
                case "PROFIT_COST_MISSING" -> repairPurchaseCost(issue, clean, op, out);
                case "PRODUCT_KEY_MISSING" -> repairProductKey(issue, clean, op, out);
                case "STRATEGY_GOAL_MISSING" -> repairGoal(issue, clean, op, out);
                case "PRODUCT_OPEN_DATE_MISSING" -> repairOpenDate(issue, clean, op, out);
                case "AD_REPORT_STALE" -> repullAdReport(issue, clean, op, out);
                default -> { out.put("ok", false); out.put("reason", "规则 " + rule + " 未实现补录"); }
            }
        } catch (Exception ex) {
            out.put("ok", false);
            out.put("reason", "补录异常: " + String.valueOf(ex.getMessage()));
            audit(issue, "", "", "", op, "FAILED", truncate(String.valueOf(ex.getMessage()), 900));
        }
        out.put("elapsedMs", System.currentTimeMillis() - t0);
        return out;
    }

    // ===== 季节权重：写 product_seasonality_weights，复用 saveWeight 校验 =====
    private void repairSeason(DqIssue issue, Map<String, Object> v, String op, Map<String, Object> out) {
        String sku = issue.getObjectId();
        String market = issue.getMarketplace();
        if (sku == null || sku.trim().isEmpty()) { out.put("reason", "问题缺少 SKU 对象，无法补录权重"); return; }
        ProductSeasonalityWeights w = p1StrategyService.getWeight(sku, market);
        boolean isNew = (w == null);
        if (isNew) {
            w = new ProductSeasonalityWeights();
            w.setSku(sku);
            w.setMarketplaceid(market);
            w.setSellerAccountId(parseLong(issue.getSellerAccountId()));
        }
        String before = isNew ? null : weightsSnapshot(w);
        // 仅覆盖本次提交的字段，其余保留原值
        for (Map.Entry<String, Object> e : v.entrySet()) {
            Integer val = toInt(e.getValue());
            if (val == null) { out.put("ok", false); out.put("reason", "字段 " + e.getKey() + " 不是合法整数"); return; }
            switch (e.getKey()) {
                case "w1" -> w.setW1(val); case "w2" -> w.setW2(val); case "w3" -> w.setW3(val);
                case "w4" -> w.setW4(val); case "w5" -> w.setW5(val); case "w6" -> w.setW6(val);
                case "w7" -> w.setW7(val); case "w8" -> w.setW8(val); case "w9" -> w.setW9(val);
                case "w10" -> w.setW10(val); case "w11" -> w.setW11(val); case "w12" -> w.setW12(val);
                case "asin" -> w.setAsin(String.valueOf(e.getValue()));
                default -> { /* 白名单已过滤 */ }
            }
        }
        w.setSource("MANUAL");
        w.setReason("DHC 首页补录 by " + op);
        Map<String, Object> r = p1StrategyService.saveWeight(w);
        boolean ok = Boolean.TRUE.equals(r.get("ok"));
        String after = weightsSnapshot(w);
        audit(issue, "w1..w12", before, after, op, ok ? "SUCCESS" : "FAILED", "source=MANUAL");
        if (ok) {
            issueMapper.resolveIssueWithReason(issueKey(issue), op, "REPAIRED");
            out.put("ok", true); out.put("targetTable", "product_seasonality_weights");
            out.put("before", before); out.put("after", after); out.put("version", r.get("version"));
        } else {
            out.put("reason", r.get("reason"));
        }
    }

    // ===== 采购成本：写真实本地物料主档 db_erp.t_erp_material.price（按 ASIN）+ 重算利润两套口径 =====
    // 说明：结算月表缺少该 SKU+站点/月份记录时，事实层 rebuildCosts 会回退到本地物料主档价格；
    // ProfitV2 也以该主档 price 作为 FIFO 缺失时的兜底。写入一个真实源字段即可同时修复两套口径。
    private void repairPurchaseCost(DqIssue issue, Map<String, Object> v, String op, Map<String, Object> out) {
        String sku = issue.getObjectId();
        String market = issue.getMarketplace();
        if (sku == null || sku.trim().isEmpty()) { out.put("ok", false); out.put("reason", "问题缺少 SKU 对象，无法补录采购成本"); return; }
        BigDecimal cost = toDecimal(v.get("purchaseCost"));
        if (cost == null || cost.signum() <= 0) {
            out.put("ok", false); out.put("reason", "采购成本必须是大于 0 的真实数值（禁止补 0 造数）"); return;
        }
        String mid = marketplaceIdByPointName(market);
        List<Map<String, Object>> prows = (mid == null || mid.isEmpty())
                ? jdbcTemplate.queryForList(
                    "SELECT sku, asin, marketplaceid, name FROM db_amazon.t_product_info WHERE sku = ? LIMIT 5", sku)
                : jdbcTemplate.queryForList(
                    "SELECT sku, asin, marketplaceid, name FROM db_amazon.t_product_info WHERE sku = ? AND marketplaceid = ? LIMIT 5",
                    sku, mid);
        if (prows.isEmpty()) {
            out.put("ok", false); out.put("reason", "商品主档未找到该 SKU/站点，禁止盲写（sku=" + sku + "）"); return;
        }
        String asin = "";
        for (Map<String, Object> r : prows) {
            String a = firstNonBlank(str(r.get("asin")));
            if (!a.isEmpty() && !"Non-ASIN".equalsIgnoreCase(a)) { asin = a; break; }
        }
        if (asin.isEmpty()) asin = firstNonBlank(issue.getAsin());
        if (asin.isEmpty()) {
            out.put("ok", false); out.put("reason", "商品主档缺少 ASIN，无法定位本地物料主档成本"); return;
        }
        List<Map<String, Object>> mats = jdbcTemplate.queryForList(
                "SELECT id, sku, name, price FROM db_erp.t_erp_material WHERE sku = ? AND isDelete = 0 LIMIT 1", asin);
        if (mats.isEmpty()) {
            out.put("ok", false);
            out.put("reason", "本地物料主档未找到 ASIN=" + asin + " 的记录，请先在本地产品主档补建该物料后再补录成本");
            audit(issue, "price", null, cost.toPlainString(), op, "FAILED", "material_not_found;asin=" + asin);
            return;
        }
        Map<String, Object> mat = mats.get(0);
        Object matId = mat.get("id");
        String before = str(mat.get("price"));
        int n = jdbcTemplate.update(
                "UPDATE db_erp.t_erp_material SET price = ?, opttime = NOW() WHERE id = ?", cost, matId);
        if (n <= 0) {
            audit(issue, "price", before, cost.toPlainString(), op, "FAILED", "rows=0;asin=" + asin);
            out.put("ok", false); out.put("reason", "本地物料主档更新影响0行"); return;
        }
        // 1) 重算权威利润版本（不再写 -recalc 非权威版本，避免首页/利润中心版本混杂）
        String recalcErr = null;
        Map<String, Object> recalc = null;
        try {
            recalc = profitV2Service.recalculate(false, UniformProfitEngine.CALC_VERSION);
        } catch (Exception ex) {
            recalcErr = String.valueOf(ex.getMessage());
        }
        // 2) 重建利润事实层（销售利润页数据源）：补齐该 SKU 全部销售日的采购成本/头程兜底
        String factErr = null;
        Map<String, Object> factStat = null;
        try {
            factStat = profitFactService.rebuild(null, java.time.LocalDate.now().toString());
        } catch (Exception ex) {
            factErr = String.valueOf(ex.getMessage());
        }
        String extra = "asin=" + asin + ";materialId=" + matId + ";marketplace=" + str(market)
                + ";recalc=" + (recalcErr == null ? brief(recalc) : ("ERR:" + recalcErr))
                + ";factCostRows=" + (factErr == null && factStat != null ? str(factStat.get("costRows")) : ("ERR:" + factErr));
        if (recalcErr != null || factErr != null) {
            audit(issue, "price", before, cost.toPlainString(), op, "FAILED", truncate(extra, 900));
            out.put("ok", false);
            out.put("reason", "采购成本已写入源表，但利润重算失败，问题保持未闭环: recalc=" + recalcErr + ", fact=" + factErr);
            return;
        }
        audit(issue, "price", before, cost.toPlainString(), op, "SUCCESS", truncate(extra, 900));
        issueMapper.resolveIssueWithReason(issueKey(issue), op, "REPAIRED");
        out.put("ok", true);
        out.put("targetTable", "db_erp.t_erp_material.price");
        out.put("before", before); out.put("after", cost.toPlainString());
        out.put("updatedRows", n);
        out.put("recalc", brief(recalc));
        out.put("factRebuild", "costRows=" + str(factStat.get("costRows")) + ",metrics=" + str(factStat.get("metrics")));
    }

    private String marketplaceIdByPointName(String pointName) {
        if (pointName == null || pointName.trim().isEmpty()) return null;
        try {
            List<String> ids = jdbcTemplate.queryForList(
                    "SELECT marketplaceId FROM db_amazon.t_marketplace WHERE point_name = ? LIMIT 1",
                    String.class, pointName.trim());
            return ids.isEmpty() ? null : ids.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    // ===== 商品主数据：按真实主键 id 更新 sku/asin/marketplaceid =====
    private void repairProductKey(DqIssue issue, Map<String, Object> v, String op, Map<String, Object> out) {
        String objId = issue.getObjectId();
        Long id;
        try { id = Long.valueOf(objId); }
        catch (Exception e) { out.put("reason", "商品对象标识不是真实主键ID，禁止补录（object_id=" + str(objId) + "）"); return; }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, sku, asin, marketplaceid FROM db_amazon.t_product_info WHERE id = ?", id);
        if (rows.isEmpty()) { out.put("reason", "商品主数据未找到该ID，禁止盲写"); return; }
        Map<String, Object> cur = rows.get(0);
        StringBuilder set = new StringBuilder();
        List<Object> args = new ArrayList<>();
        StringBuilder beforeB = new StringBuilder();
        for (Map.Entry<String, Object> e : v.entrySet()) {
            String col = e.getKey(); // 白名单已是真实列名
            if (set.length() > 0) set.append(", ");
            set.append(col).append(" = ?");
            args.add(String.valueOf(e.getValue()));
            if (beforeB.length() > 0) beforeB.append(",");
            beforeB.append(col).append("=").append(str(cur.get(col)));
        }
        args.add(id);
        String before = beforeB.toString();
        int n = jdbcTemplate.update("UPDATE db_amazon.t_product_info SET " + set + " WHERE id = ?", args.toArray());
        audit(issue, String.join(",", v.keySet()), before, String.valueOf(v), op, n > 0 ? "SUCCESS" : "FAILED", "byId=" + id);
        if (n > 0) {
            issueMapper.resolveIssueWithReason(issueKey(issue), op, "REPAIRED");
            out.put("ok", true); out.put("targetTable", "t_product_info");
            out.put("before", before); out.put("after", String.valueOf(v)); out.put("updatedRows", n);
        } else {
            out.put("reason", "商品主数据更新影响0行");
        }
    }

    // ===== 广告报表过期：通过 Feign 触发既有重新拉起端点 =====
    private void repullAdReport(DqIssue issue, Map<String, Object> v, String op, Map<String, Object> out) {
        String authid = v.get("authid") == null ? null : String.valueOf(v.get("authid"));
        String start = v.get("start") == null ? null : String.valueOf(v.get("start"));
        String end = v.get("end") == null ? null : String.valueOf(v.get("end"));
        if (authid == null || authid.trim().isEmpty()) {
            out.put("reason", "重新拉取广告报表需要 authid（广告授权ID）"); return;
        }
        try {
            Result<?> r = amazonAdvFeignClient.requestReportByDate(authid, start, end);
            boolean ok = Result.isSuccess(r);
            audit(issue, "report", null, "authid=" + authid + ",start=" + start + ",end=" + end, op,
                    ok ? "SUCCESS" : "FAILED", "feign=advschedule/requestReportByDate");
            if (ok) {
                issueMapper.resolveIssueWithReason(issueKey(issue), op, "REPAIRED");
                out.put("ok", true); out.put("mode", "REPULL");
                out.put("note", "已触发广告报表重新拉取；数据入库为异步，请稍后复检");
            } else {
                out.put("reason", "广告服务返回失败: " + (r == null ? "null" : r.getMsg()));
            }
        } catch (Exception ex) {
            out.put("reason", "调用广告服务失败: " + String.valueOf(ex.getMessage()));
            audit(issue, "report", null, "", op, "FAILED", truncate(String.valueOf(ex.getMessage()), 900));
        }
    }

    // ===== 经营目标：写 product_strategy_profile.goal（枚举 GROWTH/PROFIT/CLEARANCE/HOLD）=====
    private void repairGoal(DqIssue issue, Map<String, Object> v, String op, Map<String, Object> out) {
        String sku = issue.getObjectId();
        String market = issue.getMarketplace();
        if (sku == null || sku.trim().isEmpty()) { out.put("reason", "问题缺少 SKU，无法补录经营目标"); return; }
        String goal = v.get("goal") == null ? "" : String.valueOf(v.get("goal")).trim().toUpperCase();
        if (!GOAL_ENUM.contains(goal)) {
            out.put("ok", false);
            out.put("reason", "经营目标必须是 GROWTH/PROFIT/CLEARANCE/HOLD 之一");
            return;
        }
        String mk = market == null ? "" : market.trim();
        // 按真实 sku + marketplaceid 定位主档（唯一键 uk_sku_market）；不存在则按真实对象新建，不臆造其它字段。
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, goal FROM db_amazon.product_strategy_profile WHERE sku = ? AND marketplaceid = ? LIMIT 1", sku, mk);
        String before = rows.isEmpty() ? null : str(rows.get(0).get("goal"));
        int n;
        if (rows.isEmpty()) {
            n = jdbcTemplate.update(
                    "INSERT INTO db_amazon.product_strategy_profile (sku, asin, marketplaceid, goal, operator, notes, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, NULL, ?, NOW(), NOW())",
                    sku, str(issue.getAsin()), mk, goal, "DHC 首页补录 by " + op);
        } else {
            n = jdbcTemplate.update(
                    "UPDATE db_amazon.product_strategy_profile SET goal = ?, updated_at = NOW() WHERE id = ?",
                    goal, rows.get(0).get("id"));
        }
        if (n <= 0) { audit(issue, "goal", before, goal, op, "FAILED", "rows=0"); out.put("reason", "经营目标主档写入影响0行"); return; }
        audit(issue, "goal", before, goal, op, "SUCCESS", "sku=" + sku + ";market=" + mk);
        issueMapper.resolveIssueWithReason(issueKey(issue), op, "REPAIRED");
        out.put("ok", true); out.put("targetTable", "product_strategy_profile.goal");
        out.put("before", before); out.put("after", goal); out.put("updatedRows", n);
    }

    // ===== 上架日期：写 t_product_info.openDate（日期格式 yyyy-MM-dd）=====
    private void repairOpenDate(DqIssue issue, Map<String, Object> v, String op, Map<String, Object> out) {
        String sku = issue.getObjectId();
        String market = issue.getMarketplace();
        if (sku == null || sku.trim().isEmpty()) { out.put("reason", "问题缺少 SKU，无法补录上架日期"); return; }
        String openDate = v.get("openDate") == null ? "" : String.valueOf(v.get("openDate")).trim();
        if (!openDate.matches("\\d{4}-\\d{2}-\\d{2}")) {
            out.put("ok", false); out.put("reason", "上架日期格式须为 yyyy-MM-dd"); return;
        }
        String mk = market == null ? "" : market.trim();
        // 精确按 sku + marketplaceid 定位真实商品记录，禁止按标题/对象拼接盲写。
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, openDate FROM db_amazon.t_product_info WHERE sku = ? AND marketplaceid = ? LIMIT 5", sku, mk);
        if (rows.isEmpty()) { out.put("reason", "商品主档未找到该 SKU/站点，禁止盲写（sku=" + sku + "）"); return; }
        Object id = rows.get(0).get("id");
        String before = str(rows.get(0).get("openDate"));
        int n = jdbcTemplate.update(
                "UPDATE db_amazon.t_product_info SET openDate = ?, refreshtime = NOW() WHERE id = ?", openDate, id);
        if (n <= 0) { audit(issue, "openDate", before, openDate, op, "FAILED", "rows=0"); out.put("reason", "上架日期写入影响0行"); return; }
        audit(issue, "openDate", before, openDate, op, "SUCCESS", "sku=" + sku + ";market=" + mk + ";id=" + id);
        issueMapper.resolveIssueWithReason(issueKey(issue), op, "REPAIRED");
        out.put("ok", true); out.put("targetTable", "t_product_info.openDate");
        out.put("before", before); out.put("after", openDate); out.put("updatedRows", n);
    }

    // ===== 审计留痕 =====
    private void audit(DqIssue issue, String fields, String before, String after, String op, String result, String extra) {
        try {
            jdbcTemplate.update(
                "INSERT INTO db_amazon.t_dq_repair_log (issue_key, rule_code, target_table, target_field, object_type, object_id, marketplace, before_value, after_value, extra, operator, result, error_message, created_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,NOW())",
                issue.getIssueKey(), issue.getRuleCode(), targetTable(issue.getRuleCode()), truncate(fields, 128),
                issue.getObjectType(), issue.getObjectId(), issue.getMarketplace(),
                truncate(before, 1000), truncate(after, 1000), truncate(extra, 1000),
                op, result, "SUCCESS".equals(result) ? null : truncate(after, 1000));
        } catch (Exception ignore) {
            // 审计失败不阻断业务补录，但正常情况下表已由 migration 015 建立
        }
    }

    private static String targetTable(String rule) {
        if (rule == null) return "";
        return switch (rule) {
            case "SEASON_WEIGHT_RANGE", "SEASON_WEIGHT_MISSING" -> "product_seasonality_weights";
            case "PROFIT_COST_MISSING" -> "db_erp.t_erp_material.price";
            case "PRODUCT_KEY_MISSING", "PRODUCT_OPEN_DATE_MISSING" -> "t_product_info";
            case "STRATEGY_GOAL_MISSING" -> "product_strategy_profile.goal";
            case "AD_REPORT_STALE" -> "adv-report-repull";
            default -> "";
        };
    }

    private static String issueKey(DqIssue i) { return i.getIssueKey(); }
    private static String weightsSnapshot(ProductSeasonalityWeights w) {
        return "w1=" + w.getW1() + ",w2=" + w.getW2() + ",w3=" + w.getW3() + ",w4=" + w.getW4()
                + ",w5=" + w.getW5() + ",w6=" + w.getW6() + ",w7=" + w.getW7() + ",w8=" + w.getW8()
                + ",w9=" + w.getW9() + ",w10=" + w.getW10() + ",w11=" + w.getW11() + ",w12=" + w.getW12();
    }
    private static Object[] prepend(Object first, List<Object> rest) {
        Object[] a = new Object[rest.size() + 1];
        a[0] = first;
        for (int i = 0; i < rest.size(); i++) a[i + 1] = rest.get(i);
        return a;
    }
    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }
    private static String truncate(String s, int max) { return s == null ? null : (s.length() > max ? s.substring(0, max) : s); }
    private static Long parseLong(Object o) { try { return Long.valueOf(String.valueOf(o)); } catch (Exception e) { return null; } }
    private static Integer toInt(Object o) {
        if (o instanceof Number) return ((Number) o).intValue();
        try { return Integer.valueOf(String.valueOf(o).trim()); } catch (Exception e) { return null; }
    }
    private static BigDecimal toDecimal(Object o) {
        if (o instanceof BigDecimal) return (BigDecimal) o;
        if (o instanceof Number) return BigDecimal.valueOf(((Number) o).doubleValue());
        try { return new BigDecimal(String.valueOf(o).trim()); } catch (Exception e) { return null; }
    }
    private static String brief(Map<String, Object> m) {
        if (m == null) return "";
        return "written=" + str(m.get("written")) + ",scanned=" + str(m.get("scanned"));
    }
}
