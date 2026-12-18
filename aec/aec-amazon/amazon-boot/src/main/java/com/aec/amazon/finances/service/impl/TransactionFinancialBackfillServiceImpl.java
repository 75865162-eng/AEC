package com.aec.amazon.finances.service.impl;

import com.aec.amazon.auth.pojo.entity.AmazonAuthority;
import com.aec.amazon.auth.service.IAmazonAuthorityService;
import com.aec.amazon.finances.mapper.AmazonSettlementOpenMapper;
import com.aec.amazon.finances.mapper.TransactionReportMapper;
import com.aec.amazon.finances.pojo.entity.AmazonSettlementOpen;
import com.aec.amazon.finances.pojo.entity.TransactionReport;
import com.aec.amazon.finances.service.ITransactionFinancialBackfillService;
import com.aec.common.ThreadSafeSimpleDateFormat;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 交易明细回填实现。
 *
 * 数据源：t_amz_settlement_open（Finances API listFinancialEvents 逐笔事件，真实数据）。
 * 目标表：t_amz_transaction_report（前端交易明细页读取的宽表）。
 * 聚合键：auth + 站点 + 订单 + SKU + 交易日期 + 结算ID + 事件类型。
 *
 * 幂等：回填前按 auth + [日期区间] 删除目标表旧行，再从逐笔源重新聚合写入。
 * 禁止补零/估算：只映射真实存在的 ftype；未知 ftype 计入 other，不丢弃金额，保证总额守恒。
 */
@Service
public class TransactionFinancialBackfillServiceImpl implements ITransactionFinancialBackfillService {

    @Resource
    AmazonSettlementOpenMapper settlementOpenMapper;
    @Resource
    TransactionReportMapper transactionReportMapper;
    @Resource
    IAmazonAuthorityService amazonAuthorityService;

    private static final SimpleDateFormat DAY_FMT = new ThreadSafeSimpleDateFormat("yyyy-MM-dd");

    /** ftype -> 宽表列。未列出的合法 ftype 计入 other，避免金额丢失。 */
    private static final Map<String, String> FEE_TO_COL = new HashMap<String, String>();
    static {
        FEE_TO_COL.put("Principal", "productSales");            // 产品销售本金
        FEE_TO_COL.put("Tax", "productSalesTax");               // 销售税
        FEE_TO_COL.put("ShippingCharge", "shippingCredits");    // 运费
        FEE_TO_COL.put("ShippingTax", "shippingCreditsTax");
        FEE_TO_COL.put("GiftWrap", "giftwrapCredits");
        FEE_TO_COL.put("GiftWrapTax", "giftwrapCreditsTax");
        FEE_TO_COL.put("PromotionMetaDataDefinitionValue", "promotionalRebates");
        FEE_TO_COL.put("Commission", "sellingFees");            // 销售佣金
        FEE_TO_COL.put("RefundCommission", "sellingFees");
        FEE_TO_COL.put("FBAPerUnitFulfillmentFee", "fbaFees");  // FBA 配送费
        FEE_TO_COL.put("FBAFee", "fbaFees");
        FEE_TO_COL.put("MarketplaceFacilitatorTax-Principal", "marketplaceWithheldTax");
        FEE_TO_COL.put("MarketplaceFacilitatorTax-Shipping", "marketplaceWithheldTax");
        FEE_TO_COL.put("MarketplaceFacilitatorTax-Other", "marketplaceWithheldTax");
        FEE_TO_COL.put("TaxesWithheld", "marketplaceWithheldTax");
        FEE_TO_COL.put("TaxWithheld", "marketplaceWithheldTax");
    }
    /** 解析噪声（objectToMap 递归产生的属性名），不是真实费用科目，跳过。 */
    private static final Set<String> IGNORE_FTYPE = new HashSet<String>(Arrays.asList(
        "baseValue:Charge", "transactionValue:Charge", "taxValue:Charge", "Charge", "Amount"
    ));

