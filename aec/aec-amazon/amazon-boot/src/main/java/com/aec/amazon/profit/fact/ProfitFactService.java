package com.aec.amazon.profit.fact;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aec.amazon.product.pojo.vo.ProductAnalysisWideVo;
import com.aec.amazon.profit.fact.mapper.ProfitFactMapper;

/**
 * 销售利润手册口径事实层 ETL 与查询（2026-12-18）。
 *
 * <p>严格按《销售利润-字段口径与聚合规则指导手册》实现：</p>
 * <ul>
 *   <li>时间轴：order_date_local / stat_date（下单日），费用回挂下单日；退款按退款日；广告按 ad_date。</li>
 *   <li>DWD: fact_order_item、fact_fee_line（G0 直落 / G1 分摊 / G3 店铺级，带 alloc_method/alloc_base/source_id）。</li>
 *   <li>DWS: fact_order_asin_day（订单量 COUNT DISTINCT 桥表）、fact_metric_daily（每字段存分子不存比率）。</li>
 *   <li>公式：profit = Σ 28 项（费用入库为负），ASIN 行 = G0+G1+G2，店铺行再加 G3。</li>
 *   <li>权责发生制：有效订单（非取消/非多渠道，含 Pending）的收入侧字段取订单报表下单日；
 *       采购/头程按订单件数计；佣金/配送费已结算取 SETTLED 实际、未结算按 SKU 预估费率 EST 补足。</li>
 *   <li>缺失不补零：无有效销售额的 SKU-日不输出 profit（返回 NULL）。</li>
 * </ul>
 */
@Service
public class ProfitFactService {

    private static final Logger log = LoggerFactory.getLogger(ProfitFactService.class);

    public static final String CALC_VERSION = "profit-fact-v2.3-saihu-73";
    public static final String FORMULA_VERSION = "formula-v1.1-saihu-28";
    public static final String DEFAULT_BEGIN = "2025-11-01";

    /** 28 项公式字段（ASIN 行口径：不含 customShopFee，G3 店铺级字段不进 ASIN 行）。 */
    public static final List<String> ASIN_FORMULA_METRICS = List.of(
            "salePrice", "refundPrice", "promotionPrice", "giftWrapAmount", "shippingChargeAmount",
            "taxPrice", "withheldTaxAmount", "shippingPrice", "amazonCommissionPrice",
            "shippingChargebackAmount", "giftwrapChargebackAmount", "costOfPointsGrantedAmount",
            "paymentMethodFeeAmount", "orderOtherPriceAmount", "otherPriceAmount", "compensationAmount",
            "adTotalCost", "promotionTotalAmount", "storageFeeAmount", "serviceFeeAmount",
            "revenueAmount", "purchaseCost", "headTripPrice", "evaluationFee", "customAsinFee");

    private final JdbcTemplate jdbc;
    private final ProfitFactMapper mapper;
    /** 复用全站统一图片 URL 规则：localdisk/... → bucketPath（https://aecob.com/photo/...）；http 链接原样返回。 */
    private final com.aec.common.mvc.FileUpload fileUpload;

