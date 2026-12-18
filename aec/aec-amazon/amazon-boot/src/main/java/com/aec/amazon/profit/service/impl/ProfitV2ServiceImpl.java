package com.aec.amazon.profit.service.impl;

import com.aec.amazon.finances.pojo.entity.AmzSettlementSummarySkuMonth;
import com.aec.amazon.finances.service.IAmzSettlementSummarySkuMonthService;
import com.aec.amazon.profit.engine.AggregateMarginEngine;
import com.aec.amazon.profit.engine.ProfitEngineResult;
import com.aec.amazon.profit.engine.UniformProfitEngine;
import com.aec.amazon.profit.mapper.ProfitResultV2Mapper;
import com.aec.amazon.profit.pojo.entity.ProfitResultV2;
import com.aec.amazon.profit.service.IProfitV2Service;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 统一利润引擎 v2 服务实现（P0）。
 *
 * <p>重算流程：读源表 t_amz_settlement_summary_sku_month 原始字段 → 映射为 ProfitEngineResult
 * （费用取绝对值、缺失保持 null、收入侧按原始符号）→ 调用唯一引擎 {@link UniformProfitEngine}
 * 计算毛利润/毛利率/完整率 → 幂等写入 t_profit_result_v2。</p>
 *
 * <p>引擎是唯一口径：本类不自己实现公式，只做"源字段→引擎输入→引擎输出→实体"的搬运与映射。</p>
 */
@Service("profitV2Service")
@RequiredArgsConstructor
@Slf4j
public class ProfitV2ServiceImpl extends ServiceImpl<ProfitResultV2Mapper, ProfitResultV2> implements IProfitV2Service {

    @Resource
    private UniformProfitEngine uniformProfitEngine;

    @Resource
    private AggregateMarginEngine aggregateMarginEngine;

    @Resource
    private IAmzSettlementSummarySkuMonthService settlementService;

    @Resource
    private JdbcTemplate jdbcTemplate;

    /** 权威毛利版本（D1 needsdata 口径）；前端/聚合默认按此版本读取 */
    private static final String AUTHORITATIVE_VERSION = "v2.0.0-p0-needsdata";

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    /**
     * 已被判定为虚假的历史口径集合：缺采购成本/广告费/头程/财务费用时按 0 计入，产出 42%~64% 假毛利。
     *
     * <p>2026-12-12 终极上线核查新增 recalc：生产实测 279 行 recalc 中采购成本/头程/财务费用全为 NULL、
     * missing_items 明确标注 4 项缺失，却仍有 241 行产出毛利（采样 64.11%），系独立复算证实的虚假 ACTUAL 利润，
     * 与 backfill 同质。needsdata 版本已覆盖同样 279 个 SKU 且全部正确返回 NULL（NEEDS_DATA），故两版均不采信。
     * 显式指定版本时仍尊重调用方（供溯源/对比），仅在默认查询时排除。</p>
     */
    private static final java.util.Set<String> UNTRUSTED_CALC_VERSIONS = java.util.Collections.unmodifiableSet(
            new java.util.HashSet<>(java.util.Arrays.asList(
                    "v2.0.0-p0-backfill",
                    "v2.0.0-p0-recalc")));

    @Override
    public List<ProfitResultV2> query(String sku, String marketplace, String periodStart, String periodEnd,
                                      String calcVersion, Integer limit) {
        LambdaQueryWrapper<ProfitResultV2> qw = new LambdaQueryWrapper<>();
        qw.eq(sku != null && !sku.isEmpty(), ProfitResultV2::getSku, sku);
        qw.eq(marketplace != null && !marketplace.isEmpty(), ProfitResultV2::getMarketplace, marketplace);
        qw.ge(periodStart != null && !periodStart.isEmpty(), ProfitResultV2::getPeriod, periodStart);
        qw.le(periodEnd != null && !periodEnd.isEmpty(), ProfitResultV2::getPeriod, periodEnd);
        // 【P0-1】显式指定版本时尊重调用方（含显式查看假版本做溯源对比）；
        // 未指定时默认排除全部已判定虚假的版本（backfill + recalc，缺成本按0算的假毛利）。
        if (calcVersion != null && !calcVersion.isEmpty()) {
            qw.eq(ProfitResultV2::getCalcVersion, calcVersion);
        } else {
            for (String untrusted : UNTRUSTED_CALC_VERSIONS) {
                qw.ne(ProfitResultV2::getCalcVersion, untrusted);
            }
        }
        qw.orderByDesc(ProfitResultV2::getPeriod);
        qw.orderByDesc(ProfitResultV2::getCalcVersion);
        if (limit != null && limit > 0) {
            qw.last("LIMIT " + limit);
        }
        return this.list(qw);
    }