    @Override
    public String backfill(String start, String end, String authId) {
        Date startDate = parseDay(start);
        Date endDateExclusive = addDays(parseDay(end), 1); // 含 end 当天
        if (startDate == null || endDateExclusive == null) {
            return "日期格式错误，需 yyyy-MM-dd";
        }

        List<AmazonAuthority> auths;
        if (authId != null && !authId.trim().isEmpty()) {
            AmazonAuthority a = amazonAuthorityService.getById(authId);
            auths = a == null ? new ArrayList<AmazonAuthority>() : Collections.singletonList(a);
        } else {
            auths = amazonAuthorityService.getAllAuth();
        }

        int totalRead = 0, totalWrite = 0;
        StringBuilder sb = new StringBuilder();
        for (AmazonAuthority auth : auths) {
            LambdaQueryWrapper<AmazonSettlementOpen> q = new LambdaQueryWrapper<AmazonSettlementOpen>()
                    .eq(AmazonSettlementOpen::getAmazonauthid, auth.getId())
                    .ge(AmazonSettlementOpen::getPostedDate, startDate)
                    .lt(AmazonSettlementOpen::getPostedDate, endDateExclusive);
            List<AmazonSettlementOpen> rows = settlementOpenMapper.selectList(q);
            totalRead += rows.size();

            // 幂等：删除该 auth 在该日期区间的旧宽表行
            LambdaQueryWrapper<TransactionReport> del = new LambdaQueryWrapper<TransactionReport>()
                    .eq(TransactionReport::getAmazonauthid, auth.getId())
                    .ge(TransactionReport::getDateTime, startDate)
                    .lt(TransactionReport::getDateTime, endDateExclusive);
            transactionReportMapper.delete(del);

            // 按业务键聚合
            Map<String, TransactionReport> grouped = new LinkedHashMap<String, TransactionReport>();
            for (AmazonSettlementOpen r : rows) {
                if (r.getFtype() == null || IGNORE_FTYPE.contains(r.getFtype())) continue;
                String key = String.join("|",
                        nz(r.getMarketplaceName()), nz(r.getAmazonOrderId()), nz(r.getOrderItemId()),
                        nz(r.getSku()), String.valueOf(r.getPostedDate()), nz(r.getSettlementId()), nz(r.getEventType()));
                TransactionReport tr = grouped.get(key);
                if (tr == null) {
                    tr = newRow(auth, r);
                    grouped.put(key, tr);
                }
                applyFee(tr, r.getFtype(), r.getAmount());
                tr.setTotal(nvl(tr.getTotal()).add(r.getAmount() == null ? BigDecimal.ZERO : r.getAmount()));
            }

            List<TransactionReport> batch = new ArrayList<TransactionReport>(grouped.values());
            int written = 0;
            for (int i = 0; i < batch.size(); i += 500) {
                List<TransactionReport> part = batch.subList(i, Math.min(i + 500, batch.size()));
                transactionReportMapper.insertBatch(part);
                written += part.size();
            }
            totalWrite += written;
            sb.append("auth=").append(auth.getId()).append(" 读取").append(rows.size())
              .append(" 聚合写入").append(written).append("; ");
        }
        String msg = "回填完成 " + start + "~" + end + "：读取逐笔" + totalRead + "行，聚合写入" + totalWrite + "行。" + sb;
        System.out.println("[交易明细回填] " + msg);
        return msg;
    }

    private TransactionReport newRow(AmazonAuthority auth, AmazonSettlementOpen r) {
        TransactionReport tr = new TransactionReport();
        tr.setAmazonauthid(auth.getId());
        tr.setMarketplace(nz(r.getMarketplaceName()));
        tr.setDateTime(r.getPostedDate());
        tr.setSettlementId(r.getSettlementId());
        tr.setOrderId(r.getAmazonOrderId());
        tr.setSku(r.getSku());
        tr.setQuantity(r.getQuantity());
        tr.setTransactionType(r.getEventType());
        tr.setFulfillment(r.getFulfillment());
        tr.setCreatetime(new Date());
        tr.setOpttime(new Date());
        return tr;
    }

    /** 把逐笔 ftype 金额累加到宽表对应列；未知合法 ftype 计入 other，保证金额守恒。 */
    private void applyFee(TransactionReport tr, String ftype, BigDecimal amount) {
        if (amount == null) return;
        String col = FEE_TO_COL.get(ftype);
        if (col == null) {
            tr.setOther(nvl(tr.getOther()).add(amount));
            return;
        }
        if ("productSales".equals(col)) tr.setProductSales(nvl(tr.getProductSales()).add(amount));
        else if ("productSalesTax".equals(col)) tr.setProductSalesTax(nvl(tr.getProductSalesTax()).add(amount));
        else if ("shippingCredits".equals(col)) tr.setShippingCredits(nvl(tr.getShippingCredits()).add(amount));
        else if ("shippingCreditsTax".equals(col)) tr.setShippingCreditsTax(nvl(tr.getShippingCreditsTax()).add(amount));
        else if ("giftwrapCredits".equals(col)) tr.setGiftwrapCredits(nvl(tr.getGiftwrapCredits()).add(amount));
        else if ("giftwrapCreditsTax".equals(col)) tr.setGiftwrapCreditsTax(nvl(tr.getGiftwrapCreditsTax()).add(amount));
        else if ("promotionalRebates".equals(col)) tr.setPromotionalRebates(nvl(tr.getPromotionalRebates()).add(amount));
        else if ("sellingFees".equals(col)) tr.setSellingFees(nvl(tr.getSellingFees()).add(amount));
        else if ("fbaFees".equals(col)) tr.setFbaFees(nvl(tr.getFbaFees()).add(amount));
        else if ("marketplaceWithheldTax".equals(col)) tr.setMarketplaceWithheldTax(nvl(tr.getMarketplaceWithheldTax()).add(amount));
    }

    private static BigDecimal nvl(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
    private static String nz(String s) { return s == null ? "" : s; }

    private static Date parseDay(String s) {
        if (s == null) return null;
        try { return DAY_FMT.parse(s); } catch (Exception e) { return null; }
    }
    private static Date addDays(Date d, int n) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        c.add(Calendar.DAY_OF_MONTH, n);
        return c.getTime();
    }
}