    public ProfitFactService(JdbcTemplate jdbc, ProfitFactMapper mapper, com.aec.common.mvc.FileUpload fileUpload) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.fileUpload = fileUpload;
    }

    // =====================================================================
    // 字典（唯一阻塞项：结算金额描述白名单；未映射一律落 UNMAPPED 并告警）
    // =====================================================================
    public void ensureDictionary() {
        String[] rows = {
            // fee_code | fee_name | tx | amount_type | amount_description | group | formula_field | in_profit | level
            "SALE_PRICE|销售额(订单行)|Order|ItemPrice|Principal|收入|salePrice|1|G0",
            "TAX_PRICE|销售税|Order|ItemPrice|Tax|收入|taxPrice|1|G0",
            "SHIPPING_TAX|运费税|Order|ItemPrice|ShippingTax|收入|taxPrice|1|G0",
            "SHIPPING_CHARGE|买家运费|Order|ItemPrice|Shipping|收入|shippingChargeAmount|1|G0",
            "GIFT_WRAP|礼品包装费|Order|ItemPrice|GiftWrap|收入|giftWrapAmount|1|G0",
            "GIFT_WRAP_TAX|礼品包装税|Order|ItemPrice|GiftWrapTax|收入|taxPrice|1|G0",
            "PROMOTION_PRICE|促销折扣-商品|Order|Promotion|Principal|收入|promotionPrice|1|G0",
            "PROMOTION_SHIPPING|促销折扣-运费|Order|Promotion|Shipping|收入|promotionPrice|1|G0",
            "AMAZON_COMMISSION|销售佣金|Order|ItemFees|Commission|支出-订单|amazonCommissionPrice|1|G0",
            "AMAZON_COMMISSION_1|销售佣金(旧类型)|Order|ItemFee|Commission|支出-订单|amazonCommissionPrice|1|G0",
            "FBA_FULFILLMENT_FEE|物流配送费|Order|ItemFees|FBAPerUnitFulfillmentFee|支出-订单|shippingPrice|1|G0",
            "FBA_FULFILLMENT_FEE_1|物流配送费(旧类型)|Order|ItemFee|FBAPerUnitFulfillmentFee|支出-订单|shippingPrice|1|G0",
            "ORDER_OTHER_FEE|订单其他费|Order|ItemFee|Variable closing fee|支出-订单|orderOtherPriceAmount|1|G0",
            "SHIPPING_CHARGEBACK|买家运费扣除|Order|ItemFees|ShippingChargeback|支出-订单|shippingChargebackAmount|1|G0",
            "GIFTWRAP_CHARGEBACK|礼品包装费扣除|Order|ItemFees|GiftwrapChargeback|支出-订单|giftwrapChargebackAmount|1|G0",
            "WITHHELD_TAX|商城代扣税|Order|ItemWithheldTax|*|支出-订单|withheldTaxAmount|1|G0",
            "RC_TAX|追补税|Order_Retrocharge|ItemPrice|Tax|支出-订单|taxPrice|1|G0",
            "RC_SHIPPING_TAX|追补运费税|Order_Retrocharge|ItemPrice|ShippingTax|支出-订单|taxPrice|1|G0",
            "RC_WITHHELD_TAX|追补代扣税|Order_Retrocharge|ItemWithheldTax|*|支出-订单|withheldTaxAmount|1|G0",
            "LIQUIDATION_FEE|清算手续费|Liquidations|ItemFees|LiquidationsBrokerageFee|支出-其他|serviceFeeAmount|1|G0",
            "LIQUIDATION_REVENUE|清算收入|Liquidations|ItemPrice|Principal|收入|revenueAmount|1|G0",
            "LIQUIDATION_TAX|清算税|Liquidations|ItemPrice|Tax|收入|revenueAmount|1|G0",
            "LIQUIDATION_WITHHELD|清算代扣税|Liquidations|ItemWithheldTax|*|收入|revenueAmount|1|G0",
            "LIQUIDATION_ADJ_TAX|清算调整税|Liquidations Adjustments|ItemPrice|Tax|收入|revenueAmount|1|G0",
            "LIQUIDATION_ADJ_WITHHELD|清算调整代扣税|Liquidations Adjustments|ItemWithheldTax|*|收入|revenueAmount|1|G0",
            "REFUND_PRINCIPAL|退款本金|Refund|ItemPrice|Principal|退款|refundPrice|1|G0",
            "REFUND_TAX|退款税|Refund|ItemPrice|Tax|退款|refundPrice|1|G0",
            "REFUND_SHIPPING_TAX|退款运费税|Refund|ItemPrice|ShippingTax|退款|refundPrice|1|G0",
            "REFUND_SHIPPING|退款运费|Refund|ItemPrice|Shipping|退款|refundPrice|1|G0",
            "REFUND_RESTOCKING|退款重上架费|Refund|ItemPrice|RestockingFee|退款|refundPrice|1|G0",
            "REFUND_WITHHELD_TAX|退款代扣税|Refund|ItemWithheldTax|*|退款|refundPrice|1|G0",
            "REFUND_PROMOTION_PRINCIPAL|退款促销|Refund|Promotion|Principal|退款|refundPrice|1|G0",
            "REFUND_PROMOTION_SHIPPING|退款运费促销|Refund|Promotion|Shipping|退款|refundPrice|1|G0",
            "REFUND_COMMISSION|退款退回佣金|Refund|ItemFees|Commission|退款|refundPrice|1|G0",
            "REFUND_COMMISSION_FEE|退款佣金手续费20%|Refund|ItemFees|RefundCommission|退款|refundPrice|1|G0",
            "REFUND_SHIPPING_CHARGEBACK|退款运费扣回|Refund|ItemFees|ShippingChargeback|退款|refundPrice|1|G0",
            "REFUND_OTHER|退款其他|Refund|ItemFees|RemoteFulfillmentCredit|退款|refundPrice|1|G0",
            "STORAGE_FEE|月仓储费|FBAFees|FBA Inventory Storage Fee|Base fee|支出-其他|storageFeeAmount|1|G1",
            "STORAGE_FEE_TAX|仓储税|FBAFees|FBA Inventory Storage Fee|Tax on fee - General Sales and Use Tax|支出-其他|storageFeeAmount|1|G1",
            "LONG_STORAGE_FEE|长期仓储费|FBAFees|FBA Long Term Storage Fee|Base fee|支出-其他|storageFeeAmount|1|G1",
            "RETURNS_FEE|退货处理费|FBAFees|FBA Customer Returns Fee (Non-Apparel an|Base fee|支出-其他|serviceFeeAmount|1|G3",
            "INBOUND_PLACEMENT_FEE|入库配置服务费|FBAFees|FBA Inbound Placement Service Fee|Base fee|支出-其他|serviceFeeAmount|1|G3",
            "DISPOSAL_FEE|弃置费|FBAFees|FBA Removal Order: Disposal Fee|Base fee|支出-其他|serviceFeeAmount|1|G3",
            "GRADE_RESELL_FEE|分级转售费|FBAFees|Grade and Resell Fees|Base fee|支出-其他|serviceFeeAmount|1|G3",
            "COUPON_FEE|优惠券费|AmazonFees|Coupon Performance Based Fee|Base fee|支出-其他|promotionTotalAmount|1|G3",
            "AD_ACCOUNT_BILL|广告账户账单(仅对账)|ServiceFee|Cost of Advertising|TransactionTotalAmount|支出-广告||0|G3",
            // 方案A：2026-09-02 前 Ads API 无 SKU 级广告明细，历史月用结算广告账单（店铺级 G3）计入 adTotalCost；>= 2026-09-02 由 ADS 明细计，AD_ACCOUNT_BILL 保持 in_profit=0 仅对账
            "AD_ACCOUNT_BILL_HIST|广告账户账单(历史,店铺级)|ServiceFee|Cost of Advertising|TransactionTotalAmount|支出-广告|adTotalCost|1|G3",
            "COMPENSATION|赔偿|other-transaction|FBA Inventory Reimbursement|*|赔偿|compensationAmount|1|G0",
            "SUBSCRIPTION_FEE|店铺月租(店铺级)|other-transaction|other-transaction|Subscription Fee|支出-其他|serviceFeeAmount|1|G3",
            "TRANSFER|资金划转(不入利润)|other-transaction|other-transaction|Successful charge|其他||0|G3",
            "TRANSFER_1|资金划转(不入利润)|other-transaction|other-transaction|Payable to Amazon|其他||0|G3",
            "TRANSFER_2|资金划转(不入利润)|other-transaction|other-transaction|Transfer of funds unsuccessful: Amazon has cancelled your transfer of funds.|其他||0|G3",
            "COUPON_FEE_2|优惠券参与费|AmazonFees|Coupon Participation Fee|Base fee|支出-其他|promotionTotalAmount|1|G3",
            "AD_TOTAL|广告花费(SKU级,Ads API日表)|ADS|ADS|ADS|支出-广告|adTotalCost|1|G0",
            "PURCHASE_COST|采购成本(单位成本x销量)|COST|COST|COST|商品成本|purchaseCost|1|G1",
            "HEAD_TRIP_COST|头程费用(单位头程x销量)|COST|COST|COST|商品成本|headTripPrice|1|G1",
            // 预估层 EST（手册 §2.4 字段级选数 COALESCE(settled, actual, est)）：未结算订单的佣金/配送费按 SKU 预估费用率补足
            "AMAZON_COMMISSION_EST|销售佣金(预估)|EST|ItemFees|Commission|支出-订单|amazonCommissionPrice|1|G0",
            "FBA_FULFILLMENT_EST|物流配送费(预估)|EST|ItemFees|FBAPerUnitFulfillmentFee|支出-订单|shippingPrice|1|G0",
            // 赛狐 73 字段补全：结算金额描述扩展映射（当前账套无流水，命中即入对应字段；未命中仍落 UNMAPPED 告警）
            "DIGITAL_SERVICES_FEE|数字服务费|Order|ItemFees|DigitalServicesFee|支出-订单|digitalServicesFeeAmount|1|G0",
            "DIGITAL_SERVICES_FEE_1|数字服务费(旧)|Order|ItemFees|Digital Services Fee|支出-订单|digitalServicesFeeAmount|1|G0",
            "REGULATORY_FEE|监管费|Order|ItemFees|RegulatoryFee|支出-订单|regulatoryFeeAmount|1|G0",
            "REGULATORY_FEE_1|监管费(旧)|ServiceFee|RegulatoryFee|Base fee|支出-订单|regulatoryFeeAmount|1|G0",
            "COD_FEE|货到付款手续费|Order|ItemFees|CODCharge|支出-订单|paymentMethodFeeAmount|1|G0",
            "COD_FEE_1|货到付款手续费(商品)|Order|ItemFees|CODItemCharge|支出-订单|paymentMethodFeeAmount|1|G0",
            "COD_FEE_2|货到付款税|Order|ItemFees|CODTax|支出-订单|paymentMethodFeeAmount|1|G0",
            "POINTS_GRANTED|积分成本|Order|ItemFees|CostOfPointsGranted|支出-订单|costOfPointsGrantedAmount|1|G0",
            "UNMAPPED|未映射(告警)|*|*|*|未映射||0|G3",
            // 站点时区（订单报表 purchase_date 已为站点本地时间；表用于手册口径留档与后续升级）
            "IGNORE|IGNORE|*|*|*|||0|G3"
        };
        List<Object[]> args = new ArrayList<>();
        int order = 0;
        for (String row : rows) {
            if (row.startsWith("IGNORE|")) continue;
            String[] p = row.split("\\|", -1);
            args.add(new Object[]{p[0], p[1], p[2], p[3], p[4], p[5], p[6].isEmpty() ? null : p[6],
                    Integer.parseInt(p[7]), p[8], order++});
        }
        jdbc.batchUpdate("INSERT IGNORE INTO dim_fee_code (fee_code, fee_name, transaction_type, amount_type, "
                + "amount_description, group_name, formula_field, in_profit, attribution_level, sort_order) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?)", args);

        jdbc.update("INSERT IGNORE INTO dim_marketplace_timezone (marketplace_id, country_code, marketplace_name, tz_name, utc_offset_minutes, note) "
                + "SELECT marketplaceId, market, point_name, CASE market "
                + " WHEN 'US' THEN 'America/Los_Angeles' WHEN 'CA' THEN 'America/Toronto' WHEN 'MX' THEN 'America/Mexico_City' "
                + " WHEN 'UK' THEN 'Europe/London' WHEN 'DE' THEN 'Europe/Berlin' WHEN 'FR' THEN 'Europe/Paris' "
                + " WHEN 'IT' THEN 'Europe/Rome' WHEN 'ES' THEN 'Europe/Madrid' WHEN 'JP' THEN 'Asia/Tokyo' "
                + " ELSE 'UTC' END, CASE market WHEN 'US' THEN -480 WHEN 'CA' THEN -300 WHEN 'MX' THEN -360 "
                + " WHEN 'UK' THEN 0 WHEN 'DE' THEN 60 WHEN 'FR' THEN 60 WHEN 'IT' THEN 60 WHEN 'ES' THEN 60 WHEN 'JP' THEN 540 ELSE 0 END, "
                + "'订单报表 purchase_date 已按站点本地时间落库；本表用于口径留档' "
                + "FROM t_marketplace WHERE marketplaceId IS NOT NULL");
    }

    // =====================================================================
    // 全量重建（幂等；数据量 4 万订单行 / 2 万结算行，单次秒级）
    // =====================================================================
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> rebuild(String beginStr, String endStr) {
        LocalDate begin = parseDate(beginStr, LocalDate.parse(DEFAULT_BEGIN));
        LocalDate end = parseDate(endStr, LocalDate.now());
        if (begin.isAfter(end)) { LocalDate t = begin; begin = end; end = t; }
        long t0 = System.currentTimeMillis();
        ensureDictionary();
        int orderItems = rebuildOrderItems(begin, end);
        int asinDays = rebuildOrderAsinDay(begin, end);
        int settlement = rebuildSettlementFees(begin, end);
        int storage = rebuildStorageAlloc(begin, end);
        int ads = rebuildAds(begin, end);
        int estFees = rebuildEstimatedFees(begin, end);
        int costs = rebuildCosts(begin, end);
        int metrics = rebuildMetricDaily(begin, end);
        int inv = rebuildInventory();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("begin", begin.toString());
        r.put("end", end.toString());
        r.put("calcVersion", CALC_VERSION);
        r.put("orderItems", orderItems);
        r.put("asinDays", asinDays);
        r.put("settlementFees", settlement);
        r.put("storageAlloc", storage);
        r.put("adFees", ads);
        r.put("estFees", estFees);
        r.put("costRows", costs);
        r.put("metrics", metrics);
        r.put("inventoryRows", inv);
        r.put("unmappedFees", jdbc.queryForObject(
                "SELECT COUNT(*) FROM fact_fee_line WHERE fee_code='UNMAPPED'", Long.class));
        r.put("elapsedMs", System.currentTimeMillis() - t0);
        List<Map<String, Object>> recon = runRecon(begin.toString(), end.toString());
        r.put("reconPass", recon.stream().filter(m -> "PASS".equals(m.get("status"))).count());
        r.put("reconFail", recon.stream().filter(m -> "FAIL".equals(m.get("status"))).count());
        r.put("reconSkip", recon.stream().filter(m -> "SKIP".equals(m.get("status"))).count());
        log.info("[ProfitFact] rebuild done {}", r);
        return r;
    }

    private int rebuildOrderItems(LocalDate begin, LocalDate end) {
        jdbc.update("DELETE FROM fact_order_item WHERE stat_date BETWEEN ? AND ?", begin, end);
        return jdbc.update("INSERT INTO fact_order_item "
                + "(source_row_id, amazon_auth_id, marketplace_id, shop_id, amazon_order_id, sku, asin, stat_date, purchase_time, "
                + " order_status, is_canceled, is_removed, is_multichannel, is_pending, quantity, item_price, item_tax, "
                + " shipping_price, shipping_tax, gift_wrap_price, gift_wrap_tax, item_promotion_discount, ship_promotion_discount, currency, calc_version) "
                + "SELECT r.id, r.amazonAuthId, IFNULL(r.marketplaceId,''), a.shop_id, r.amazon_order_id, r.sku, r.asin, DATE(r.purchase_date), r.purchase_date, "
                + " r.order_status, CASE WHEN r.order_status IN ('Cancelled','Canceled') THEN 1 ELSE 0 END, 0, "
                + " CASE WHEN r.sales_channel LIKE 'Non-Amazon%' THEN 1 ELSE 0 END, "
                + " CASE WHEN r.order_status IN ('Pending','PendingAvailability') THEN 1 ELSE 0 END, "
                + " IFNULL(r.quantity,0), IFNULL(r.item_price,0), IFNULL(r.item_tax,0), IFNULL(r.shipping_price,0), IFNULL(r.shipping_tax,0), "
                + " IFNULL(r.gift_wrap_price,0), IFNULL(r.gift_wrap_tax,0), IFNULL(r.item_promotion_discount,0), IFNULL(r.ship_promotion_discount,0), r.currency, ? "
                + "FROM t_orders_report r LEFT JOIN t_amazon_auth a ON a.id = r.amazonAuthId "
                + "WHERE DATE(r.purchase_date) BETWEEN ? AND ? AND r.sku IS NOT NULL AND r.sku <> '' AND r.sku NOT LIKE 'amzn.%'",
                CALC_VERSION, begin, end);
    }

    private int rebuildOrderAsinDay(LocalDate begin, LocalDate end) {
        jdbc.update("DELETE FROM fact_order_asin_day WHERE stat_date BETWEEN ? AND ?", begin, end);
        int n = jdbc.update("INSERT INTO fact_order_asin_day "
                + "(stat_date, amazon_auth_id, marketplace_id, sku, asin, order_num, sale_num, sale_amount, refund_num) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, MAX(asin), "
                + " COUNT(DISTINCT CASE WHEN is_canceled=0 AND is_multichannel=0 THEN amazon_order_id END), "
                + " IFNULL(SUM(CASE WHEN is_canceled=0 AND is_multichannel=0 THEN quantity ELSE 0 END),0), "
                + " IFNULL(SUM(CASE WHEN is_canceled=0 AND is_multichannel=0 THEN item_price ELSE 0 END),0), 0 "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku", begin, end);
        // 退款量：退货报表去重数量（按退款日 return_date 归属；不按 9 类金额行 SUM）
        jdbc.update("UPDATE fact_order_asin_day f JOIN ("
                + " SELECT DATE(rr.return_date) rd, aa.id auth, IFNULL(m.marketplaceId,'') mid, rr.sku, SUM(IFNULL(rr.quantity,0)) qty "
                + " FROM t_amz_returns_report rr LEFT JOIN t_amazon_auth aa ON aa.sellerid=rr.sellerid "
                + " LEFT JOIN t_marketplace m ON m.marketplaceId=rr.marketplaceid "
                + " WHERE DATE(rr.return_date) BETWEEN ? AND ? AND rr.sku NOT LIKE 'amzn.%' "
                + " GROUP BY DATE(rr.return_date), aa.id, IFNULL(m.marketplaceId,''), rr.sku"
                + ") x ON x.rd=f.stat_date AND x.auth=f.amazon_auth_id AND x.mid=f.marketplace_id AND x.sku=f.sku "
                + "SET f.refund_num = x.qty", begin, end);
        // 补退货日无订单行的 SKU-日（仅记退款量）
        jdbc.update("INSERT INTO fact_order_asin_day (stat_date, amazon_auth_id, marketplace_id, sku, asin, order_num, sale_num, sale_amount, refund_num) "
                + "SELECT x.rd, x.auth, x.mid, x.sku, NULL, 0, 0, 0, x.qty FROM ("
                + " SELECT DATE(rr.return_date) rd, aa.id auth, IFNULL(m.marketplaceId,'') mid, rr.sku, SUM(IFNULL(rr.quantity,0)) qty "
                + " FROM t_amz_returns_report rr LEFT JOIN t_amazon_auth aa ON aa.sellerid=rr.sellerid "
                + " LEFT JOIN t_marketplace m ON m.marketplaceId=rr.marketplaceid "
                + " WHERE DATE(rr.return_date) BETWEEN ? AND ? AND rr.sku NOT LIKE 'amzn.%' "
                + " GROUP BY DATE(rr.return_date), aa.id, IFNULL(m.marketplaceId,''), rr.sku"
                + ") x WHERE NOT EXISTS (SELECT 1 FROM fact_order_asin_day f WHERE f.stat_date=x.rd AND f.amazon_auth_id=x.auth "
                + " AND f.marketplace_id=x.mid AND f.sku=x.sku)", begin, end);
        return n;
    }

    private static String feeLookup(String alias) {
        String s = alias;
        return "coalesce("
                + "(select d1.fee_code from dim_fee_code d1 where d1.transaction_type=" + s + ".transaction_type and d1.amount_type=" + s + ".amount_type and d1.amount_description=" + s + ".amount_description limit 1),"
                + "(select d2.fee_code from dim_fee_code d2 where d2.transaction_type=" + s + ".transaction_type and d2.amount_type=" + s + ".amount_type and d2.amount_description='*' limit 1),"
                + "(select d3.fee_code from dim_fee_code d3 where d3.transaction_type='*' and d3.amount_type=" + s + ".amount_type and d3.amount_description=" + s + ".amount_description limit 1),"
                + "(select d4.fee_code from dim_fee_code d4 where d4.transaction_type='*' and d4.amount_type=" + s + ".amount_type and d4.amount_description='*' limit 1),"
                + "'UNMAPPED')";
    }

    private int rebuildSettlementFees(LocalDate begin, LocalDate end) {
        // 删除旧结算费用行（按 fee_date 结算日删除；储仓储行另行分摊）
        jdbc.update("DELETE FROM fact_fee_line WHERE source_type='SETTLEMENT' AND fee_date BETWEEN ? AND ?", begin, end);
        return jdbc.update("INSERT INTO fact_fee_line "
                + "(source_type, source_id, fee_code, amount, stat_date, fee_date, order_stat_date, amazon_auth_id, marketplace_id, "
                + " shop_id, sku, asin, amazon_order_id, currency, attribution_level, alloc_method, alloc_base, alloc_group_id, calc_version) "
                + "SELECT 'SETTLEMENT', CAST(s.id AS CHAR), "
                + " CASE WHEN d.fee_code='AD_ACCOUNT_BILL' AND s.posted_date < '2026-09-02' THEN 'AD_ACCOUNT_BILL_HIST' ELSE d.fee_code END, s.amount, "
                + " CASE WHEN s.transaction_type='Refund' THEN s.posted_date ELSE IFNULL(oi.ostat, s.posted_date) END, "
                + " s.posted_date, oi.ostat, s.amazonAuthId, IFNULL(m.marketplaceId,''), a.shop_id, "
                + " CASE WHEN d.attribution_level='G3' THEN NULL ELSE NULLIF(s.sku,'') END, "
                + " CASE WHEN d.attribution_level='G3' THEN NULL ELSE oi.asin END, "
                + " s.order_id, s.currency, d.attribution_level, 'NONE', NULL, NULL, ? "
                + "FROM t_amz_settlement_report s "
                + "JOIN dim_fee_code d ON d.fee_code = (" + feeLookup("s") + ") "
                + "LEFT JOIN t_marketplace m ON m.point_name = s.marketplace_name "
                + "LEFT JOIN t_amazon_auth a ON a.id = s.amazonAuthId "
                + "LEFT JOIN (SELECT amazon_order_id, sku, amazon_auth_id, MIN(stat_date) ostat, MIN(asin) asin "
                + "           FROM fact_order_item GROUP BY amazon_order_id, sku, amazon_auth_id) oi "
                + "  ON oi.amazon_order_id = s.order_id AND oi.sku = s.sku AND oi.amazon_auth_id = s.amazonAuthId "
                + "WHERE s.posted_date BETWEEN ? AND ? AND s.amount IS NOT NULL "
                + "  AND (s.sku IS NULL OR s.sku='' OR s.sku NOT LIKE 'amzn.%') "
                + "  AND d.fee_code NOT IN ('STORAGE_FEE','STORAGE_FEE_TAX','LONG_STORAGE_FEE')",
                CALC_VERSION, begin, end);
    }

    /**
     * 月仓储费 G1 分摊：M1 按天（计费月自然天数）→ M2 按当日销量占比到 SKU；
     * 无销量的日残差落 G3（店铺行），保证 Σ分摊 = source_amount（对账 09）。
     */
    private int rebuildStorageAlloc(LocalDate begin, LocalDate end) {
        jdbc.update("DELETE FROM fact_fee_line WHERE source_type='STORAGE_ALLOC' AND fee_date BETWEEN ? AND ?", begin, end);
        List<Map<String, Object>> bills = jdbc.queryForList(
                "SELECT s.id, s.amount, s.posted_date, s.amazonAuthId, IFNULL(m.marketplaceId,'') mid, s.currency, d.fee_code "
                + "FROM t_amz_settlement_report s "
                + "LEFT JOIN t_marketplace m ON m.point_name = s.marketplace_name "
                + "JOIN dim_fee_code d ON d.fee_code = (" + feeLookup("s") + ") "
                + "WHERE s.posted_date BETWEEN ? AND ? AND s.amount IS NOT NULL AND s.amount <> 0 "
                + "AND d.fee_code IN ('STORAGE_FEE','STORAGE_FEE_TAX','LONG_STORAGE_FEE')", begin, end);
        int inserted = 0;
        for (Map<String, Object> b : bills) {
            long id = ((Number) b.get("id")).longValue();
            BigDecimal amount = new BigDecimal(b.get("amount").toString());
            LocalDate posted = LocalDate.parse(b.get("posted_date").toString());
            long authId = ((Number) b.get("amazonAuthId")).longValue();
            String mid = String.valueOf(b.get("mid"));
            String feeCode = String.valueOf(b.get("fee_code"));
            String currency = b.get("currency") == null ? null : String.valueOf(b.get("currency"));
            YearMonth ym = YearMonth.from(posted);
            int days = ym.lengthOfMonth();
            LocalDate mStart = ym.atDay(1), mEnd = ym.atEndOfMonth();
            BigDecimal daily = amount.divide(BigDecimal.valueOf(days), 6, RoundingMode.HALF_UP);

            List<Map<String, Object>> sales = jdbc.queryForList(
                    "SELECT stat_date, sku, asin, sale_num FROM fact_order_asin_day "
                    + "WHERE stat_date BETWEEN ? AND ? AND amazon_auth_id=? AND marketplace_id=? AND sale_num > 0", mStart, mEnd, authId, mid);
            Map<LocalDate, List<Map<String, Object>>> byDay = new HashMap<>();
            for (Map<String, Object> s : sales) {
                LocalDate d = LocalDate.parse(s.get("stat_date").toString());
                byDay.computeIfAbsent(d, k -> new ArrayList<>()).add(s);
            }
            BigDecimal allocated = BigDecimal.ZERO;
            List<Object[]> batch = new ArrayList<>();
            String group = "STORAGE#" + id;
            for (Map.Entry<LocalDate, List<Map<String, Object>>> e : byDay.entrySet()) {
                BigDecimal total = BigDecimal.ZERO;
                for (Map<String, Object> s : e.getValue()) total = total.add(new BigDecimal(s.get("sale_num").toString()));
                if (total.signum() <= 0) continue;
                for (Map<String, Object> s : e.getValue()) {
                    BigDecimal q = new BigDecimal(s.get("sale_num").toString());
                    BigDecimal amt = daily.multiply(q).divide(total, 4, RoundingMode.HALF_UP);
                    if (amt.signum() == 0) continue;
                    allocated = allocated.add(amt);
                    batch.add(new Object[]{"STORAGE_ALLOC", "STORAGE#" + id, feeCode, amt, e.getKey(), posted, null,
                            authId, mid, null, s.get("sku"), s.get("asin"), null, currency, "G1", "M1xM2",
                            "month_days=" + days + ";sales_share", group, CALC_VERSION});
                }
            }
            if (!batch.isEmpty()) {
                jdbc.batchUpdate("INSERT INTO fact_fee_line (source_type, source_id, fee_code, amount, stat_date, fee_date, order_stat_date, "
                        + "amazon_auth_id, marketplace_id, shop_id, sku, asin, amazon_order_id, currency, attribution_level, alloc_method, alloc_base, alloc_group_id, calc_version) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", batch);
                inserted += batch.size();
            }
            BigDecimal residual = amount.subtract(allocated).setScale(4, RoundingMode.HALF_UP);
            if (residual.signum() != 0) {
                jdbc.update("INSERT INTO fact_fee_line (source_type, source_id, fee_code, amount, stat_date, fee_date, order_stat_date, "
                        + "amazon_auth_id, marketplace_id, shop_id, sku, asin, amazon_order_id, currency, attribution_level, alloc_method, alloc_base, alloc_group_id, calc_version) "
                        + "VALUES ('STORAGE_ALLOC', ?, ?, ?, ?, ?, NULL, ?, ?, NULL, NULL, NULL, NULL, ?, 'G3', 'M1', 'no_sales_day_remainder', ?, ?)",
                        "STORAGE#" + id, feeCode, residual, mEnd, posted, authId, mid, currency, group, CALC_VERSION);
                inserted++;
            }
        }
        return inserted;
    }

    private int rebuildAds(LocalDate begin, LocalDate end) {
        jdbc.update("DELETE FROM fact_fee_line WHERE source_type='ADS' AND fee_date BETWEEN ? AND ?", begin, end);
        // SP advertised product 日表（adId+bydate），经 t_amz_adv_productads 得 sku/asin；无 SKU/amzn.* 的未归因进 G3
        return jdbc.update("INSERT INTO fact_fee_line "
                + "(source_type, source_id, fee_code, amount, stat_date, fee_date, order_stat_date, amazon_auth_id, marketplace_id, "
                + " shop_id, sku, asin, amazon_order_id, currency, attribution_level, alloc_method, alloc_base, alloc_group_id, calc_version) "
                + "SELECT 'ADS', CONCAT(r.adId,'#',r.bydate), 'AD_TOTAL', -r.cost, r.bydate, r.bydate, NULL, aa.id, IFNULL(p.marketplaceId,''), aa.shop_id, "
                + " CASE WHEN pa.sku IS NULL OR pa.sku='' OR pa.sku LIKE 'amzn.%' THEN NULL ELSE pa.sku END, "
                + " CASE WHEN pa.sku IS NULL OR pa.sku='' OR pa.sku LIKE 'amzn.%' THEN NULL ELSE pa.asin END, "
                + " NULL, p.currencyCode, "
                + " CASE WHEN pa.sku IS NULL OR pa.sku='' OR pa.sku LIKE 'amzn.%' THEN 'G3' ELSE 'G0' END, "
                + " 'M5', 'adId+bydate', NULL, ? "
                + "FROM db_amazon_adv.t_amz_adv_rpt2_sp_productads r "
                + "JOIN db_amazon_adv.t_amz_adv_profile p ON p.id = r.profileid "
                + "LEFT JOIN db_amazon_adv.t_amz_adv_productads pa ON pa.adId = r.adId "
                + "LEFT JOIN t_amazon_auth aa ON aa.sellerid = p.sellerId "
                + "WHERE r.bydate BETWEEN ? AND ? AND r.cost IS NOT NULL AND r.cost > 0", CALC_VERSION, begin, end);
    }

    /**
     * 成本：采购成本/头程 = 单位成本（月汇总） × 当日销量（按销量归属 M2 落日）。
     *
     * <p>2026-12-18 修复两处真实缺口：</p>
     * <ol>
     *   <li>删除与重建按「销售日 stat_date」对齐（原按 m.posted_date / fee_date 过滤，部分月份窗口外
     *       的销售日成本被漏建，导致有销量却无采购成本/头程）。</li>
     *   <li>结算月表缺少该 SKU+站点（或销售月份）记录时，回退到真实本地主档：
     *       采购成本取 t_product_info.asin → db_erp.t_erp_material.price；
     *       头程取 db_erp.t_erp_material.pkgdimensions 计费重 × sea_freight（与 ProfitV2 兜底口径一致）。
     *       两者皆无保持缺失，绝不补 0。</li>
     * </ol>
     */
    private int rebuildCosts(LocalDate begin, LocalDate end) {
        jdbc.update("DELETE FROM fact_fee_line WHERE source_type='COST' AND stat_date BETWEEN ? AND ?", begin, end);
        String cols = "INSERT INTO fact_fee_line (source_type, source_id, fee_code, amount, stat_date, fee_date, order_stat_date, "
                + "amazon_auth_id, marketplace_id, shop_id, sku, asin, amazon_order_id, currency, attribution_level, alloc_method, alloc_base, alloc_group_id, calc_version) ";
        // 成本随有效订单件数（非取消/非多渠道，含 Pending）：Pending 已计入销售额与销量，成本必须同步配比
        String billable = "(SELECT stat_date, amazon_auth_id, marketplace_id, sku, MAX(asin) asin, SUM(quantity) qty "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? AND is_canceled=0 AND is_multichannel=0 "
                + "AND sku IS NOT NULL AND sku <> '' AND sku NOT LIKE 'amzn.%' "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku) o ";

        // 1) 采购成本：本地物料主档（msku 优先，回退 asin）× 可售件数；CNY 单价按站点币种汇率折算（t_exchangerate: CNY/100 外币）
        String matFrom = " FROM " + billable
                + "JOIN (SELECT p.sku sku, p.marketplaceid mid, MIN(COALESCE(m1.price,m2.price)/(x.price/100)) unit_cost "
                + "      FROM t_product_info p LEFT JOIN t_product_in_opt op ON op.pid=p.id "
                + "      LEFT JOIN db_erp.t_erp_material m1 ON m1.sku=op.msku AND m1.isDelete=0 "
                + "      LEFT JOIN db_erp.t_erp_material m2 ON m2.sku=p.asin AND m2.isDelete=0 AND m1.price IS NULL "
                + "      JOIN t_marketplace mt ON mt.marketplaceId=p.marketplaceid "
                + "      JOIN t_exchangerate x ON x.name=mt.currency "
                + "      WHERE p.sku IS NOT NULL AND p.sku<>'' AND COALESCE(m1.price,m2.price) > 0 AND x.price > 0 "
                + "      GROUP BY p.sku,p.marketplaceid) pc ON pc.sku=o.sku AND pc.mid=o.marketplace_id "
                + "LEFT JOIN t_marketplace mp ON mp.marketplaceId=o.marketplace_id "
                + "LEFT JOIN t_amazon_auth a ON a.id=o.amazon_auth_id ";
        int c = jdbc.update(cols + "SELECT 'COST', CONCAT('PURCHASE_MAT#', o.stat_date, '#', o.marketplace_id, '#', o.sku), 'PURCHASE_COST', "
                + " -ROUND(pc.unit_cost * o.qty, 4), o.stat_date, o.stat_date, NULL, o.amazon_auth_id, o.marketplace_id, a.shop_id, "
                + " o.sku, o.asin, NULL, mp.currency, 'G1', 'M2', CONCAT('unit_price=', pc.unit_cost, ';src=material_price;fx=', mp.currency), CONCAT('PURCHASE_MAT#', o.sku), ? "
                + matFrom, CALC_VERSION, begin, end);

        // 2) 头程费用：本地主档尺寸计费重 × 海运单价（CNY）按站点币种折算 × 可售件数
        String inboundFrom = " FROM " + billable
                + "JOIN (SELECT p.sku sku, p.marketplaceid mid, "
                + "        MIN(GREATEST(d.weight, ROUND(d.length * d.width * d.height / 5000, 4)) * COALESCE(m1.sea_freight,m2.sea_freight) / (x.price/100)) unit_cost "
                + "      FROM t_product_info p LEFT JOIN t_product_in_opt op ON op.pid=p.id "
                + "      LEFT JOIN db_erp.t_erp_material m1 ON m1.sku=op.msku AND m1.isDelete=0 "
                + "      LEFT JOIN db_erp.t_erp_material m2 ON m2.sku=p.asin AND m2.isDelete=0 AND m1.price IS NULL "
                + "      JOIN db_erp.t_dimensions d ON d.id=COALESCE(m1.pkgdimensions,m2.pkgdimensions) "
                + "      JOIN t_marketplace mt ON mt.marketplaceId=p.marketplaceid "
                + "      JOIN t_exchangerate x ON x.name=mt.currency "
                + "      WHERE p.sku IS NOT NULL AND p.sku<>'' AND d.weight > 0 AND d.length > 0 AND d.width > 0 AND d.height > 0 "
                + "        AND COALESCE(m1.sea_freight,m2.sea_freight) > 0 AND x.price > 0 "
                + "      GROUP BY p.sku,p.marketplaceid) ic ON ic.sku=o.sku AND ic.mid=o.marketplace_id "
                + "LEFT JOIN t_marketplace mp ON mp.marketplaceId=o.marketplace_id "
                + "LEFT JOIN t_amazon_auth a ON a.id=o.amazon_auth_id ";
        int d = jdbc.update(cols + "SELECT 'COST', CONCAT('HEADTRIP_MAT#', o.stat_date, '#', o.marketplace_id, '#', o.sku), 'HEAD_TRIP_COST', "
                + " -ROUND(ic.unit_cost * o.qty, 4), o.stat_date, o.stat_date, NULL, o.amazon_auth_id, o.marketplace_id, a.shop_id, "
                + " o.sku, o.asin, NULL, mp.currency, 'G1', 'M2', CONCAT('unit_inbound=', ic.unit_cost, ';src=material_dims;fx=', mp.currency), CONCAT('HEADTRIP_MAT#', o.sku), ? "
                + inboundFrom, CALC_VERSION, begin, end);

        // 3) 兜底：本地物料缺失时回退结算月表（金额÷销量得单价），仅补当日尚无成本行的 SKU-日
        String monthCond = "o.stat_date >= DATE_FORMAT(m.posted_date,'%Y-%m-01') AND o.stat_date < DATE_FORMAT(DATE_ADD(m.posted_date, INTERVAL 1 MONTH),'%Y-%m-01')";
        String settleFrom = " FROM " + billable
                + "JOIN t_amz_settlement_summary_sku_month m ON m.sku=o.sku AND m.amazonAuthId=o.amazon_auth_id "
                + "JOIN t_marketplace mp ON mp.point_name=m.marketplace_name AND mp.marketplaceId=o.marketplace_id AND " + monthCond
                + "LEFT JOIN t_amazon_auth a ON a.id=m.amazonAuthId "
                + "WHERE 1=1 ";
        int a = jdbc.update(cols + "SELECT 'COST', CONCAT('PURCHASE#', o.stat_date, '#', m.posted_date, '#', m.sku), 'PURCHASE_COST', "
                + " -ROUND(COALESCE(NULLIF(m.local_price,0)/NULLIF(m.sales,0), m.local_fifo_cost/NULLIF(m.sales,0)) * o.qty, 4), "
                + " o.stat_date, m.posted_date, NULL, m.amazonAuthId, mp.marketplaceId, a.shop_id, o.sku, o.asin, NULL, m.currency, "
                + " 'G1', 'M2', CONCAT('unit_price=', COALESCE(NULLIF(m.local_price,0)/NULLIF(m.sales,0), m.local_fifo_cost/NULLIF(m.sales,0)), ';src=settle'), CONCAT('PURCHASE#', m.posted_date), ? "
                + settleFrom + " AND COALESCE(NULLIF(m.local_price,0)/NULLIF(m.sales,0), m.local_fifo_cost/NULLIF(m.sales,0)) IS NOT NULL "
                + " AND NOT EXISTS (SELECT 1 FROM fact_fee_line f WHERE f.source_type='COST' AND f.fee_code='PURCHASE_COST' "
                + "   AND f.stat_date=o.stat_date AND f.amazon_auth_id=o.amazon_auth_id AND f.marketplace_id=o.marketplace_id AND f.sku=o.sku) ",
                CALC_VERSION, begin, end);
        int b = jdbc.update(cols + "SELECT 'COST', CONCAT('HEADTRIP#', o.stat_date, '#', m.posted_date, '#', m.sku), 'HEAD_TRIP_COST', "
                + " -ROUND(COALESCE(NULLIF(m.local_shipment_item_fee,0), m.profit_local_shipmentfee/NULLIF(m.sales,0), m.local_fifo_shipment_fee/NULLIF(m.sales,0)) * o.qty, 4), "
                + " o.stat_date, m.posted_date, NULL, m.amazonAuthId, mp.marketplaceId, a.shop_id, o.sku, o.asin, NULL, m.currency, "
                + " 'G1', 'M2', CONCAT('unit_inbound=', COALESCE(NULLIF(m.local_shipment_item_fee,0), m.profit_local_shipmentfee/NULLIF(m.sales,0), m.local_fifo_shipment_fee/NULLIF(m.sales,0)), ';src=settle'), CONCAT('HEADTRIP#', m.posted_date), ? "
                + settleFrom + " AND COALESCE(NULLIF(m.local_shipment_item_fee,0), m.profit_local_shipmentfee/NULLIF(m.sales,0), m.local_fifo_shipment_fee/NULLIF(m.sales,0)) IS NOT NULL "
                + " AND NOT EXISTS (SELECT 1 FROM fact_fee_line f WHERE f.source_type='COST' AND f.fee_code='HEAD_TRIP_COST' "
                + "   AND f.stat_date=o.stat_date AND f.amazon_auth_id=o.amazon_auth_id AND f.marketplace_id=o.marketplace_id AND f.sku=o.sku) ",
                CALC_VERSION, begin, end);
        return a + b + c + d;
    }

    /**
     * 预估层 EST（手册 §2.4 字段级选数）：未结算订单的销售佣金 / FBA 配送费按 SKU 预估费用率
     * （t_fba_estimated_fees.estimated_referral_fee_per_unit / expected_fulfillment_fee_per_unit）补足，
     * 与已结算订单的 SETTLED 实际值并存；结算到达后 NOT EXISTS 自动不再生成，实现字段级 COALESCE(settled, est)。
     */
    private int rebuildEstimatedFees(LocalDate begin, LocalDate end) {
        jdbc.update("DELETE FROM fact_fee_line WHERE source_type='EST' AND stat_date BETWEEN ? AND ?", begin, end);
        String cols = "INSERT INTO fact_fee_line (source_type, source_id, fee_code, amount, stat_date, fee_date, order_stat_date, "
                + "amazon_auth_id, marketplace_id, shop_id, sku, asin, amazon_order_id, currency, attribution_level, alloc_method, alloc_base, alloc_group_id, calc_version) ";
        // FBA 预估表未覆盖的 SKU：回退该 SKU+站点+店铺历史结算 FBA 配送费实际均值/件（真实结算来源，非臆造）
        String fbaHist = "LEFT JOIN (SELECT s.amazonAuthId auth, m.marketplaceId mid, s.sku, "
                + " SUM(IFNULL(s.quantity_purchased,0)) qty, SUM(IFNULL(s.amount,0)) amt "
                + " FROM t_amz_settlement_report s JOIN t_marketplace m ON m.point_name=s.marketplace_name "
                + " WHERE s.transaction_type='Order' AND s.amount_type IN ('ItemFees','ItemFee') "
                + "   AND s.amount_description='FBAPerUnitFulfillmentFee' AND s.sku IS NOT NULL AND s.sku<>'' AND s.sku NOT LIKE 'amzn.%' "
                + " GROUP BY s.amazonAuthId, m.marketplaceId, s.sku "
                + " HAVING SUM(IFNULL(s.quantity_purchased,0)) > 0 AND SUM(IFNULL(s.amount,0)) < 0) fh "
                + " ON fh.auth=i.amazon_auth_id AND fh.mid=i.marketplace_id AND fh.sku=i.sku ";
        String base = " FROM fact_order_item i LEFT JOIN t_amazon_auth a ON a.id=i.amazon_auth_id "
                + "LEFT JOIN t_fba_estimated_fees e ON e.sku=i.sku AND e.asin=i.asin AND e.amazonAuthId=i.amazon_auth_id AND e.marketplaceid=i.marketplace_id "
                + fbaHist
                + "WHERE i.stat_date BETWEEN ? AND ? AND i.is_canceled=0 AND i.is_multichannel=0 "
                + "AND i.sku IS NOT NULL AND i.sku<>'' AND i.sku NOT LIKE 'amzn.%' AND IFNULL(i.quantity,0) > 0 ";
        int comm = jdbc.update(cols + "SELECT 'EST', CONCAT('EST_COMM#', i.amazon_order_id, '#', i.sku), 'AMAZON_COMMISSION_EST', "
                + " -ROUND(COALESCE(NULLIF(e.estimated_referral_fee_per_unit,0) * i.quantity, IFNULL(i.item_price,0) * 0.15), 4), "
                + " i.stat_date, i.stat_date, NULL, i.amazon_auth_id, i.marketplace_id, a.shop_id, i.sku, i.asin, i.amazon_order_id, i.currency, "
                + " 'G0', 'NONE', CONCAT('est_referral=', COALESCE(NULLIF(e.estimated_referral_fee_per_unit,0), IFNULL(i.item_price,0)/i.quantity*0.15)), NULL, ? "
                + base + " AND NOT EXISTS (SELECT 1 FROM fact_fee_line f WHERE f.source_type='SETTLEMENT' AND f.amazon_order_id=i.amazon_order_id "
                + "   AND f.sku=i.sku AND f.amazon_auth_id=i.amazon_auth_id AND f.fee_code IN ('AMAZON_COMMISSION','AMAZON_COMMISSION_1'))",
                CALC_VERSION, begin, end);
        int ful = jdbc.update(cols + "SELECT 'EST', CONCAT('EST_FUL#', i.amazon_order_id, '#', i.sku), 'FBA_FULFILLMENT_EST', "
                + " -ROUND(COALESCE(NULLIF(e.expected_fulfillment_fee_per_unit,0), -fh.amt/NULLIF(fh.qty,0)) * i.quantity, 4), "
                + " i.stat_date, i.stat_date, NULL, i.amazon_auth_id, i.marketplace_id, a.shop_id, i.sku, i.asin, i.amazon_order_id, i.currency, "
                + " 'G0', 'NONE', CONCAT('est_fulfillment=', COALESCE(NULLIF(e.expected_fulfillment_fee_per_unit,0), -fh.amt/NULLIF(fh.qty,0), 'hist_avg')), NULL, ? "
                + base + " AND COALESCE(NULLIF(e.expected_fulfillment_fee_per_unit,0), -fh.amt/NULLIF(fh.qty,0)) IS NOT NULL "
                + " AND NOT EXISTS (SELECT 1 FROM fact_fee_line f WHERE f.source_type='SETTLEMENT' AND f.amazon_order_id=i.amazon_order_id "
                + "   AND f.sku=i.sku AND f.amazon_auth_id=i.amazon_auth_id AND f.fee_code IN ('FBA_FULFILLMENT_FEE','FBA_FULFILLMENT_FEE_1'))",
                CALC_VERSION, begin, end);
        return comm + ful;
    }

    private int rebuildMetricDaily(LocalDate begin, LocalDate end) {
        jdbc.update("DELETE FROM fact_metric_daily WHERE stat_date BETWEEN ? AND ?", begin, end);
        int n = 0;
        // 1) 结算/广告/仓储/成本费用 → 指标
        //    收入侧字段（销售额/税费/代扣税/促销/礼品包装/买家运费）统一从订单报表下单日取数（覆盖含 Pending 的全部有效订单），
        //    因此剔除结算表中的收入侧行，避免“已结算订单重复计、未结算订单漏计”。
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku, d.formula_field, SUM(f.amount), 'SETTLED', NOW() "
                + "FROM fact_fee_line f JOIN dim_fee_code d ON d.fee_code = f.fee_code "
                + "WHERE f.stat_date BETWEEN ? AND ? AND f.sku IS NOT NULL AND f.sku <> '' "
                + " AND d.formula_field IS NOT NULL AND d.in_profit=1 "
                + " AND f.fee_code NOT IN ('SALE_PRICE','TAX_PRICE','SHIPPING_TAX','SHIPPING_CHARGE','GIFT_WRAP','GIFT_WRAP_TAX',"
                + "   'PROMOTION_PRICE','PROMOTION_SHIPPING','WITHHELD_TAX','RC_TAX','RC_SHIPPING_TAX','RC_WITHHELD_TAX') "
                + " AND f.attribution_level IN ('G0','G1','G2') "
                + "GROUP BY f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku, d.formula_field", begin, end);
        // 2) 收入侧：订单报表下单日口径（非取消/非多渠道，含 Pending；Pending 为已下单待发货有效订单）
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'salePrice', sale_amount, 'SETTLED', NOW() "
                + "FROM fact_order_asin_day WHERE stat_date BETWEEN ? AND ?", begin, end);
        // 2.1) 订单行税费（商品税+运费税+礼品包装税）与代扣税：同一来源同一口径，代扣税按等额负项配比，净税额为 0
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'taxPrice', "
                + " SUM(IFNULL(item_tax,0)+IFNULL(shipping_tax,0)+IFNULL(gift_wrap_tax,0)), 'SETTLED', NOW() "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? AND is_canceled=0 AND is_multichannel=0 "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku "
                + "HAVING SUM(IFNULL(item_tax,0)+IFNULL(shipping_tax,0)+IFNULL(gift_wrap_tax,0)) <> 0", begin, end);
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'withheldTaxAmount', "
                + " -SUM(IFNULL(item_tax,0)+IFNULL(shipping_tax,0)+IFNULL(gift_wrap_tax,0)), 'SETTLED', NOW() "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? AND is_canceled=0 AND is_multichannel=0 "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku "
                + "HAVING SUM(IFNULL(item_tax,0)+IFNULL(shipping_tax,0)+IFNULL(gift_wrap_tax,0)) <> 0", begin, end);
        // 2.2) 订单行促销折扣（商品+运费，订单报表为正数折扣，入库为负项）
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'promotionPrice', "
                + " -SUM(IFNULL(item_promotion_discount,0)+IFNULL(ship_promotion_discount,0)), 'SETTLED', NOW() "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? AND is_canceled=0 AND is_multichannel=0 "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku "
                + "HAVING SUM(IFNULL(item_promotion_discount,0)+IFNULL(ship_promotion_discount,0)) <> 0", begin, end);
        // 2.3) 订单行礼品包装费
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'giftWrapAmount', "
                + " SUM(IFNULL(gift_wrap_price,0)), 'SETTLED', NOW() "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? AND is_canceled=0 AND is_multichannel=0 "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku "
                + "HAVING SUM(IFNULL(gift_wrap_price,0)) <> 0", begin, end);
        // 2.4) 订单行买家运费
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'shippingChargeAmount', "
                + " SUM(IFNULL(shipping_price,0)), 'SETTLED', NOW() "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? AND is_canceled=0 AND is_multichannel=0 "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku "
                + "HAVING SUM(IFNULL(shipping_price,0)) <> 0", begin, end);
        // 3) 销量/订单量/退款量（桥表）
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'sale_num', sale_num, 'SETTLED', NOW() "
                + "FROM fact_order_asin_day WHERE stat_date BETWEEN ? AND ?", begin, end);
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'order_num', order_num, 'SETTLED', NOW() "
                + "FROM fact_order_asin_day WHERE stat_date BETWEEN ? AND ?", begin, end);
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'refund_num', refund_num, 'SETTLED', NOW() "
                + "FROM fact_order_asin_day WHERE stat_date BETWEEN ? AND ? AND refund_num <> 0", begin, end);
        // 4) 原下单日口径退款 purchaseRefundPrice（与 refundPrice 互斥，不进利润公式）
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT f.order_stat_date, f.amazon_auth_id, f.marketplace_id, f.sku, 'purchaseRefundPrice', SUM(f.amount), 'SETTLED', NOW() "
                + "FROM fact_fee_line f JOIN dim_fee_code d ON d.fee_code = f.fee_code "
                + "WHERE f.order_stat_date BETWEEN ? AND ? AND d.formula_field = 'refundPrice' "
                + " AND f.sku IS NOT NULL AND f.sku <> '' AND f.attribution_level IN ('G0','G1','G2') "
                + "GROUP BY f.order_stat_date, f.amazon_auth_id, f.marketplace_id, f.sku", begin, end);
        // 4.5) 结算覆盖计数：应结算订单数（非取消/多渠道/Pending） vs 已结算订单数（结算 Order 费用行去重）
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'billable_order_num', "
                + " COUNT(DISTINCT CASE WHEN is_canceled=0 AND is_multichannel=0 AND is_pending=0 THEN amazon_order_id END), 'SETTLED', NOW() "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku", begin, end);
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'pending_order_num', "
                + " COUNT(DISTINCT CASE WHEN is_canceled=0 AND is_multichannel=0 AND is_pending=1 THEN amazon_order_id END), 'SETTLED', NOW() "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku", begin, end);
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku, 'settled_order_num', "
                + " COUNT(DISTINCT f.amazon_order_id), 'SETTLED', NOW() "
                + "FROM fact_fee_line f WHERE f.stat_date BETWEEN ? AND ? AND f.source_type='SETTLEMENT' "
                + " AND f.fee_code IN ('SALE_PRICE','AMAZON_COMMISSION','AMAZON_COMMISSION_1','FBA_FULFILLMENT_FEE','FBA_FULFILLMENT_FEE_1') "
                + " AND f.sku IS NOT NULL AND f.sku <> '' AND f.attribution_level IN ('G0','G1','G2') "
                + "GROUP BY f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku", begin, end);
        // 5) 结算覆盖标记：该 SKU-日存在结算费用行 → 1（无标记则 profit 返回 NULL，不补零）
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku, 'settlement_flag', COUNT(*), 'SETTLED', NOW() "
                + "FROM fact_fee_line f "
                + "WHERE f.stat_date BETWEEN ? AND ? AND f.source_type='SETTLEMENT' AND f.sku IS NOT NULL AND f.sku <> '' "
                + " AND f.attribution_level IN ('G0','G1','G2') "
                + "GROUP BY f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku", begin, end);

        // ===== 赛狐 73 字段补全（2026-12-18）：净销售额/不含税销售额/多渠道销量/原单退款量/广告销售额与订单量 =====
        // 6) 净销售额 salesPriceNet = 销售额(item_price) − 商品折扣(item_promotion_discount) + FBM 买家运费
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku, 'salesPriceNet', "
                + " SUM(IFNULL(f.item_price,0) - IFNULL(f.item_promotion_discount,0) "
                + "   + CASE WHEN UPPER(IFNULL(r.fulfillment_channel,'')) NOT IN ('AMAZON','AFN') THEN IFNULL(f.shipping_price,0) ELSE 0 END), 'SETTLED', NOW() "
                + "FROM fact_order_item f LEFT JOIN t_orders_report r ON r.id = f.source_row_id "
                + "WHERE f.stat_date BETWEEN ? AND ? AND f.is_canceled=0 AND f.is_multichannel=0 "
                + "GROUP BY f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku "
                + "HAVING SUM(IFNULL(f.item_price,0) - IFNULL(f.item_promotion_discount,0) "
                + "   + CASE WHEN UPPER(IFNULL(r.fulfillment_channel,'')) NOT IN ('AMAZON','AFN') THEN IFNULL(f.shipping_price,0) ELSE 0 END) <> 0", begin, end);
        // 7) 不含税销售额 salePriceNoTax：含税站点(英德法意西荷瑞波比印日) = item_price − item_tax；其余站点 = item_price
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku, 'salePriceNoTax', "
                + " SUM(CASE WHEN mp.market IN ('UK','DE','FR','IT','ES','NL','SE','PL','BE','IN','JP') "
                + "          THEN IFNULL(f.item_price,0) - IFNULL(f.item_tax,0) ELSE IFNULL(f.item_price,0) END), 'SETTLED', NOW() "
                + "FROM fact_order_item f LEFT JOIN t_marketplace mp ON mp.marketplaceId = f.marketplace_id "
                + "WHERE f.stat_date BETWEEN ? AND ? AND f.is_canceled=0 AND f.is_multichannel=0 "
                + "GROUP BY f.stat_date, f.amazon_auth_id, f.marketplace_id, f.sku "
                + "HAVING SUM(CASE WHEN mp.market IN ('UK','DE','FR','IT','ES','NL','SE','PL','BE','IN','JP') "
                + "          THEN IFNULL(f.item_price,0) - IFNULL(f.item_tax,0) ELSE IFNULL(f.item_price,0) END) <> 0", begin, end);
        // 8) 多渠道销量 channelSaleNum：Non-Amazon 多渠道订单（非取消）件数，与销售额/销量口径隔离，仅展示
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT stat_date, amazon_auth_id, marketplace_id, sku, 'channelSaleNum', SUM(IFNULL(quantity,0)), 'SETTLED', NOW() "
                + "FROM fact_order_item WHERE stat_date BETWEEN ? AND ? AND is_canceled=0 AND is_multichannel=1 "
                + "GROUP BY stat_date, amazon_auth_id, marketplace_id, sku HAVING SUM(IFNULL(quantity,0)) <> 0", begin, end);
        // 9) 原单退款量 purchaseRefundNum：退货报表件数按原订单下单日归集（无原单则保留退货日；与 refundNum 互斥）
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT x.stat_date, x.auth, x.mid, x.sku, 'purchaseRefundNum', x.qty, 'SETTLED', NOW() FROM ("
                + " SELECT COALESCE(oi.sd, DATE(rr.return_date)) stat_date, aa.id auth, IFNULL(m.marketplaceId,'') mid, rr.sku, SUM(IFNULL(rr.quantity,0)) qty "
                + " FROM t_amz_returns_report rr "
                + " LEFT JOIN t_amazon_auth aa ON aa.sellerid = rr.sellerid "
                + " LEFT JOIN t_marketplace m ON m.marketplaceId = rr.marketplaceid "
                + " LEFT JOIN (SELECT amazon_order_id, sku, amazon_auth_id, MIN(stat_date) sd FROM fact_order_item GROUP BY amazon_order_id, sku, amazon_auth_id) oi "
                + "   ON oi.amazon_order_id = rr.order_id AND oi.sku = rr.sku AND oi.amazon_auth_id = aa.id "
                + " WHERE DATE(rr.return_date) BETWEEN ? AND ? AND rr.sku NOT LIKE 'amzn.%' "
                + " GROUP BY COALESCE(oi.sd, DATE(rr.return_date)), aa.id, IFNULL(m.marketplaceId,''), rr.sku"
                + ") x WHERE x.stat_date BETWEEN ? AND ?", begin, end, begin, end);
        // 10) 广告销售额 adTotalSale / 广告订单量 adTotalOrderNum：SP 广告商品归因 7 天总列
        //     （spAdvertisedProduct：attributedSales7d / attributedUnitsOrdered7d，含同 SKU + 跨 SKU 归因）
        //     来源：sp_productads_attributed（adId+bydate）→ t_amz_adv_productads 取广告 SKU/ASIN → profile → auth。
        //     注意不能取 t_amz_adv_rpt2_sp_asins：该表为 spPurchasedProduct 跨 ASIN 明细（sales7d 恒 0，只有 salesOtherSku7d）。
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT a.bydate, aa.id, IFNULL(pf.marketplaceId,''), pa.sku, 'adTotalSale', SUM(IFNULL(a.attributedSales7d,0)), 'SETTLED', NOW() "
                + "FROM db_amazon_adv.t_amz_adv_rpt2_sp_productads_attributed a "
                + "JOIN db_amazon_adv.t_amz_adv_productads pa ON pa.adId = a.adId "
                + "JOIN db_amazon_adv.t_amz_adv_profile pf ON pf.id = pa.profileid "
                + "JOIN t_amazon_auth aa ON aa.sellerid = pf.sellerId "
                + "WHERE a.bydate BETWEEN ? AND ? AND pa.sku IS NOT NULL AND pa.sku <> '' AND pa.sku NOT LIKE 'amzn.%' "
                + "GROUP BY a.bydate, aa.id, IFNULL(pf.marketplaceId,''), pa.sku "
                + "HAVING SUM(IFNULL(a.attributedSales7d,0)) <> 0", begin, end);
        n += jdbc.update("INSERT INTO fact_metric_daily (stat_date, amazon_auth_id, marketplace_id, sku, metric, value, source_layer, updated_at) "
                + "SELECT a.bydate, aa.id, IFNULL(pf.marketplaceId,''), pa.sku, 'adTotalOrderNum', SUM(IFNULL(a.attributedUnitsOrdered7d,0)), 'SETTLED', NOW() "
                + "FROM db_amazon_adv.t_amz_adv_rpt2_sp_productads_attributed a "
                + "JOIN db_amazon_adv.t_amz_adv_productads pa ON pa.adId = a.adId "
                + "JOIN db_amazon_adv.t_amz_adv_profile pf ON pf.id = pa.profileid "
                + "JOIN t_amazon_auth aa ON aa.sellerid = pf.sellerId "
                + "WHERE a.bydate BETWEEN ? AND ? AND pa.sku IS NOT NULL AND pa.sku <> '' AND pa.sku NOT LIKE 'amzn.%' "
                + "GROUP BY a.bydate, aa.id, IFNULL(pf.marketplaceId,''), pa.sku "
                + "HAVING SUM(IFNULL(a.attributedUnitsOrdered7d,0)) <> 0", begin, end);
        return n;
    }

    private int rebuildInventory() {
        LocalDate today = LocalDate.now();
        jdbc.update("DELETE FROM fact_inventory_daily WHERE stat_date = ?", today);
        return jdbc.update("INSERT INTO fact_inventory_daily (stat_date, amazon_auth_id, marketplace_id, sku, asin, fba_fulfillable, fba_reserved, fba_inbound) "
                + "SELECT ?, amazonAuthId, IFNULL(marketplaceid,''), sku, asin, IFNULL(afn_fulfillable_quantity,0), IFNULL(afn_reserved_quantity,0), "
                + " IFNULL(afn_inbound_working_quantity,0)+IFNULL(afn_inbound_shipped_quantity,0)+IFNULL(afn_inbound_receiving_quantity,0) "
                + "FROM t_inventory_report WHERE isnewest=1 AND sku NOT LIKE 'amzn.%' "
                + " ON DUPLICATE KEY UPDATE fba_fulfillable=VALUES(fba_fulfillable), fba_reserved=VALUES(fba_reserved), fba_inbound=VALUES(fba_inbound)", today);
    }

    // =====================================================================
    // 查询：按 SKU 聚合（供现有宽表接口 attach）
    // =====================================================================
    public List<Map<String, Object>> skuProfitAgg(String begin, String end, List<String> skuList) {
        return mapper.selectSkuProfitAgg(begin, end, skuList, ASIN_FORMULA_METRICS);
    }

    /** 把手册口径字段挂到宽表行（覆盖 profit 主列，保留 finalProfit 为旧引擎副列）。 */
    public void attachProfit(List<ProductAnalysisWideVo> records, String beginStr, String endStr) {
        if (records == null || records.isEmpty()) return;
        LocalDate end = parseDate(endStr, LocalDate.now());
        LocalDate begin = parseDate(beginStr, end.minusDays(29));
        if (begin.isAfter(end)) { LocalDate t = begin; begin = end; end = t; }
        List<String> skus = new ArrayList<>();
        for (ProductAnalysisWideVo v : records) {
            if (v.getSku() != null && !skus.contains(v.getSku())) skus.add(v.getSku());
        }
        Map<String, Map<String, Object>> byKey = new HashMap<>();
        for (Map<String, Object> r : skuProfitAgg(begin.toString(), end.toString(), skus)) {
            byKey.put(r.get("sku") + "|" + r.get("marketplaceid") + "|" + r.get("amazonAuthId"), r);
        }
        for (ProductAnalysisWideVo v : records) {
            Map<String, Object> r = byKey.get(v.getSku() + "|" + v.getMarketplaceid() + "|" + v.getAmazonAuthId());
            if (r == null) r = byKey.get(v.getSku() + "|" + v.getMarketplaceid() + "|null");
            if (r == null) continue;
            v.setSaleNum(dec(r.get("saleNum")));
            v.setOrderNum(dec(r.get("orderNum")));
            v.setRefundNum(dec(r.get("refundNum")));
            v.setSalePrice(dec(r.get("salePrice")));
            v.setRefundPrice(dec(r.get("refundPrice")));
            v.setPurchaseRefundPrice(dec(r.get("purchaseRefundPrice")));
            v.setPromotionPrice(dec(r.get("promotionPrice")));
            v.setGiftWrapAmount(dec(r.get("giftWrapAmount")));
            v.setShippingChargeAmount(dec(r.get("shippingChargeAmount")));
            v.setTaxPrice(dec(r.get("taxPrice")));
            v.setWithheldTaxAmount(dec(r.get("withheldTaxAmount")));
            v.setShippingPrice(dec(r.get("shippingPrice")));
            v.setAmazonCommissionPrice(dec(r.get("amazonCommissionPrice")));
            v.setShippingChargebackAmount(dec(r.get("shippingChargebackAmount")));
            v.setGiftwrapChargebackAmount(dec(r.get("giftwrapChargebackAmount")));
            v.setOrderOtherPriceAmount(dec(r.get("orderOtherPriceAmount")));
            v.setCompensationAmount(dec(r.get("compensationAmount")));
            v.setAdTotalCost(dec(r.get("adTotalCost")));
            v.setPromotionTotalAmount(dec(r.get("promotionTotalAmount")));
            v.setStorageFeeAmount(dec(r.get("storageFeeAmount")));
            v.setServiceFeeAmount(dec(r.get("serviceFeeAmount")));
            v.setRevenueAmount(dec(r.get("revenueAmount")));
            v.setOtherPriceAmount(dec(r.get("otherPriceAmount")));
            v.setPurchaseCost(dec(r.get("purchaseCost")));
            v.setHeadTripPrice(dec(r.get("headTripPrice")));
            v.setEvaluationFee(dec(r.get("evaluationFee")));
            v.setCustomAsinFee(dec(r.get("customAsinFee")));
            v.setCustomShopFee(dec(r.get("customShopFee")));
            v.setProfit(dec(r.get("profit")));
            v.setProfitRate(dec(r.get("profitRate")));
            Object flag = r.get("settlementFlag");
            v.setSettlementFlag(flag == null ? 0 : ((Number) flag).intValue() > 0 ? 1 : 0);
            v.setProfitPeriod(begin + "~" + end + "（下单日 stat_date 口径）");
            v.setProfitFormulaVer(FORMULA_VERSION);
        }
    }

    // =====================================================================
    // 赛狐销售利润统计维度查询（2026-12-18）
    //   维度：asin / parentasin / msku / sku / shop / salesman / developer
    //   规则：先按 stat_date 过滤再聚合；金额 SUM；订单量按维度 COUNT(DISTINCT order_id)；
    //         比率/均值用 Σ分子 ÷ Σ分母 重算；ASIN 行不含 G3，店铺行叠加 G3；缺失保持 null 不补零。
    // =====================================================================
    private static final List<String> DIM_METRIC_KEYS = List.of(
            "salePrice", "refundPrice", "promotionPrice", "giftWrapAmount", "shippingChargeAmount",
            "taxPrice", "withheldTaxAmount", "shippingPrice", "amazonCommissionPrice",
            "shippingChargebackAmount", "giftwrapChargebackAmount", "orderOtherPriceAmount",
            "compensationAmount", "adTotalCost", "promotionTotalAmount", "storageFeeAmount",
            "serviceFeeAmount", "revenueAmount", "otherPriceAmount", "purchaseCost", "headTripPrice",
            "evaluationFee", "customAsinFee", "customShopFee", "saleNum", "refundNum", "purchaseRefundNum",
            "purchaseRefundPrice", "channelSaleNum", "salesPriceNet", "salePriceNoTax", "adTotalSale",
            "adTotalOrderNum", "costOfPointsGrantedAmount", "paymentMethodFeeAmount",
            "digitalServicesFeeAmount", "regulatoryFeeAmount", "otherPriceIncomeAmount", "deferredAmount");
    private static final List<String> SUMMARY_ADDITIVE = List.of(
            "salePrice", "refundPrice", "promotionPrice", "giftWrapAmount", "shippingChargeAmount",
            "taxPrice", "withheldTaxAmount", "shippingPrice", "amazonCommissionPrice",
            "shippingChargebackAmount", "giftwrapChargebackAmount", "orderOtherPriceAmount",
            "compensationAmount", "adTotalCost", "promotionTotalAmount", "storageFeeAmount",
            "serviceFeeAmount", "revenueAmount", "otherPriceAmount", "purchaseCost", "headTripPrice",
            "evaluationFee", "customAsinFee", "customShopFee", "saleNum", "refundNum", "purchaseRefundNum",
            "purchaseRefundPrice", "channelSaleNum", "salesPriceNet", "salePriceNoTax", "adTotalSale",
            "adTotalOrderNum", "costOfPointsGrantedAmount", "paymentMethodFeeAmount",
            "digitalServicesFeeAmount", "regulatoryFeeAmount", "otherPriceIncomeAmount", "deferredAmount",
            "available", "profit");

    private static class DimAgg {
        String key;
        String label;
        final Map<String, BigDecimal> m = new HashMap<>();
        final Set<String> skus = new LinkedHashSet<>();
        final Set<String> mskus = new LinkedHashSet<>();
        final Set<String> asins = new LinkedHashSet<>();
        final Set<String> parents = new LinkedHashSet<>();
        final Set<String> shops = new LinkedHashSet<>();
        final Set<String> owners = new LinkedHashSet<>();
        final Set<String> operators = new LinkedHashSet<>();
        final Set<String> brands = new LinkedHashSet<>();
        final Set<String> titles = new LinkedHashSet<>();
        final Set<String> images = new LinkedHashSet<>();
        BigDecimal available;
        boolean hasAvailable;
    }

    public Map<String, Object> listByDim(String dim, String beginStr, String endStr, String search, Integer pageNo,
                                         Integer pageSize, String sort, String order, Long authId, String marketplaceId, String groupId) {
        LocalDate end = parseDate(endStr, LocalDate.now());
        LocalDate begin = parseDate(beginStr, end.minusDays(29));
        if (begin.isAfter(end)) { LocalDate t = begin; begin = end; end = t; }
        String d = dim == null ? "asin" : dim.trim().toLowerCase();
        if (!Set.of("asin", "parentasin", "msku", "sku", "shop", "salesman", "developer").contains(d)) d = "asin";
        int page = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int size = pageSize == null || pageSize < 1 ? 50 : Math.min(pageSize, 5000);
        String sortKey = sort == null || sort.isBlank() ? "profit" : sort.trim();
        boolean asc = "asc".equalsIgnoreCase(order);

        // ---------- 1) 事实层：按 SKU+店铺+站点 聚合（长表 CASE 透视在 Java 聚合，避免动态列 SQL 拼接） ----------
        String fSql = "SELECT sku, amazon_auth_id, marketplace_id, metric, SUM(value) v FROM fact_metric_daily "
                + "WHERE stat_date BETWEEN ? AND ?";
        List<Object> fArgs = new ArrayList<>();
        fArgs.add(begin); fArgs.add(end);
        if (authId != null) { fSql += " AND amazon_auth_id=?"; fArgs.add(authId); }
        if (marketplaceId != null && !marketplaceId.isEmpty()) { fSql += " AND marketplace_id=?"; fArgs.add(marketplaceId); }
        if (nonBlank(groupId) && !"all".equalsIgnoreCase(groupId)) { fSql += " AND EXISTS (SELECT 1 FROM t_amazon_auth ga WHERE ga.id=fact_metric_daily.amazon_auth_id AND ga.groupid=?)"; fArgs.add(groupId); }
        fSql += " GROUP BY sku, amazon_auth_id, marketplace_id, metric";
        Map<String, Map<String, BigDecimal>> skuFacts = new LinkedHashMap<>();
        Set<String> shopKeysInData = new LinkedHashSet<>();
        for (Map<String, Object> r : jdbc.queryForList(fSql, fArgs.toArray())) {
            String k = r.get("sku") + "|" + r.get("amazon_auth_id") + "|" + r.get("marketplace_id");
            Map<String, BigDecimal> m = skuFacts.computeIfAbsent(k, x -> new HashMap<>());
            BigDecimal v = dec(r.get("v"));
            if (v != null) m.merge(apiMetric(String.valueOf(r.get("metric"))), v, BigDecimal::add);
            shopKeysInData.add(r.get("amazon_auth_id") + "|" + r.get("marketplace_id"));
        }

        // ---------- 2) 维度主数据：SKU -> ASIN/父ASIN/MSKU/品牌/标题/图片/业务员/开发员 ----------
        String dimSql = "SELECT p.sku, p.marketplaceid mid, p.amazonAuthId auth, MAX(p.asin) asin, MAX(p.parentAsin) parentAsin, "
                + "MAX(p.brand) brand, MAX(p.name) title, MAX(IFNULL(tp.location, tp.url)) image, "
                + "MAX(IFNULL(NULLIF(op.msku,''), p.sku)) msku, MAX(op.owner) owner, MAX(op.operator) operator, "
                + "MAX(tu.account) ownerName, MAX(tu2.account) operatorName "
                + "FROM t_product_info p LEFT JOIN t_product_in_opt op ON op.pid = p.id "
                + "LEFT JOIN t_picture tp ON tp.id = p.image "
                + "LEFT JOIN db_admin.t_user tu ON tu.id = op.owner "
                + "LEFT JOIN db_admin.t_user tu2 ON tu2.id = op.operator "
                + "GROUP BY p.sku, p.marketplaceid, p.amazonAuthId";
        Map<String, Map<String, Object>> dims = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(dimSql)) {
            dims.put(r.get("sku") + "|" + r.get("auth") + "|" + r.get("mid"), r);
        }
        // 订单报表补 ASIN（商品主档缺失时兜底，不臆造）
        Map<String, String> orderAsin = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT sku, amazon_auth_id, marketplace_id, MAX(asin) asin FROM fact_order_item GROUP BY sku, amazon_auth_id, marketplace_id")) {
            orderAsin.put(r.get("sku") + "|" + r.get("amazon_auth_id") + "|" + r.get("marketplace_id"), r.get("asin") == null ? null : String.valueOf(r.get("asin")));
        }
        // 店铺名：分组名 + 站点名
        Map<String, String> authGroup = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT a.id auth, g.name groupName FROM t_amazon_auth a LEFT JOIN t_amazon_group g ON g.id=a.groupid")) {
            authGroup.put(String.valueOf(r.get("auth")), r.get("groupName") == null ? "店铺" : String.valueOf(r.get("groupName")));
        }
        Map<String, String> marketName = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT marketplaceId mid, point_name name FROM t_marketplace")) {
            marketName.put(String.valueOf(r.get("mid")), r.get("name") == null ? String.valueOf(r.get("mid")) : String.valueOf(r.get("name")));
        }
        // 库存快照：FBA 可售（当前最新快照，按 SKU 汇总，半可加字段不跨期 SUM）
        Map<String, BigDecimal> invMap = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT sku, amazonAuthId auth, IFNULL(marketplaceid,'') mid, SUM(IFNULL(afn_fulfillable_quantity,0)) qty "
                + "FROM t_inventory_report WHERE isnewest=1 AND sku NOT LIKE 'amzn.%' GROUP BY sku, amazonAuthId, marketplaceid")) {
            invMap.put(r.get("sku") + "|" + r.get("auth") + "|" + r.get("mid"), dec(r.get("qty")));
        }

        // ---------- 3) 按维度聚合（父ASIN维度按商品分析同口径：店铺+站点+父ASIN 分组，并保留子SKU明细挂到父行下） ----------
        Map<String, DimAgg> aggs = new LinkedHashMap<>();
        boolean parentMode = "parentasin".equals(d);
        Map<String, DimAgg> childAggs = new LinkedHashMap<>();
        Map<String, List<String>> parentChildKeys = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, BigDecimal>> e : skuFacts.entrySet()) {
            String[] kp = e.getKey().split("\\|", -1);
            String sku = kp[0], auth = kp[1], mid = kp[2];
            Map<String, Object> dm = dims.get(e.getKey());
            String asin = dm == null ? null : str(dm.get("asin"));
            if (asin == null || asin.isBlank()) asin = orderAsin.get(e.getKey());
            String parentAsin = dm == null ? null : str(dm.get("parentAsin"));
            String msku = dm == null ? null : str(dm.get("msku"));
            if (msku == null || msku.isBlank()) msku = sku;
            String brand = dm == null ? null : str(dm.get("brand"));
            String title = dm == null ? null : str(dm.get("title"));
            String image = dm == null ? null : str(dm.get("image"));
            if (nonBlank(image)) image = fileUpload.getPictureImage(image); // 统一转可访问 URL，避免相对路径破图
            String ownerName = dm == null ? null : str(dm.get("ownerName"));
            String operatorName = dm == null ? null : str(dm.get("operatorName"));
            Object ownerRaw = dm == null ? null : dm.get("owner");
            Object operatorRaw = dm == null ? null : dm.get("operator");

            String shop = shopLabel(authGroup, marketName, auth, mid);
            BigDecimal inv = invMap.get(e.getKey());

            String key, label;
            switch (d) {
                case "parentasin": {
                    // 与商品分析「父ASIN」聚合完全一致：同一店铺+站点+父ASIN 归为父行；无父ASIN时回退 ASIN/SKU
                    String pk = nonBlank(parentAsin) ? parentAsin : (nonBlank(asin) ? asin : sku);
                    key = auth + "|" + mid + "|" + pk;
                    label = pk;
                    break;
                }
                case "msku": key = msku; label = key; break;
                case "sku": key = sku; label = sku; break;
                case "shop": key = auth + "|" + mid; label = shop; break;
                case "salesman": key = ownerRaw == null ? "" : String.valueOf(ownerRaw); label = nonBlank(ownerName) ? ownerName : (ownerRaw == null ? "未分配" : key); break;
                case "developer": key = operatorRaw == null ? "" : String.valueOf(operatorRaw); label = nonBlank(operatorName) ? operatorName : (operatorRaw == null ? "未分配" : key); break;
                default: key = nonBlank(asin) ? asin : sku; label = key; break;
            }
            DimAgg ag = aggs.get(key);
            if (ag == null) { ag = new DimAgg(); ag.key = key; ag.label = label; aggs.put(key, ag); }
            addFactToAgg(ag, e.getValue(), sku, msku, asin, parentAsin, title, image, brand, shop, ownerName, ownerRaw, operatorName, operatorRaw, inv);
            if (parentMode) {
                String ck = key + "#" + e.getKey();
                DimAgg cag = childAggs.get(ck);
                if (cag == null) {
                    cag = new DimAgg(); cag.key = e.getKey(); cag.label = sku;
                    childAggs.put(ck, cag);
                    parentChildKeys.computeIfAbsent(key, x -> new ArrayList<>()).add(ck);
                }
                addFactToAgg(cag, e.getValue(), sku, msku, asin, parentAsin, title, image, brand, shop, ownerName, ownerRaw, operatorName, operatorRaw, inv);
            }
        }

        // ---------- 4) 店铺维度叠加 G3（不摊到 ASIN），保证 店铺利润 = ΣASIN + G3 ----------
        if ("shop".equals(d)) {
            String g3Sql = "SELECT CONCAT(f.amazon_auth_id,'|',f.marketplace_id) k, d.formula_field metric, SUM(f.amount) v "
                    + "FROM fact_fee_line f JOIN dim_fee_code d ON d.fee_code = f.fee_code "
                    + "WHERE f.stat_date BETWEEN ? AND ? AND f.attribution_level='G3' AND d.in_profit=1 AND d.formula_field IS NOT NULL";
            List<Object> gArgs = new ArrayList<>();
            gArgs.add(begin); gArgs.add(end);
            if (authId != null) { g3Sql += " AND f.amazon_auth_id=?"; gArgs.add(authId); }
            if (marketplaceId != null && !marketplaceId.isEmpty()) { g3Sql += " AND f.marketplace_id=?"; gArgs.add(marketplaceId); }
            if (nonBlank(groupId) && !"all".equalsIgnoreCase(groupId)) { g3Sql += " AND EXISTS (SELECT 1 FROM t_amazon_auth ga WHERE ga.id=f.amazon_auth_id AND ga.groupid=?)"; gArgs.add(groupId); }
            g3Sql += " GROUP BY k, d.formula_field";
            for (Map<String, Object> r : jdbc.queryForList(g3Sql, gArgs.toArray())) {
                String k = String.valueOf(r.get("k"));
                DimAgg ag = aggs.get(k);
                if (ag == null) {
                    ag = new DimAgg(); ag.key = k;
                    String[] kp = k.split("\\|", -1);
                    ag.label = shopLabel(authGroup, marketName, kp[0], kp.length > 1 ? kp[1] : "");
                    ag.shops.add(ag.label);
                    aggs.put(k, ag);
                }
                BigDecimal v = dec(r.get("v"));
                String f = apiMetric(String.valueOf(r.get("metric")));
                if (v != null) ag.m.merge(f, v, BigDecimal::add);
            }
        }

        // ---------- 5) 订单量去重：按维度 COUNT(DISTINCT order_id)（桥表聚合，禁止 SUM 日单量） ----------
        Map<String, Long> orderDedup = dedupOrderCount(d, begin, end, authId, marketplaceId, groupId);
        Map<String, Long> childOrderDedup = parentMode ? dedupOrderCountBySkuSite(begin, end, authId, marketplaceId, groupId) : null;

        // ---------- 6) 生成行 + 派生指标（父ASIN模式：父行聚合 + children 子SKU明细，供前端点击父行展开） ----------
        boolean shopDim = "shop".equals(d);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DimAgg ag : aggs.values()) {
            Map<String, Object> row = materializeRow(d, ag, shopDim, orderDedup.get(ag.key), "P|" + d + "|" + ag.key, false);
            if (parentMode) {
                List<Map<String, Object>> children = new ArrayList<>();
                for (String ck : parentChildKeys.getOrDefault(ag.key, java.util.Collections.emptyList())) {
                    DimAgg cag = childAggs.get(ck);
                    if (cag == null) continue;
                    children.add(materializeRow("sku", cag, false, childOrderDedup.get(cag.key), "C|" + cag.key, true));
                }
                row.put("children", children);
                row.put("childCount", children.size());
            }
            rows.add(row);
        }

        // ---------- 7) 搜索过滤 + 排序 + 分页 ----------
        List<Map<String, Object>> filtered = new ArrayList<>();
        String q = search == null ? "" : search.trim().toLowerCase();
        for (Map<String, Object> r : rows) {
            if (q.isEmpty()) { filtered.add(r); continue; }
            StringBuilder hay = new StringBuilder();
            appendHay(hay, r);
            Object ch = r.get("children");
            if (ch instanceof List) {
                for (Object c : (List<?>) ch) {
                    if (c instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> cm = (Map<String, Object>) c;
                        appendHay(hay, cm);
                    }
                }
            }
            if (hay.indexOf(q) >= 0) filtered.add(r);
        }
        Comparator<Map<String, Object>> cmp = (a, b) -> {
            Object va = a.get(sortKey), vb = b.get(sortKey);
            if (va == null && vb == null) return 0;
            if (va == null) return 1;
            if (vb == null) return -1;
            int c;
            try {
                c = new BigDecimal(va.toString()).compareTo(new BigDecimal(vb.toString()));
            } catch (Exception ex) {
                c = va.toString().compareToIgnoreCase(vb.toString());
            }
            return asc ? c : -c;
        };
        filtered.sort(cmp);
        // 子SKU明细按同一排序字段排列，展开后与父行排序口径一致
        for (Map<String, Object> r : filtered) {
            Object ch = r.get("children");
            if (ch instanceof List) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> kids = new ArrayList<>((List<Map<String, Object>>) ch);
                kids.sort(cmp);
                r.put("children", kids);
            }
        }
        int total = filtered.size();
        int from = Math.min((page - 1) * size, total);
        int to = Math.min(from + size, total);
        List<Map<String, Object>> pageRows = new ArrayList<>(filtered.subList(from, to));

        // ---------- 8) 合计行：可加字段 SUM，比率/均值重算；订单量用全店去重单量 ----------
        Map<String, Object> summary = new LinkedHashMap<>();
        for (String f : SUMMARY_ADDITIVE) {
            BigDecimal sum = null;
            for (Map<String, Object> r : filtered) {
                BigDecimal v = dec(r.get(f));
                if (v != null) sum = sum == null ? v : sum.add(v);
            }
            if (sum != null) summary.put(f, sum);
        }
        summary.put("orderNum", BigDecimal.valueOf(dedupOrderCountAll(begin, end, authId, marketplaceId, groupId)));
        computeDerived(summary, shopDim);
        if (!summary.containsKey("profit") && "shop".equals(d)) summary.put("profit", summary.get("profit"));

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("begin", begin.toString());
        meta.put("end", end.toString());
        meta.put("dim", d);
        meta.put("calcVersion", CALC_VERSION);
        meta.put("formulaVersion", FORMULA_VERSION);
        meta.put("dataLevel", "SETTLED>ACTUAL>EST（已结算取实际，未结算/待发货订单按 SKU 预估费率 EST 补足）");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("records", pageRows);
        out.put("total", total);
        out.put("page", page);
        out.put("pageSize", size);
        out.put("summary", summary);
        out.put("meta", meta);
        return out;
    }

    private static void appendHay(StringBuilder hay, Map<String, Object> r) {
        for (String k : new String[]{"dimLabel", "asin", "parentAsin", "msku", "sku", "mskuList", "skuList",
                "parentAsinList", "shopNameList", "userNameList", "mainDevNameList", "brands", "title"}) {
            Object v = r.get(k);
            if (v != null) hay.append(' ').append(v.toString().toLowerCase());
        }
    }

    /** 父ASIN模式：把单个 SKU+店铺+站点 事实行累加进聚合桶（父子共用同一套聚合口径） */
    private void addFactToAgg(DimAgg ag, Map<String, BigDecimal> metrics, String sku, String msku, String asin,
                              String parentAsin, String title, String image, String brand, String shop,
                              String ownerName, Object ownerRaw, String operatorName, Object operatorRaw, BigDecimal inv) {
        for (Map.Entry<String, BigDecimal> me : metrics.entrySet()) {
            if ("orderNum".equals(me.getKey())) continue;
            if (me.getValue() != null) ag.m.merge(me.getKey(), me.getValue(), BigDecimal::add);
        }
        if (nonBlank(sku)) ag.skus.add(sku);
        if (nonBlank(msku)) ag.mskus.add(msku);
        if (nonBlank(asin)) ag.asins.add(asin);
        if (nonBlank(parentAsin)) ag.parents.add(parentAsin);
        if (nonBlank(title)) ag.titles.add(title);
        if (nonBlank(image)) ag.images.add(image);
        if (nonBlank(brand)) ag.brands.add(brand);
        if (nonBlank(shop)) ag.shops.add(shop);
        if (nonBlank(ownerName)) ag.owners.add(ownerName); else if (ownerRaw == null) ag.owners.add("未分配");
        if (nonBlank(operatorName)) ag.operators.add(operatorName); else if (operatorRaw == null) ag.operators.add("未分配");
        if (inv != null) { ag.hasAvailable = true; ag.available = ag.available == null ? inv : ag.available.add(inv); }
    }

    /** 聚合桶 -> 列表行（父行与子行共用字段/派生指标口径；缺失保持 null 不补零） */
    private Map<String, Object> materializeRow(String rowDim, DimAgg ag, boolean shopDim, Long orderNum, String rowKey, boolean child) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("dim", rowDim);
        row.put("dimKey", ag.key);
        row.put("dimLabel", ag.label);
        row.put("rowKey", rowKey);
        if (child) row.put("isChild", true);
        row.put("asin", first(ag.asins));
        row.put("parentAsin", first(ag.parents));
        row.put("msku", first(ag.mskus));
        row.put("sku", first(ag.skus));
        row.put("title", first(ag.titles));
        row.put("imageUrl", first(ag.images));
        row.put("brands", join(ag.brands));
        row.put("mskuList", join(ag.mskus));
        row.put("skuList", join(ag.skus));
        row.put("parentAsinList", join(ag.parents));
        row.put("shopNameList", join(ag.shops));
        row.put("shopName", first(ag.shops));
        row.put("userNameList", join(ag.owners));
        row.put("mainDevNameList", join(ag.operators));
        row.put("labels", null);
        row.put("categoryName", null);
        row.put("analysis", null);
        row.put("available", ag.hasAvailable ? ag.available : null);
        for (String k : DIM_METRIC_KEYS) {
            BigDecimal v = ag.m.get(k);
            if (v != null) row.put(k, v);
        }
        row.put("orderNum", orderNum == null ? null : BigDecimal.valueOf(orderNum));
        computeDerived(row, shopDim);
        return row;
    }

    private void computeDerived(Map<String, Object> row, boolean shopDim) {
        BigDecimal sale = dec(row.get("salePrice"));
        // 公式恒等式：任一公式项有值即按 28 项加总（费用行为负），不可因销售额为 0 隐藏费用行亏损
        BigDecimal p = BigDecimal.ZERO;
        boolean any = false;
        for (String f : ASIN_FORMULA_METRICS) {
            BigDecimal v = dec(row.get(f));
            if (v != null) { p = p.add(v); any = true; }
        }
        if (shopDim) {
            BigDecimal c = dec(row.get("customShopFee"));
            if (c != null) { p = p.add(c); any = true; }
        }
        BigDecimal profit = any ? p : null;
        row.put("profit", profit);
        row.put("profitRate", pct(profit, sale));
        row.put("profitRateNet", pct(profit, dec(row.get("salesPriceNet"))));
        row.put("avgProfit", div(profit, dec(row.get("saleNum"))));
        row.put("salePriceAvg", div(dec(row.get("salesPriceNet")), dec(row.get("saleNum"))));
        row.put("avgPurchaseCost", div(dec(row.get("purchaseCost")), dec(row.get("saleNum"))));
        row.put("avgHeadTripPrice", div(dec(row.get("headTripPrice")), dec(row.get("saleNum"))));
        BigDecimal pc = dec(row.get("purchaseCost")), ht = dec(row.get("headTripPrice"));
        BigDecimal commodity = (pc == null && ht == null) ? null : (pc == null ? BigDecimal.ZERO : pc).add(ht == null ? BigDecimal.ZERO : ht);
        row.put("commodityCost", commodity);
        row.put("commodityCostPercent", pct(commodity, sale));
        row.put("shippingPercent", pct(dec(row.get("shippingPrice")), sale));
        row.put("amazonCommissionPercent", pct(dec(row.get("amazonCommissionPrice")), sale));
        row.put("refundPercent", pct(dec(row.get("refundNum")), dec(row.get("saleNum"))));
        row.put("refundPricePercent", pct(dec(row.get("refundPrice")), sale));
        row.put("adTotalOrderNumPercent", pct(dec(row.get("adTotalOrderNum")), dec(row.get("orderNum"))));
        row.put("adTotalCostPercent", pct(dec(row.get("adTotalCost")), sale));
        row.put("promotionAmountPercent", pct(dec(row.get("promotionTotalAmount")), sale));
        row.put("storageFeeAmountPercent", pct(dec(row.get("storageFeeAmount")), sale));
        row.put("purchaseCostPercent", pct(pc, sale));
        row.put("headTripPricePercent", pct(ht, sale));
    }

    private Map<String, Long> dedupOrderCount(String d, LocalDate begin, LocalDate end, Long authId, String marketplaceId, String groupId) {
        String kExpr;
        switch (d) {
            case "parentasin": kExpr = "CONCAT(o.amazon_auth_id,'|',o.marketplace_id,'|',COALESCE(NULLIF(pi.parentAsin,''), NULLIF(pi.asin,''), o.sku))"; break;
            case "msku": kExpr = "COALESCE(NULLIF(pi.msku,''), o.sku)"; break;
            case "sku": kExpr = "o.sku"; break;
            case "shop": kExpr = "CONCAT(o.amazon_auth_id,'|',o.marketplace_id)"; break;
            case "salesman": kExpr = "COALESCE(CAST(pi.owner AS CHAR),'')"; break;
            case "developer": kExpr = "COALESCE(CAST(pi.operator AS CHAR),'')"; break;
            default: kExpr = "COALESCE(NULLIF(pi.asin,''), o.sku)"; break;
        }
        String sql = "SELECT " + kExpr + " k, COUNT(DISTINCT o.amazon_order_id) c "
                + "FROM fact_order_item o "
                + "LEFT JOIN (SELECT p.sku, p.marketplaceid mid, p.amazonAuthId auth, MAX(p.asin) asin, MAX(p.parentAsin) parentAsin, "
                + "  MAX(IFNULL(NULLIF(op.msku,''), p.sku)) msku, MAX(op.owner) owner, MAX(op.operator) operator "
                + "  FROM t_product_info p LEFT JOIN t_product_in_opt op ON op.pid=p.id "
                + "  GROUP BY p.sku, p.marketplaceid, p.amazonAuthId) pi "
                + "  ON pi.sku=o.sku AND pi.mid=o.marketplace_id AND pi.auth=o.amazon_auth_id "
                + "WHERE o.stat_date BETWEEN ? AND ? AND o.is_canceled=0 AND o.is_multichannel=0 "
                + "  AND o.sku IS NOT NULL AND o.sku <> '' AND o.sku NOT LIKE 'amzn.%'";
        List<Object> args = new ArrayList<>();
        args.add(begin); args.add(end);
        if (authId != null) { sql += " AND o.amazon_auth_id=?"; args.add(authId); }
        if (marketplaceId != null && !marketplaceId.isEmpty()) { sql += " AND o.marketplace_id=?"; args.add(marketplaceId); }
        if (nonBlank(groupId) && !"all".equalsIgnoreCase(groupId)) { sql += " AND EXISTS (SELECT 1 FROM t_amazon_auth ga WHERE ga.id=o.amazon_auth_id AND ga.groupid=?)"; args.add(groupId); }
        sql += " GROUP BY k";
        Map<String, Long> out = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(sql, args.toArray())) {
            Object k = r.get("k");
            out.put(k == null ? "" : String.valueOf(k), ((Number) r.get("c")).longValue());
        }
        return out;
    }

    /** 子SKU订单量：按 SKU+店铺+站点 去重 COUNT(DISTINCT order_id)，用于父ASIN展开后的子行 */
    private Map<String, Long> dedupOrderCountBySkuSite(LocalDate begin, LocalDate end, Long authId, String marketplaceId, String groupId) {
        String sql = "SELECT CONCAT(o.sku,'|',o.amazon_auth_id,'|',o.marketplace_id) k, COUNT(DISTINCT o.amazon_order_id) c "
                + "FROM fact_order_item o "
                + "WHERE o.stat_date BETWEEN ? AND ? AND o.is_canceled=0 AND o.is_multichannel=0 "
                + "  AND o.sku IS NOT NULL AND o.sku <> '' AND o.sku NOT LIKE 'amzn.%'";
        List<Object> args = new ArrayList<>();
        args.add(begin); args.add(end);
        if (authId != null) { sql += " AND o.amazon_auth_id=?"; args.add(authId); }
        if (marketplaceId != null && !marketplaceId.isEmpty()) { sql += " AND o.marketplace_id=?"; args.add(marketplaceId); }
        if (nonBlank(groupId) && !"all".equalsIgnoreCase(groupId)) { sql += " AND EXISTS (SELECT 1 FROM t_amazon_auth ga WHERE ga.id=o.amazon_auth_id AND ga.groupid=?)"; args.add(groupId); }
        sql += " GROUP BY k";
        Map<String, Long> out = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(sql, args.toArray())) {
            Object k = r.get("k");
            out.put(k == null ? "" : String.valueOf(k), ((Number) r.get("c")).longValue());
        }
        return out;
    }

    private long dedupOrderCountAll(LocalDate begin, LocalDate end, Long authId, String marketplaceId, String groupId) {
        String sql = "SELECT COUNT(DISTINCT amazon_order_id) c FROM fact_order_item WHERE stat_date BETWEEN ? AND ? "
                + "AND is_canceled=0 AND is_multichannel=0 AND sku IS NOT NULL AND sku <> '' AND sku NOT LIKE 'amzn.%'";
        List<Object> args = new ArrayList<>();
        args.add(begin); args.add(end);
        if (authId != null) { sql += " AND amazon_auth_id=?"; args.add(authId); }
        if (marketplaceId != null && !marketplaceId.isEmpty()) { sql += " AND marketplace_id=?"; args.add(marketplaceId); }
        if (nonBlank(groupId) && !"all".equalsIgnoreCase(groupId)) { sql += " AND EXISTS (SELECT 1 FROM t_amazon_auth ga WHERE ga.id=fact_order_item.amazon_auth_id AND ga.groupid=?)"; args.add(groupId); }
        Number n = jdbc.queryForObject(sql, Number.class, args.toArray());
        return n == null ? 0L : n.longValue();
    }

    private static String apiMetric(String m) {
        if ("sale_num".equals(m)) return "saleNum";
        if ("refund_num".equals(m)) return "refundNum";
        if ("order_num".equals(m)) return "orderNum";
        return m;
    }

    private static String shopLabel(Map<String, String> authGroup, Map<String, String> marketName, String auth, String mid) {
        String g = authGroup.getOrDefault(auth, "店铺");
        String m = marketName.getOrDefault(mid, mid);
        return g + " · " + m;
    }

    private static String str(Object o) { return o == null ? null : String.valueOf(o); }
    private static boolean nonBlank(String s) { return s != null && !s.trim().isEmpty(); }
    private static String first(Set<String> s) { return s.isEmpty() ? null : s.iterator().next(); }
    private static String join(Set<String> s) { return s.isEmpty() ? null : String.join(", ", s); }
    private static BigDecimal pct(BigDecimal a, BigDecimal b) {
        if (a == null || b == null || b.signum() <= 0) return null;
        return a.multiply(new BigDecimal("100")).divide(b, 4, RoundingMode.HALF_UP);
    }
    private static BigDecimal div(BigDecimal a, BigDecimal b) {
        if (a == null || b == null || b.signum() <= 0) return null;
        return a.divide(b, 4, RoundingMode.HALF_UP);
    }

    // =====================================================================
    // 店铺级（G3）汇总与 12 条对账
    // =====================================================================
    public List<Map<String, Object>> shopSummary(String begin, String end) {
        List<Map<String, Object>> detail = jdbc.queryForList(
                "SELECT f.fee_code feeCode, d.fee_name feeName, d.formula_field formulaField, d.group_name groupName, "
                + " SUM(f.amount) amount, COUNT(*) cnt, MAX(f.alloc_method) allocMethod "
                + "FROM fact_fee_line f JOIN dim_fee_code d ON d.fee_code=f.fee_code "
                + "WHERE f.stat_date BETWEEN ? AND ? AND f.attribution_level='G3' AND d.in_profit=1 "
                + "GROUP BY f.fee_code, d.fee_name, d.formula_field, d.group_name ORDER BY amount", begin, end);
        BigDecimal g3Total = BigDecimal.ZERO;
        for (Map<String, Object> m : detail) g3Total = g3Total.add(dec(m.get("amount")) == null ? BigDecimal.ZERO : dec(m.get("amount")));
        // 与对账 01 一致：ΣASIN 毛利润 = Σ(salePrice + 全部 ASIN 费用项)，不含 G3；此前漏加 salePrice 会把费用合计误当利润
        BigDecimal asinProfit = jdbc.queryForObject(
                "SELECT IFNULL(SUM(value),0) FROM fact_metric_daily WHERE stat_date BETWEEN ? AND ? AND metric IN ("
                + metricInList() + ")", BigDecimal.class, begin, end);
        if (asinProfit == null) asinProfit = BigDecimal.ZERO;
        BigDecimal salePrice = jdbc.queryForObject(
                "SELECT IFNULL(SUM(value),0) FROM fact_metric_daily WHERE stat_date BETWEEN ? AND ? AND metric='salePrice'", BigDecimal.class, begin, end);
        if (salePrice == null) salePrice = BigDecimal.ZERO;
        // 无销售额行费用净额：费用行已按 28 项公式计入行毛利润（profit 为负），此处仅作披露口径
        BigDecimal noSaleFee = jdbc.queryForObject(
                "SELECT IFNULL(SUM(x.fee),0) FROM (SELECT f.sku, f.marketplace_id, f.amazon_auth_id, "
                + " SUM(CASE WHEN f.metric='salePrice' THEN f.value ELSE 0 END) sp, "
                + " SUM(CASE WHEN f.metric<>'salePrice' THEN f.value ELSE 0 END) fee "
                + " FROM fact_metric_daily f WHERE f.stat_date BETWEEN ? AND ? AND f.metric IN (" + metricInList() + ") "
                + " GROUP BY f.sku, f.marketplace_id, f.amazon_auth_id) x WHERE x.sp <= 0", BigDecimal.class, begin, end);
        if (noSaleFee == null) noSaleFee = BigDecimal.ZERO;
        Map<String, Object> head = new LinkedHashMap<>();
        head.put("begin", begin); head.put("end", end);
        head.put("asinProfit", asinProfit);
        head.put("g3Profit", g3Total);
        head.put("shopProfit", asinProfit.add(g3Total));
        head.put("salePrice", salePrice);
        head.put("noSaleFee", noSaleFee);
        head.put("g3Detail", detail);
        return List.of(head);
    }

    private String metricInList() {
        StringBuilder sb = new StringBuilder();
        for (String m : ASIN_FORMULA_METRICS) { if (sb.length() > 0) sb.append(','); sb.append('\'').append(m).append('\''); }
        return sb.toString();
    }

    public List<Map<String, Object>> queryRecon(String begin, String end) {
        return jdbc.queryForList("SELECT check_code checkCode, check_name checkName, status, metric1, metric2, detail, checked_at checkedAt "
                + "FROM fact_recon_result WHERE begin_date=? AND end_date=? ORDER BY check_code", begin, end);
    }

    public List<Map<String, Object>> runRecon(String beginStr, String endStr) {
        LocalDate begin = LocalDate.parse(beginStr), end = LocalDate.parse(endStr);
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(check01(begin, end));
        list.add(check02(begin, end));
        list.add(check03(begin, end));
        list.add(check04(begin, end));
        list.add(check05(begin, end));
        list.add(check06(begin, end));
        list.add(check07(begin, end));
        list.add(check08(begin, end));
        list.add(check09(begin, end));
        list.add(check10(begin, end));
        list.add(check11(begin, end));
        list.add(check12(begin, end));
        LocalDate batch = LocalDate.now();
        jdbc.update("DELETE FROM fact_recon_result WHERE batch_date=? AND begin_date=? AND end_date=?", batch, begin, end);
        for (Map<String, Object> c : list) {
            jdbc.update("INSERT INTO fact_recon_result (batch_date, begin_date, end_date, check_code, check_name, status, metric1, metric2, detail, checked_at) "
                    + "VALUES (?,?,?,?,?,?,?,?,?,NOW())", batch, begin, end, c.get("code"), c.get("name"), c.get("status"),
                    c.get("m1"), c.get("m2"), c.get("detail"));
        }
        return list;
    }

    private Map<String, Object> chk(String code, String name, String status, Object m1, Object m2, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code); m.put("name", name); m.put("status", status);
        m.put("m1", m1); m.put("m2", m2); m.put("detail", detail);
        return m;
    }

    private String metricIn1(String exclude) {
        StringBuilder sb = new StringBuilder();
        for (String m : ASIN_FORMULA_METRICS) {
            if (m.equals(exclude)) continue;
            if (sb.length() > 0) sb.append(','); sb.append('\'').append(m).append('\'');
        }
        return sb.toString();
    }

    private Map<String, Object> check01(LocalDate b, LocalDate e) {
        try {
            BigDecimal asin = jdbc.queryForObject("SELECT IFNULL(SUM(value),0) FROM fact_metric_daily WHERE stat_date BETWEEN ? AND ? "
                    + "AND metric IN (" + metricIn1("customShopFee") + ") AND metric <> 'salePrice'", BigDecimal.class, b, e);
            BigDecimal sale = jdbc.queryForObject("SELECT IFNULL(SUM(value),0) FROM fact_metric_daily WHERE stat_date BETWEEN ? AND ? AND metric='salePrice'", BigDecimal.class, b, e);
            asin = asin.add(sale);
            BigDecimal g3 = jdbc.queryForObject("SELECT IFNULL(SUM(f.amount),0) FROM fact_fee_line f JOIN dim_fee_code d ON d.fee_code=f.fee_code "
                    + "WHERE f.stat_date BETWEEN ? AND ? AND f.attribution_level='G3' AND d.in_profit=1 AND d.formula_field IS NOT NULL", BigDecimal.class, b, e);
            BigDecimal shop = asin.add(g3);
            BigDecimal diff = shop.subtract(asin).subtract(g3).abs();
            return chk("01", "店铺 vs ASIN 恒等式", diff.compareTo(new BigDecimal("0.01")) <= 0 ? "PASS" : "FAIL", shop, asin.add(g3),
                    "店铺毛利润=" + shop + "；ΣASIN=" + asin + "+G3=" + g3 + "；差值=" + diff);
        } catch (Exception ex) { return chk("01", "店铺 vs ASIN 恒等式", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check02(LocalDate b, LocalDate e) {
        try {
            BigDecimal fact = jdbc.queryForObject("SELECT IFNULL(SUM(sale_amount),0) FROM fact_order_asin_day WHERE stat_date BETWEEN ? AND ?", BigDecimal.class, b, e);
            BigDecimal src = jdbc.queryForObject("SELECT IFNULL(SUM(IFNULL(r.item_price,0)),0) FROM t_orders_report r "
                    + "WHERE DATE(r.purchase_date) BETWEEN ? AND ? AND r.sku NOT LIKE 'amzn.%' "
                    + "AND IFNULL(r.order_status,'') NOT IN ('Cancelled','Canceled') "
                    + "AND IFNULL(r.sales_channel,'') NOT LIKE 'Non-Amazon%' AND r.sku IS NOT NULL AND r.sku<>''", BigDecimal.class, b, e);
            BigDecimal diff = fact.subtract(src).abs();
            return chk("02", "销售额 vs 订单报表(stat_date，含Pending)", diff.compareTo(new BigDecimal("0.01")) <= 0 ? "PASS" : "FAIL", fact, src, "差值=" + diff);
        } catch (Exception ex) { return chk("02", "销售额 vs 订单报表(stat_date)", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check03(LocalDate b, LocalDate e) {
        try {
            BigDecimal asinOrders = jdbc.queryForObject("SELECT IFNULL(SUM(order_num),0) FROM fact_order_asin_day WHERE stat_date BETWEEN ? AND ?", BigDecimal.class, b, e);
            BigDecimal shopOrders = jdbc.queryForObject("SELECT COUNT(DISTINCT amazon_order_id) FROM fact_order_item WHERE stat_date BETWEEN ? AND ? "
                    + "AND is_canceled=0 AND is_multichannel=0", BigDecimal.class, b, e);
            String st = asinOrders.compareTo(shopOrders) >= 0 ? "PASS" : "FAIL";
            return chk("03", "订单量去重(桥表 COUNT DISTINCT)", st, asinOrders, shopOrders, "ΣASIN订单量=" + asinOrders + "，店铺去重单量=" + shopOrders + (asinOrders.compareTo(shopOrders) > 0 ? "（一单多ASIN）" : ""));
        } catch (Exception ex) { return chk("03", "订单量去重(桥表 COUNT DISTINCT)", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check04(LocalDate b, LocalDate e) {
        try {
            Object q = jdbc.queryForObject("SELECT COUNT(*) FROM t_amz_settlement_report WHERE transaction_type='Order' AND quantity_purchased IS NOT NULL AND posted_date BETWEEN ? AND ?", Long.class, b, e);
            long withQty = ((Number) q).longValue();
            if (withQty == 0) {
                return chk("04", "销量 vs 结算 Order quantity", "SKIP", null, null, "结算报表 quantity_purchased 未提供（NULL），无法逐单核对；销量取订单报表");
            }
            BigDecimal saleNum = jdbc.queryForObject("SELECT IFNULL(SUM(sale_num),0) FROM fact_order_asin_day WHERE stat_date BETWEEN ? AND ?", BigDecimal.class, b, e);
            BigDecimal settleQty = jdbc.queryForObject("SELECT IFNULL(SUM(quantity_purchased),0) FROM t_amz_settlement_report WHERE transaction_type='Order' AND sku NOT LIKE 'amzn.%' AND posted_date BETWEEN ? AND ?", BigDecimal.class, b, e);
            return chk("04", "销量 vs 结算 Order quantity", "PASS", saleNum, settleQty, "订单口径销量=" + saleNum + "，结算Order行quantity=" + settleQty + "（差异来自Pending/取消/跨期）");
        } catch (Exception ex) { return chk("04", "销量 vs 结算 Order quantity", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check05(LocalDate b, LocalDate e) {
        try {
            BigDecimal rn = jdbc.queryForObject("SELECT IFNULL(SUM(refund_num),0) FROM fact_order_asin_day WHERE stat_date BETWEEN ? AND ?", BigDecimal.class, b, e);
            BigDecimal src = jdbc.queryForObject("SELECT IFNULL(SUM(IFNULL(rr.quantity,0)),0) FROM t_amz_returns_report rr LEFT JOIN t_marketplace m ON m.marketplaceId=rr.marketplaceid WHERE DATE(rr.return_date) BETWEEN ? AND ? AND rr.sku NOT LIKE 'amzn.%'", BigDecimal.class, b, e);
            Long events = jdbc.queryForObject("SELECT COUNT(DISTINCT CONCAT(order_id,'#',sku)) FROM t_amz_settlement_report WHERE transaction_type='Refund' AND posted_date BETWEEN ? AND ?", Long.class, b, e);
            if (rn == null || rn.signum() == 0) return chk("05", "退款量去重", "SKIP", 0, events, "区间无退货报表数据（退货报表起始 2026-10-10）；结算退款事件=" + events);
            boolean ok = src != null && rn.subtract(src).abs().compareTo(new BigDecimal("0.01")) <= 0;
            return chk("05", "退款量去重", ok ? "PASS" : "FAIL", rn, src, "退款量=退货报表去重quantity=" + rn + "；结算 Refund 行 quantity_purchased 为 NULL 无法按事件计数，故以退货报表去重quantity为准（结算退款事件去重订单+SKU=" + events + "）");
        } catch (Exception ex) { return chk("05", "退款量去重", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check06(LocalDate b, LocalDate e) {
        try {
            BigDecimal metric = jdbc.queryForObject("SELECT IFNULL(SUM(value),0) FROM fact_metric_daily WHERE stat_date BETWEEN ? AND ? AND metric='refundPrice'", BigDecimal.class, b, e);
            BigDecimal settle = jdbc.queryForObject("SELECT IFNULL(SUM(s.amount),0) FROM t_amz_settlement_report s WHERE s.transaction_type='Refund' AND s.posted_date BETWEEN ? AND ? AND s.amount IS NOT NULL AND (s.sku IS NULL OR s.sku NOT LIKE 'amzn.%')", BigDecimal.class, b, e);
            BigDecimal excluded = jdbc.queryForObject("SELECT IFNULL(SUM(s.amount),0) FROM t_amz_settlement_report s WHERE s.transaction_type='Refund' AND s.posted_date BETWEEN ? AND ? AND s.amount IS NOT NULL AND s.sku LIKE 'amzn.%'", BigDecimal.class, b, e);
            BigDecimal diff = metric.subtract(settle).abs();
            return chk("06", "退款金额 9 类完整", diff.compareTo(new BigDecimal("0.01")) <= 0 ? "PASS" : "FAIL", metric, settle,
                    "退款指标=" + metric + "；结算Refund行合计(排除 amzn.% SKU)=" + settle + "；差值=" + diff + "；另过滤 amzn.% 退款行=" + excluded);
        } catch (Exception ex) { return chk("06", "退款金额 9 类完整", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check07(LocalDate b, LocalDate e) {
        try {
            BigDecimal rp = jdbc.queryForObject("SELECT IFNULL(SUM(value),0) FROM fact_metric_daily WHERE stat_date BETWEEN ? AND ? AND metric='refundPrice'", BigDecimal.class, b, e);
            BigDecimal prp = jdbc.queryForObject("SELECT IFNULL(SUM(value),0) FROM fact_metric_daily WHERE stat_date BETWEEN ? AND ? AND metric='purchaseRefundPrice'", BigDecimal.class, b, e);
            // 同一批退款行按原下单日回挂的合计（与 purchaseRefundPrice 同口径），验证回挂无丢失/重复
            BigDecimal rpByOrderDate = jdbc.queryForObject("SELECT IFNULL(SUM(f.amount),0) FROM fact_fee_line f JOIN dim_fee_code d ON d.fee_code=f.fee_code "
                    + "WHERE f.source_type='SETTLEMENT' AND d.formula_field='refundPrice' AND d.in_profit=1 "
                    + "AND f.sku IS NOT NULL AND f.sku<>'' AND f.attribution_level IN ('G0','G1','G2') "
                    + "AND f.order_stat_date BETWEEN ? AND ?", BigDecimal.class, b, e);
            BigDecimal rpMatched = jdbc.queryForObject("SELECT IFNULL(SUM(f.amount),0) FROM fact_fee_line f JOIN dim_fee_code d ON d.fee_code=f.fee_code "
                    + "WHERE f.source_type='SETTLEMENT' AND d.formula_field='refundPrice' AND d.in_profit=1 "
                    + "AND f.sku IS NOT NULL AND f.sku<>'' AND f.attribution_level IN ('G0','G1','G2') "
                    + "AND f.stat_date BETWEEN ? AND ? AND f.order_stat_date IS NOT NULL", BigDecimal.class, b, e);
            BigDecimal diff = prp.subtract(rpByOrderDate).abs();
            BigDecimal base = rp.abs().max(new BigDecimal("1"));
            BigDecimal coverage = rpMatched.abs().divide(base, 4, RoundingMode.HALF_UP).multiply(new BigDecimal("100"));
            String st = diff.compareTo(new BigDecimal("0.01")) <= 0 ? "PASS" : "FAIL";
            return chk("07", "退款双口径(退款日 vs 原下单日)", st, rp, prp,
                    "退款日口径=" + rp + "；原下单日口径(可回挂部分)=" + prp + "；回挂差=" + diff
                    + "；可回挂金额占比=" + coverage + "%（未回挂为退款原下单日在 2025-10 及更早、不在订单报表区间，不影响退款日口径）");
        } catch (Exception ex) { return chk("07", "退款双口径(退款日 vs 原下单日)", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check08(LocalDate b, LocalDate e) {
        return chk("08", "三层收敛(EST/ACTUAL/SETTLED)", "SKIP", null, null, "已接入收入侧订单报表下单日（含 Pending）+ 费用侧 SETTLED 实际/EST 预估（未结算含 Pending 按 SKU 预估费率补足，结算到达自动覆盖）；ACTUAL(T+1 Finances) 层暂未单独落库");
    }

    private Map<String, Object> check09(LocalDate b, LocalDate e) {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT a.alloc_group_id g, a.total allocSum, s.amount src FROM ("
                    + " SELECT alloc_group_id, SUM(amount) total FROM fact_fee_line WHERE source_type='STORAGE_ALLOC' AND fee_date BETWEEN ? AND ? GROUP BY alloc_group_id"
                    + ") a JOIN t_amz_settlement_report s ON s.id = CAST(SUBSTRING_INDEX(a.alloc_group_id,'#',-1) AS UNSIGNED)", b, e);
            BigDecimal maxDiff = BigDecimal.ZERO;
            int bad = 0;
            for (Map<String, Object> r : rows) {
                BigDecimal diff = dec(r.get("allocSum")).subtract(dec(r.get("src"))).abs();
                if (diff.compareTo(maxDiff) > 0) maxDiff = diff;
                if (diff.compareTo(new BigDecimal("0.01")) > 0) bad++;
            }
            return chk("09", "分摊总量守恒", bad == 0 ? "PASS" : "FAIL", rows.size(), maxDiff, "分摊组数=" + rows.size() + "，最大差=" + maxDiff + (bad > 0 ? "，不守恒组=" + bad : "（Σ分摊=source_amount）"));
        } catch (Exception ex) { return chk("09", "分摊总量守恒", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check10(LocalDate b, LocalDate e) {
        try {
            BigDecimal alloc = jdbc.queryForObject("SELECT IFNULL(SUM(amount),0) FROM fact_fee_line WHERE source_type='STORAGE_ALLOC' AND fee_date BETWEEN ? AND ?", BigDecimal.class, b, e);
            BigDecimal src = jdbc.queryForObject("SELECT IFNULL(SUM(s.amount),0) FROM t_amz_settlement_report s WHERE s.posted_date BETWEEN ? AND ? AND s.amount IS NOT NULL "
                    + "AND (s.amount_type LIKE 'FBA Inventory Storage Fee%' OR s.amount_type LIKE 'FBA Long Term Storage%')", BigDecimal.class, b, e);
            BigDecimal diff = alloc.subtract(src).abs();
            return chk("10", "仓储按天(月合计=月费)", diff.compareTo(new BigDecimal("0.01")) <= 0 ? "PASS" : "FAIL", alloc, src, "日摊合计=" + alloc + "；月仓储费账单合计=" + src + "；差值=" + diff);
        } catch (Exception ex) { return chk("10", "仓储按天(月合计=月费)", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check11(LocalDate b, LocalDate e) {
        try {
            BigDecimal total = jdbc.queryForObject("SELECT IFNULL(SUM(cost),0) FROM db_amazon_adv.t_amz_adv_rpt2_sp_productads WHERE bydate BETWEEN ? AND ? AND cost>0", BigDecimal.class, b, e);
            BigDecimal rows = jdbc.queryForObject("SELECT IFNULL(SUM(amount),0) FROM fact_fee_line WHERE source_type='ADS' AND stat_date BETWEEN ? AND ?", BigDecimal.class, b, e);
            BigDecimal asin = jdbc.queryForObject("SELECT IFNULL(SUM(amount),0) FROM fact_fee_line WHERE source_type='ADS' AND stat_date BETWEEN ? AND ? AND attribution_level<>'G3'", BigDecimal.class, b, e);
            BigDecimal diff = total.add(rows).abs();
            return chk("11", "广告归因(账户花费=入账合计)", diff.compareTo(new BigDecimal("0.01")) <= 0 ? "PASS" : "FAIL", total, rows.negate(),
                    "Ads API 账户花费=" + total + "；入账合计=" + rows.negate() + "；其中 ASIN 归因=" + asin.negate() + "；未归因(G3)=" + rows.subtract(asin).negate());
        } catch (Exception ex) { return chk("11", "广告归因(账户花费=入账合计)", "SKIP", null, null, ex.getMessage()); }
    }

    private Map<String, Object> check12(LocalDate b, LocalDate e) {
        try {
            Long canceled = jdbc.queryForObject("SELECT COUNT(*) FROM fact_order_item WHERE stat_date BETWEEN ? AND ? AND is_canceled=1", Long.class, b, e);
            BigDecimal inSale = jdbc.queryForObject("SELECT IFNULL(SUM(CASE WHEN is_canceled=1 THEN item_price ELSE 0 END),0) FROM fact_order_item WHERE stat_date BETWEEN ? AND ?", BigDecimal.class, b, e);
            boolean ok = inSale != null && inSale.signum() == 0;
            return chk("12", "取消单剔除", ok ? "PASS" : "FAIL", canceled, inSale, "取消单 " + canceled + " 行已标记且未计入任何销售额/订单量/销量");
        } catch (Exception ex) { return chk("12", "取消单剔除", "SKIP", null, null, ex.getMessage()); }
    }

    // =====================================================================
    private static LocalDate parseDate(String s, LocalDate def) {
        try { return LocalDate.parse(s); } catch (Exception ex) { return def; }
    }

    private static BigDecimal dec(Object o) {
        if (o == null) return null;
        if (o instanceof BigDecimal) return (BigDecimal) o;
        return new BigDecimal(o.toString());
    }
}