    @Override
    public Map<String, Object> recalculate(boolean dryRun, String calcVersion) {
        long t0 = System.currentTimeMillis();
        String version = (calcVersion == null || calcVersion.isEmpty())
                ? UniformProfitEngine.CALC_VERSION + "-recalc" : calcVersion;

        List<AmzSettlementSummarySkuMonth> src = settlementService.list();
        int scanned = src.size();
        int written = 0;
        int dashMargin = 0;
        int incomplete = 0;

        // 本地产品成本映射：seller sku → t_product_info.asin → db_erp.t_erp_material.price（真实主档，非补造）。
        // 系统既有范式（ProductInOptMapper：m.sku = i.asin）：ERP 本地产品主档 sku 实为 ASIN。
        // 一次性批量加载避免逐行查库；匹配不到保持空，绝不以 0 填充。
        Map<String, BigDecimal> localCostBySku = loadLocalProductCost();
        // 头程运费兜底映射：seller sku → 本地产品计费重(max(实重,体积重)) × 海运运费单价(元/kg)。
        // 仅在月表 local_shipment_item_fee 为空/0 时使用；无本地尺寸重量或单价 → 不放入映射（保持 null）。
        Map<String, BigDecimal> localInboundCostBySku = loadLocalInboundCost();
        // 本地主档成本(CNY) → 站点结算币种汇率（与 ProfitFactService 同口径：t_exchangerate.price/100 = 1 外币兑 CNY）
        Map<String, BigDecimal> fxRateByCurrency = loadFxRates();

        SimpleDateFormat ymd = new SimpleDateFormat("yyyy-MM-dd");

        for (AmzSettlementSummarySkuMonth s : src) {
            if (s.getSku() == null || s.getSku().isEmpty()) {
                continue;
            }
            // 【amzn.gr 永久规则】希腊站残留虚拟物流 SKU 一律不参与重算、不写回利润表。
            // 源头过滤，杜绝历史残留借重算再次污染 t_profit_result_v2 并被 DQ 扫成成本问题。
            String skuRaw = s.getSku();
            if (skuRaw.trim().toLowerCase().startsWith("amzn.gr.")) {
                continue;
            }

            // ---- 1) 源字段 -> 引擎输入（唯一口径映射）----
            ProfitEngineResult r = new ProfitEngineResult();
            r.setScopeType("SKU");
            r.setSku(s.getSku());
            r.setAsin(s.getAsin());
            r.setParentAsin(s.getParentasin());
            r.setGroupId(parseLong(s.getGroupid()));
            r.setMarketplace(s.getMarketplaceName());
            r.setCurrency(s.getCurrency());
            r.setPeriod(s.getPostedDate() == null ? null : ymd.format(s.getPostedDate()));

            // 收入项（原始符号，含负数调整），null 按 0（收入侧已确认完整）
            r.setSalesIncome(nz(s.getPrincipal()));
            r.setSalesAdjust(sum(s.getShipping(), s.getPromotion(), s.getShareCouponRedemptionFee()));
            r.setOtherIncome(sum(s.getShareReimbursementFee(), s.getRptReimbursementsFee()));

            // 扣减项：取绝对值作为正数金额；未采集(null 或源表全 0)保持 null，交引擎标注缺失
            r.setPlatformFee(absOrNull(s.getCommission()));
            r.setRefundFee(absOrNull(s.getRefund()));
            r.setAdFee(adFee(s));                       // 分摊口径优先，报告口径兜底，皆无 -> null
            r.setStorageFee(storageFee(s));             // fbafee + 仓储（仓储源表全 0）
            // 采购成本口径：优先 FIFO 源表（人工补录写入 local_fifo_cost）；
            // FIFO 空时打通匹配链路——按 seller sku 经 t_product_info.asin 关联本地产品主档 price（真实成本）；
            // 两者皆无保持 null（缺失不补零、不臆造）。
            BigDecimal fifoCost = nonZeroOrNull(s.getLocalFifoCost());
            // 本地主档/兜底均为 CNY，需按站点币种折算后与结算收入同币种（与事实层 ProfitFactService 一致）；
            // 汇率缺失保持 null（不臆造汇率），结算表 FIFO 已是站点币种无需折算。
            BigDecimal fxRate = s.getCurrency() == null ? null : fxRateByCurrency.get(s.getCurrency());
            BigDecimal localCost = fifoCost != null ? null
                    : convertCnyToSite(localCostBySku.get(s.getSku()), fxRate);
            r.setPurchaseCost(fifoCost != null ? fifoCost : localCost);
            // 头程物流费用：真实货件头程(local_shipment_item_fee)>0 优先；
            // 否则按本地产品计费重 × 海运运费单价兜底；两者皆无 -> null（引擎判 NEEDS_DATA，工作台报"本地数据缺失"）。
            BigDecimal realInbound = nonZeroOrNull(s.getLocalShipmentItemFee());
            BigDecimal inboundCost = realInbound != null ? realInbound.abs()
                    : convertCnyToSite(localInboundCostBySku.get(s.getSku()), fxRate);
            r.setInboundCost(inboundCost);
            // 财务费用(自定义费用)：fin_sum_fee 由结算月汇总按自定义费用公式生成，未配置/无自定义费用时明确落 0（已确认无此项），
            // 不是缺失；按确认值 0 参与毛利计算，避免所有行永远卡在"财务费用缺失"无法产出毛利。
            r.setCustomFee(absConfirmedZero(s.getFinSumFee()));

            r.setRawDataVersion("src=t_amz_settlement_summary_sku_month");
            String inboundSrc = realInbound != null ? "|inbound=real_shipment"
                    : (inboundCost != null ? "|inbound=weight_fallback" : "|inbound=none");
            r.setCostVersion((fifoCost != null ? "fifo=local_fifo_cost"
                    : (localCost != null ? "local_product_price=asin-matched" : "fifo=v0(no-history-in-source)")) + inboundSrc);
            r.setCalcScope("A4.recalculate");

            // ---- 2) 调用唯一引擎（毛利润+毛利率同源，缺失不补零）----
            uniformProfitEngine.calculate(r);

            // ---- 3) 引擎输出 -> 实体 ----
            ProfitResultV2 v2 = toEntity(r, s, version);
            if (v2.getGrossMargin() == null) {
                dashMargin++;
            }
            if (v2.getDataCompleteness() == null
                    || v2.getDataCompleteness().compareTo(new BigDecimal("100")) < 0) {
                incomplete++;
            }

            // ---- 4) 幂等写入（dryRun 跳过）----
            if (!dryRun) {
                baseMapper.upsert(v2);
                written++;
            }
        }

        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("dryRun", dryRun);
        stat.put("calcVersion", version);
        stat.put("scanned", scanned);
        stat.put("written", written);
        stat.put("dashMargin", dashMargin);
        stat.put("incomplete", incomplete);
        stat.put("elapsedMs", System.currentTimeMillis() - t0);
        return stat;
    }

    @Override
    public List<Map<String, Object>> aggregateMargin(String calcVersion) {
        String version = (calcVersion == null || calcVersion.isEmpty())
                ? AUTHORITATIVE_VERSION : calcVersion;
        // 只读查询权威版本的全部结果（数据量 279，无性能风险）
        LambdaQueryWrapper<ProfitResultV2> qw = new LambdaQueryWrapper<>();
        qw.eq(ProfitResultV2::getCalcVersion, version);
        List<ProfitResultV2> rows = this.list(qw);

        List<AggregateMarginEngine.Row> engineRows = new ArrayList<>();
        for (ProfitResultV2 v : rows) {
            // 双层保险：SQL 已按版本过滤，这里再校验一次（防止 query 层未支持版本参数时混入旧版本）
            if (v.getCalcVersion() == null || !version.equals(v.getCalcVersion())) {
                continue;
            }
            engineRows.add(new AggregateMarginEngine.Row(
                    v.getMarketplace(), v.getCurrency(), v.getGrossProfit(), v.getSalesIncome()));
        }
        List<AggregateMarginEngine.Result> aggregated = aggregateMarginEngine.aggregate(engineRows);

        List<Map<String, Object>> out = new ArrayList<>();
        for (AggregateMarginEngine.Result r : aggregated) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("marketplace", r.getMarketplace());
            m.put("currency", r.getCurrency());
            m.put("sumProfit", r.getSumProfit());
            m.put("sumIncome", r.getSumIncome());
            m.put("aggregateMargin", r.getAggregateMargin()); // null = 无有效数据（NEEDS_DATA）
            m.put("validRows", r.getValidRows());
            m.put("needsDataRows", r.getNeedsDataRows());
            m.put("totalRows", r.getTotalRows());
            m.put("coverage", r.getCoverage());
            out.add(m);
        }
        return out;
    }

    // ==================== 映射辅助 ====================

    /**
     * 批量加载本地产品成本映射：seller sku → 真实采购成本。
     * 链路：t_product_info(sku=seller sku).asin → db_erp.t_erp_material(sku=asin).price。
     * 排除 Non-ASIN 占位符与已删除/非正价格；同 sku 多站点取 MIN(price) 兜底。
     * 仅作为 FIFO 缺失时的真实成本来源，匹配不到返回空，绝不补 0。
     */
    private Map<String, BigDecimal> loadLocalProductCost() {
        Map<String, BigDecimal> out = new HashMap<>();
        try {
            String sql = "SELECT p.sku AS seller_sku, MIN(m.price) AS cost "
                    + "FROM db_amazon.t_product_info p "
                    + "JOIN db_erp.t_erp_material m ON m.sku = p.asin AND m.isDelete = 0 "
                    + "WHERE p.sku IS NOT NULL AND p.sku <> '' "
                    + "AND p.asin IS NOT NULL AND p.asin <> '' AND p.asin <> 'Non-ASIN' "
                    + "AND m.price IS NOT NULL AND m.price > 0 "
                    + "GROUP BY p.sku";
            for (Map<String, Object> row : jdbcTemplate.queryForList(sql)) {
                Object sku = row.get("seller_sku");
                Object cost = row.get("cost");
                if (sku == null || cost == null) continue;
                BigDecimal c = (cost instanceof BigDecimal)
                        ? (BigDecimal) cost : new BigDecimal(String.valueOf(cost));
                if (c.signum() > 0) out.put(String.valueOf(sku), c);
            }
        } catch (Exception e) {
            // 本地主档不可达不应中断利润重算；退化为无本地成本（保持 null，不臆造）
            log.warn("[profit-v2] 加载本地产品成本映射失败，本次重算不做本地成本兜底: {}", e.toString());
        }

        // B0 开头的 ASIN 型 SKU：结算源表部分行的 sku 本身就是 ASIN（asin 字段为 Non-ASIN），
        // 这类行在 t_product_info 中无 seller-sku 记录，走不通上面的主档链路。
        // 本地产品主档 t_erp_material.sku 实为 ASIN，故直接按 sku(=ASIN) 匹配 price。
        // putIfAbsent 保证 seller-sku 链路优先，仅其未命中时补入，不改变既有口径；匹配不到仍保持 null。
        try {
            String asinSql = "SELECT sku AS asin_sku, MIN(price) AS cost "
                    + "FROM db_erp.t_erp_material "
                    + "WHERE sku LIKE 'B0%' AND isDelete = 0 "
                    + "AND price IS NOT NULL AND price > 0 "
                    + "GROUP BY sku";
            for (Map<String, Object> row : jdbcTemplate.queryForList(asinSql)) {
                Object sku = row.get("asin_sku");
                Object cost = row.get("cost");
                if (sku == null || cost == null) continue;
                BigDecimal c = (cost instanceof BigDecimal)
                        ? (BigDecimal) cost : new BigDecimal(String.valueOf(cost));
                if (c.signum() > 0) out.putIfAbsent(String.valueOf(sku), c);
            }
        } catch (Exception e) {
            log.warn("[profit-v2] 加载 ASIN 型本地成本映射失败，跳过该兜底: {}", e.toString());
        }

        // FNSKU 型 SKU：结算源表部分行的 sku 存的是 FNSKU（X00 开头），主档 t_product_info.fnsku=FNSKU，
        // 其真实 sku/asin 才是本地产品锚点。链路：fnsku → t_product_info.asin → t_erp_material(price)。
        // 只用有效 asin 关联，不依赖主档里可能被 amzn.gr 污染的 sku 字段；putIfAbsent 保证既有链路优先。
        try {
            String fnskuSql = "SELECT pi.fnsku AS fnsku_key, MIN(m.price) AS cost "
                    + "FROM db_amazon.t_product_info pi "
                    + "JOIN db_erp.t_erp_material m ON m.sku = pi.asin AND m.isDelete = 0 "
                    + "WHERE pi.fnsku IS NOT NULL AND pi.fnsku <> '' "
                    + "AND pi.asin IS NOT NULL AND pi.asin <> '' AND pi.asin <> 'Non-ASIN' "
                    + "AND m.price IS NOT NULL AND m.price > 0 "
                    + "GROUP BY pi.fnsku";
            for (Map<String, Object> row : jdbcTemplate.queryForList(fnskuSql)) {
                Object fnsku = row.get("fnsku_key");
                Object cost = row.get("cost");
                if (fnsku == null || cost == null) continue;
                BigDecimal c = (cost instanceof BigDecimal)
                        ? (BigDecimal) cost : new BigDecimal(String.valueOf(cost));
                if (c.signum() > 0) out.putIfAbsent(String.valueOf(fnsku), c);
            }
        } catch (Exception e) {
            log.warn("[profit-v2] 加载 FNSKU 型本地成本映射失败，跳过该兜底: {}", e.toString());
        }
        return out;
    }

    /**
     * 加载本地产品头程运费兜底映射：key = seller sku / ASIN / FNSKU，value = 计费重 × 海运运费单价。
     *
     * <p>计费重 = max(实重 kg, 体积重 kg)，体积重 = 长×宽×高(cm) / 5000（电商货代通用弃重口径，
     * 与 InputDimensions.DIM_BASE=5000 一致）。海运运费单价取 t_erp_material.sea_freight（元/kg，默认 12）。
     * 尺寸重量取物料 pkgdimensions（包装尺寸，货代按外箱计费口径）→ db_erp.t_dimensions。任一必需值缺失（无尺寸/无重量/无单价）则不放入映射，
     * 交由利润引擎判 NEEDS_DATA，工作台按"本地数据缺失"提示，绝不臆造按 0 计。</p>
     */
    private Map<String, BigDecimal> loadLocalInboundCost() {
        Map<String, BigDecimal> out = new HashMap<>();
        // 计费重 = GREATEST(实重, 体积重)；体积重 = L*W*H/5000；运费 = 计费重 * sea_freight
        // 三条 key 链路与 loadLocalProductCost 一致：seller-sku→asin、ASIN型sku、FNSKU→asin。
        String chargeExpr = "GREATEST(d.weight, ROUND(d.length * d.width * d.height / 5000, 4)) * m.sea_freight";
        // 用包装尺寸 pkgdimensions（带包装体积，符合货代按外箱计费口径）；
        // 同步链路 copyDimsForProduct 亦写入 pkgdimensions，生产该字段有真实数据，itemdimensions 多为 NULL。
        String dimJoin = " JOIN db_erp.t_dimensions d ON d.id = m.pkgdimensions ";
        String dimWhere = " AND d.weight IS NOT NULL AND d.weight > 0 "
                + "AND d.length IS NOT NULL AND d.length > 0 "
                + "AND d.width IS NOT NULL AND d.width > 0 "
                + "AND d.height IS NOT NULL AND d.height > 0 "
                + "AND m.sea_freight IS NOT NULL AND m.sea_freight > 0 ";

        // 链路1：seller sku → t_product_info.asin → t_erp_material → t_dimensions
        try {
            String sql = "SELECT p.sku AS k, MIN(" + chargeExpr + ") AS inbound "
                    + "FROM db_amazon.t_product_info p "
                    + "JOIN db_erp.t_erp_material m ON m.sku = p.asin AND m.isDelete = 0 "
                    + dimJoin
                    + "WHERE p.sku IS NOT NULL AND p.sku <> '' "
                    + "AND p.asin IS NOT NULL AND p.asin <> '' AND p.asin <> 'Non-ASIN' "
                    + dimWhere
                    + "GROUP BY p.sku";
            putInboundMap(out, sql, "k", "inbound", false);
        } catch (Exception e) {
            log.warn("[profit-v2] 加载头程兜底(seller-sku链路)失败: {}", e.toString());
        }
        // 链路2：ASIN 型 sku（sku 本身以 B0 开头）
        try {
            String sql = "SELECT m.sku AS k, MIN(" + chargeExpr + ") AS inbound "
                    + "FROM db_erp.t_erp_material m " + dimJoin
                    + "WHERE m.sku LIKE 'B0%' AND m.isDelete = 0 " + dimWhere
                    + "GROUP BY m.sku";
            putInboundMap(out, sql, "k", "inbound", true);
        } catch (Exception e) {
            log.warn("[profit-v2] 加载头程兜底(ASIN链路)失败: {}", e.toString());
        }
        // 链路3：FNSKU 型 sku → t_product_info.asin → t_erp_material → t_dimensions
        try {
            String sql = "SELECT pi.fnsku AS k, MIN(" + chargeExpr + ") AS inbound "
                    + "FROM db_amazon.t_product_info pi "
                    + "JOIN db_erp.t_erp_material m ON m.sku = pi.asin AND m.isDelete = 0 "
                    + dimJoin
                    + "WHERE pi.fnsku IS NOT NULL AND pi.fnsku <> '' "
                    + "AND pi.asin IS NOT NULL AND pi.asin <> '' AND pi.asin <> 'Non-ASIN' "
                    + dimWhere
                    + "GROUP BY pi.fnsku";
            putInboundMap(out, sql, "k", "inbound", true);
        } catch (Exception e) {
            log.warn("[profit-v2] 加载头程兜底(FNSKU链路)失败: {}", e.toString());
        }
        return out;
    }

    /**
     * 加载汇率映射：currency → 1 单位外币兑 CNY（t_exchangerate.price / 100）。
     * 与 ProfitFactService 成本折算同口径；查询失败退化为空（本地成本折算不出则保持 null，不以 1:1 乱算）。
     */
    private Map<String, BigDecimal> loadFxRates() {
        Map<String, BigDecimal> out = new HashMap<>();
        try {
            String sql = "SELECT name, price FROM db_amazon.t_exchangerate WHERE name IS NOT NULL AND price IS NOT NULL AND price > 0";
            for (Map<String, Object> row : jdbcTemplate.queryForList(sql)) {
                Object name = row.get("name");
                Object price = row.get("price");
                if (name == null || price == null) continue;
                BigDecimal p = (price instanceof BigDecimal) ? (BigDecimal) price : new BigDecimal(String.valueOf(price));
                if (p.signum() > 0) {
                    out.put(String.valueOf(name), p.divide(new BigDecimal("100"), 8, RoundingMode.HALF_UP));
                }
            }
        } catch (Exception e) {
            log.warn("[profit-v2] 加载汇率映射失败，本地成本兜底本次不做币种折算: {}", e.toString());
        }
        return out;
    }

    /** CNY 金额按站点币种汇率折算；金额或汇率缺失返回 null（不补零、不猜测汇率） */
    private BigDecimal convertCnyToSite(BigDecimal cny, BigDecimal fxRate) {
        if (cny == null || fxRate == null || fxRate.signum() <= 0) return null;
        return cny.divide(fxRate, 6, RoundingMode.HALF_UP);
    }

    /** 已确认落库的金额取绝对值（null 视为无该费用 = 0，用于结算月汇总明确落 0 的财务费用） */
    private BigDecimal absConfirmedZero(BigDecimal v) {
        return v == null ? ZERO : v.abs();
    }

    /** 执行头程兜底查询并写入映射；putIfAbsent=仅当 key 未命中时补入，保证链路优先级。 */
    private void putInboundMap(Map<String, BigDecimal> out, String sql, String keyCol, String valCol, boolean putIfAbsent) {
        for (Map<String, Object> row : jdbcTemplate.queryForList(sql)) {
            Object key = row.get(keyCol);
            Object val = row.get(valCol);
            if (key == null || val == null) continue;
            BigDecimal c = (val instanceof BigDecimal) ? (BigDecimal) val : new BigDecimal(String.valueOf(val));
            if (c.signum() <= 0) continue;
            if (putIfAbsent) out.putIfAbsent(String.valueOf(key), c);
            else out.put(String.valueOf(key), c);
        }
    }

    private ProfitResultV2 toEntity(ProfitEngineResult r, AmzSettlementSummarySkuMonth s, String version) {
        ProfitResultV2 v = new ProfitResultV2();
        v.setScopeType(r.getScopeType());
        v.setSku(r.getSku());
        v.setAsin(r.getAsin());
        v.setParentasin(r.getParentAsin());
        v.setGroupid(r.getGroupId());
        v.setMarketplace(r.getMarketplace());
        v.setCurrency(r.getCurrency());
        v.setPeriod(s.getPostedDate());
        v.setSalesIncome(r.getSalesIncome());
        v.setSalesAdjust(r.getSalesAdjust());
        v.setOtherIncome(r.getOtherIncome());
        v.setPlatformFee(r.getPlatformFee());
        v.setRefundFee(r.getRefundFee());
        v.setAdFee(r.getAdFee());
        v.setStorageFee(r.getStorageFee());
        v.setPurchaseCost(r.getPurchaseCost());
        v.setInboundCost(r.getInboundCost());
        v.setCustomFee(r.getCustomFee());
        v.setGrossProfit(r.getGrossProfit());
        v.setGrossMargin(r.getGrossMargin());
        v.setDataCompleteness(r.getDataCompleteness());
        v.setMissingItems(String.join(";", r.getMissingItems()));
        v.setCalcVersion(version);
        v.setRawDataVersion(r.getRawDataVersion());
        v.setCostVersion(r.getCostVersion());
        v.setCalcScope(r.getCalcScope());
        v.setCalcTime(new Date());
        return v;
    }

    /** 分摊广告费优先；为 0/空时用报告口径；两者皆无 -> null */
    private BigDecimal adFee(AmzSettlementSummarySkuMonth s) {
        BigDecimal share = nonZeroOrNull(s.getShareAdvSpendFee());
        if (share != null) return share.abs();
        BigDecimal rpt = nonZeroOrNull(s.getRptAdvSpendFee());
        return rpt == null ? null : rpt.abs();
    }

    /** 仓储及服务费：fbafee + share/rpt storage，合计为 0/空 -> null */
    private BigDecimal storageFee(AmzSettlementSummarySkuMonth s) {
        BigDecimal total = ZERO;
        boolean any = false;
        for (BigDecimal b : new BigDecimal[]{s.getFbafee(), s.getShareStorageFee(),
                s.getShareLongStorageFee(), s.getRptStorageFee()}) {
            if (b != null && b.compareTo(ZERO) != 0) {
                total = total.add(b.abs());
                any = true;
            }
        }
        return any ? total : null;
    }

    /** null 或 0 -> null（缺失不补零）；否则原值 */
    private BigDecimal nonZeroOrNull(BigDecimal v) {
        return (v == null || v.compareTo(ZERO) == 0) ? null : v;
    }

    /** null -> ZERO（收入侧/已确认落库字段） */
    private BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v;
    }

    /** 多值求和，null 项按 0 */
    private BigDecimal sum(BigDecimal... vals) {
        BigDecimal t = ZERO;
        for (BigDecimal v : vals) {
            if (v != null) t = t.add(v);
        }
        return t;
    }

    /** null 或 0 -> null；否则取绝对值（费用扣减统一正数） */
    private BigDecimal absOrNull(BigDecimal v) {
        return (v == null || v.compareTo(ZERO) == 0) ? null : v.abs();
    }

    private Long parseLong(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
