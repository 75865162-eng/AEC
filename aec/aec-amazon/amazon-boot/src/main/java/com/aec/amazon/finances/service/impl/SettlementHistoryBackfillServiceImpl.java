package com.aec.amazon.finances.service.impl;

import com.aec.amazon.auth.pojo.entity.AmazonAuthority;
import com.aec.amazon.auth.service.IAmazonAuthorityService;
import com.aec.amazon.auth.service.impl.ApiBuildService;
import com.aec.amazon.finances.service.ISettlementHistoryBackfillService;
import com.amazon.spapi.SellingPartnerAPIAA.LWAException;
import com.amazon.spapi.api.FinancesApi;
import com.amazon.spapi.client.ApiException;
import com.amazon.spapi.model.finances.*;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.threeten.bp.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 历史结算流水回补（Finances API v0 listFinancialEventGroups + listFinancialEventsByGroupId）。
 *
 * <p>只负责"采集"：把近一年的财务事件组与逐笔事件原样落到 staging 表
 * {@code t_amz_settlement_history_event}，并把每组的合计与 Amazon 组总额对照落在
 * {@code t_amz_settlement_history_group}。映射到 {@code t_amz_settlement_report} 由独立
 * 映射表 {@code t_amz_settlement_history_map} + SQL 完成，便于核对与反复修正，不猜测字段。</p>
 */
@Service
public class SettlementHistoryBackfillServiceImpl implements ISettlementHistoryBackfillService {

    private static final Logger log = LoggerFactory.getLogger(SettlementHistoryBackfillServiceImpl.class);

    private static final String INSERT_EVENT_SQL =
            "INSERT INTO t_amz_settlement_history_event (amazon_auth_id, group_id, event_type, component, ftype, amount, currency, "
            + "order_id, order_item_id, sku, quantity, marketplace_name, posted_at_utc, posted_at_local, posted_date) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final long API_INTERVAL_MS = 1600L;

    private static final DateTimeFormatter DATE_TIME_SPACE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Resource
    private ApiBuildService apiBuildService;
    @Resource
    private IAmazonAuthorityService amazonAuthorityService;
    @Resource
    private JdbcTemplate jdbc;

    private final AtomicBoolean running = new AtomicBoolean(false);

    // ------------------------------------------------------------------
    // 对外入口
    // ------------------------------------------------------------------

    @Override
    public Map<String, Object> startJob(String begin, String end, String authId) {
        Map<String, Object> res = new LinkedHashMap<>();
        LocalDate b, e;
        try {
            b = LocalDate.parse(begin);
            e = LocalDate.parse(end);
        } catch (Exception ex) {
            throw new IllegalArgumentException("日期格式需 yyyy-MM-dd");
        }
        if (e.isBefore(b)) {
            throw new IllegalArgumentException("end 不能早于 begin");
        }
        if (!running.compareAndSet(false, true)) {
            res.put("started", false);
            res.put("message", "已有回补任务在执行，请先查询进度");
            res.put("jobId", latestJobId());
            return res;
        }
        final Long authFilter = (authId == null || authId.trim().isEmpty()) ? null : Long.valueOf(authId.trim());
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO t_amz_settlement_history_job (amazon_auth_id, begin_date, end_date, status, started_at, updated_at) "
                    + "VALUES (?,?,?,'RUNNING',NOW(),NOW())", Statement.RETURN_GENERATED_KEYS);
            if (authFilter == null) ps.setNull(1, Types.BIGINT); else ps.setLong(1, authFilter);
            ps.setDate(2, java.sql.Date.valueOf(b));
            ps.setDate(3, java.sql.Date.valueOf(e));
            return ps;
        }, kh);
        final long jobId = kh.getKey().longValue();
        new Thread(() -> {
            try {
                runJob(jobId, b, e, authFilter);
            } catch (Throwable t) {
                log.error("[结算历史回补] job=" + jobId + " 异常", t);
                updateJob(jobId, "FAILED", 0, 0, 0, 0, "异常: " + describe(t));
            } finally {
                running.set(false);
            }
        }, "settlement-history-backfill-" + jobId).start();
        res.put("started", true);
        res.put("jobId", jobId);
        return res;
    }

    @Override
    public Map<String, Object> jobStatus(Long id) {
        Long jid = id != null ? id : latestJobId();
        if (jid == null) return null;
        List<Map<String, Object>> list = jdbc.queryForList("SELECT * FROM t_amz_settlement_history_job WHERE id=?", jid);
        return list.isEmpty() ? null : list.get(0);
    }

    @Override
    public Map<String, Object> convert(String authId, String cutoff) {
        Map<String, Object> res = new LinkedHashMap<>();
        String cut = (cutoff == null || cutoff.trim().isEmpty()) ? "2026-10-23" : cutoff.trim();
        LocalDate cutDate;
        try {
            cutDate = LocalDate.parse(cut);
        } catch (Exception ex) {
            throw new IllegalArgumentException("cutoff 格式需 yyyy-MM-dd");
        }
        Long authFilter = (authId == null || authId.trim().isEmpty()) ? null : Long.valueOf(authId.trim());
        // 合成 settlement_id：0xF + group_id MD5 前15位十六进制，落在超大 unsigned 区间，与真实结算单号（~1e10）不冲突
        String synthId = "CONV(CONCAT('F', SUBSTR(MD5(e.group_id), 1, 15)), 16, 10)";
        int deleted;
        if (authFilter == null) {
            deleted = jdbc.update("DELETE FROM t_amz_settlement_report WHERE posted_date < ? AND settlement_id > 1000000000000000000", cutDate);
        } else {
            deleted = jdbc.update("DELETE FROM t_amz_settlement_report WHERE amazonAuthId=? AND posted_date < ? AND settlement_id > 1000000000000000000", authFilter, cutDate);
        }
        String insertSql = "INSERT INTO t_amz_settlement_report "
                + "(id, settlement_id, currency, transaction_type, order_id, merchant_order_id, adjustment_id, shipment_id, marketplace_name, "
                + " amount_type, amount_description, amount, fulfillment_id, posted_date, posted_date_time, posted_date_time_utc, "
                + " order_item_code, merchant_order_item_id, merchant_adjustment_item_id, sku, quantity_purchased, promotion_id, amazonAuthId) "
                + "SELECT uuid_short(), " + synthId + ", LEFT(e.currency,5), m.tx_type, LEFT(e.order_id,40), LEFT(e.order_id,40), '', '', LEFT(e.marketplace_name,40), "
                + " LEFT(m.amount_type,40), LEFT(m.amount_description,100), e.amount, '', e.posted_date, e.posted_at_local, e.posted_at_utc, "
                + " LEFT(e.order_item_id,16), '', '', LEFT(e.sku,50), e.quantity, '', e.amazon_auth_id "
                + "FROM t_amz_settlement_history_event e "
                + "JOIN t_amz_settlement_history_map m ON m.event_type=e.event_type AND m.component=e.component AND m.ftype=e.ftype "
                + "WHERE e.posted_date < ? AND e.amount IS NOT NULL AND e.amount <> 0 "
                + "  AND e.currency IN ('USD','CAD','MXN') AND IFNULL(e.marketplace_name,'') <> '' "
                + "  AND IFNULL(m.tx_type,'') <> '' AND m.tx_type <> 'IGNORE' "
                + (authFilter == null ? "" : "  AND e.amazon_auth_id = ? ");
        int inserted = authFilter == null ? jdbc.update(insertSql, cutDate) : jdbc.update(insertSql, cutDate, authFilter);
        // 未映射清单（仅统计应入账的 USD/CAD/MXN 事件），便于补齐映射表
        String unmappedSql = "SELECT e.event_type, e.component, e.ftype, COUNT(*) c, ROUND(SUM(e.amount),2) s "
                + "FROM t_amz_settlement_history_event e "
                + "LEFT JOIN t_amz_settlement_history_map m ON m.event_type=e.event_type AND m.component=e.component AND m.ftype=e.ftype "
                + "WHERE e.posted_date < ? AND e.amount IS NOT NULL AND e.amount <> 0 "
                + "  AND e.currency IN ('USD','CAD','MXN') AND IFNULL(e.marketplace_name,'') <> '' "
                + "  AND m.event_type IS NULL "
                + (authFilter == null ? "" : "  AND e.amazon_auth_id = ? ")
                + "GROUP BY e.event_type, e.component, e.ftype ORDER BY c DESC";
        List<Map<String, Object>> unmapped = authFilter == null
                ? jdbc.queryForList(unmappedSql, cutDate)
                : jdbc.queryForList(unmappedSql, cutDate, authFilter);
        res.put("cutoff", cut);
        res.put("deleted", deleted);
        res.put("inserted", inserted);
        res.put("unmappedVariants", unmapped.size());
        res.put("unmapped", unmapped);
        return res;
    }

    private Long latestJobId() {
        try {
            return jdbc.queryForObject("SELECT MAX(id) FROM t_amz_settlement_history_job", Long.class);
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // 任务主体
    // ------------------------------------------------------------------

    private void runJob(long jobId, LocalDate begin, LocalDate end, Long authFilter) {
        long pages = 0;
        long rows = 0;
        int groupsDone = 0;
        int groupsTotal = 0;
        try {
            List<AmazonAuthority> auths = new ArrayList<>();
            if (authFilter != null) {
                AmazonAuthority a = amazonAuthorityService.getById(authFilter);
                if (a != null) auths.add(a);
            } else {
                List<AmazonAuthority> all = amazonAuthorityService.getAllAuth();
                if (all != null) auths.addAll(all);
            }
            OffsetDateTime startedAfter = OffsetDateTime.parse(begin.minusDays(45).toString() + "T00:00:00Z");
            OffsetDateTime startedBefore = OffsetDateTime.parse(end.plusDays(2).toString() + "T00:00:00Z");
            OffsetDateTime nowUtc = OffsetDateTime.now(org.threeten.bp.ZoneOffset.UTC);
            // 本机时钟可能快于 Amazon 侧，预留 2 天余量，避免 StartedBefore 被判为“晚于当前时间”
            OffsetDateTime safeBefore = nowUtc.minusDays(2);
            if (startedBefore.isAfter(safeBefore)) startedBefore = safeBefore;

            // 先枚举全部组，拿到总数便于展示进度
            Map<Long, List<FinancialEventGroup>> groupsByAuth = new LinkedHashMap<>();
            for (AmazonAuthority auth : auths) {
                auth.setUseApi("listFinancialEventGroups");
                FinancesApi api = apiBuildService.getFinancesApi(auth);
                List<FinancialEventGroup> groups = listGroups(api, startedAfter, startedBefore, jobId);
                groupsByAuth.put(Long.valueOf(auth.getId()), groups);
                groupsTotal += groups.size();
            }
            updateJob(jobId, "RUNNING", groupsDone, groupsTotal, pages, rows, "已枚举事件组: " + groupsTotal);

            for (AmazonAuthority auth : auths) {
                long authId = Long.valueOf(auth.getId());
                List<FinancialEventGroup> groups = groupsByAuth.get(authId);
                if (groups == null) continue;
                auth.setUseApi("listFinancialEventsByGroupId");
                FinancesApi api = apiBuildService.getFinancesApi(auth);
                for (FinancialEventGroup g : groups) {
                    String groupId = g.getFinancialEventGroupId();
                    if (groupId == null || groupId.isEmpty()) continue;
                    LocalDateTime startUtc = parseUtc(g.getFinancialEventGroupStart());
                    LocalDateTime endUtc = parseUtc(g.getFinancialEventGroupEnd());
                    BigDecimal originalTotal = g.getOriginalTotal() != null ? g.getOriginalTotal().getCurrencyAmount() : null;
                    String currency = g.getOriginalTotal() != null ? g.getOriginalTotal().getCurrencyCode() : null;

                    // 幂等：先清掉该组旧的 staging 行
                    jdbc.update("DELETE FROM t_amz_settlement_history_event WHERE amazon_auth_id=? AND group_id=?", authId, groupId);

                    int groupRows = 0;
                    int groupPages = 0;
                    String nextToken = null;
                    do {
                        final String token = nextToken;
                        ListFinancialEventsResponse resp = withRetry(() -> api.listFinancialEventsByGroupId(groupId, 100, null, null, token));
                        FinancialEvents fe = (resp == null || resp.getPayload() == null) ? null : resp.getPayload().getFinancialEvents();
                        if (fe != null) {
                            List<Object[]> batch = extract(authId, groupId, fe, endUtc);
                            if (!batch.isEmpty()) {
                                jdbc.batchUpdate(INSERT_EVENT_SQL, batch);
                                groupRows += batch.size();
                                rows += batch.size();
                            }
                        }
                        nextToken = (resp != null && resp.getPayload() != null) ? resp.getPayload().getNextToken() : null;
                        groupPages++;
                        pages++;
                        if (groupPages % 5 == 0) {
                            updateJob(jobId, "RUNNING", groupsDone, groupsTotal, pages, rows,
                                    "当前组 " + groupId + " 已拉取 " + groupRows + " 行");
                        }
                        if (nextToken != null && !nextToken.isEmpty()) {
                            sleep(API_INTERVAL_MS);
                        }
                    } while (nextToken != null && !nextToken.isEmpty());

                    groupsDone++;
                    BigDecimal sumLoaded = jdbc.queryForObject(
                            "SELECT IFNULL(SUM(amount),0) FROM t_amz_settlement_history_event WHERE amazon_auth_id=? AND group_id=?",
                            BigDecimal.class, authId, groupId);
                    String note = null;
                    if (originalTotal != null && sumLoaded != null) {
                        BigDecimal diff = sumLoaded.subtract(originalTotal);
                        if (diff.abs().compareTo(new BigDecimal("0.02")) > 0) {
                            note = "事件合计与组总额差异: " + diff.toPlainString();
                        }
                    }
                    jdbc.update("INSERT INTO t_amz_settlement_history_group (group_id, amazon_auth_id, start_time, end_time, currency, "
                                    + "original_total, converted_total, processing_status, fund_transfer_status, fund_transfer_date, "
                                    + "rows_loaded, sum_loaded, loaded, note, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,1,?,NOW()) "
                                    + "ON DUPLICATE KEY UPDATE start_time=VALUES(start_time), end_time=VALUES(end_time), currency=VALUES(currency), "
                                    + "original_total=VALUES(original_total), converted_total=VALUES(converted_total), processing_status=VALUES(processing_status), "
                                    + "fund_transfer_status=VALUES(fund_transfer_status), fund_transfer_date=VALUES(fund_transfer_date), "
                                    + "rows_loaded=VALUES(rows_loaded), sum_loaded=VALUES(sum_loaded), loaded=1, note=VALUES(note), updated_at=NOW()",
                            groupId, authId,
                            startUtc == null ? null : Timestamp.valueOf(startUtc),
                            endUtc == null ? null : Timestamp.valueOf(endUtc),
                            currency, originalTotal,
                            g.getConvertedTotal() != null ? g.getConvertedTotal().getCurrencyAmount() : null,
                            g.getProcessingStatus(), g.getFundTransferStatus(),
                            parseUtc(g.getFundTransferDate()) == null ? null : Timestamp.valueOf(parseUtc(g.getFundTransferDate())),
                            groupRows, sumLoaded, note);
                    updateJob(jobId, "RUNNING", groupsDone, groupsTotal, pages, rows,
                            "完成组 " + groupId + "(" + groupRows + "行)");
                    sleep(API_INTERVAL_MS);
                }
            }
            updateJob(jobId, "DONE", groupsDone, groupsTotal, pages, rows,
                    "采集完成: 组 " + groupsDone + "/" + groupsTotal + "，页 " + pages + "，staging 行 " + rows);
        } catch (Throwable t) {
            log.error("[结算历史回补] job=" + jobId + " 中断", t);
            updateJob(jobId, "FAILED", groupsDone, groupsTotal, pages, rows, "异常: " + describe(t));
            throw new RuntimeException(t);
        }
    }

    private List<FinancialEventGroup> listGroups(FinancesApi api, OffsetDateTime after, OffsetDateTime before, long jobId)
            throws Exception {
        // Finances API 限制：FinancialEventGroupStartedBefore 与 After 跨度不能超过 365 天，
        // 故按 330 天滑动窗口分段枚举，再按 groupId 去重合并。
        Map<String, FinancialEventGroup> merged = new LinkedHashMap<>();
        OffsetDateTime cursor = after;
        int guard = 0;
        while (cursor.isBefore(before)) {
            OffsetDateTime winEnd = cursor.plusDays(330);
            if (winEnd.isAfter(before)) winEnd = before;
            String nextToken = null;
            int pageGuard = 0;
            do {
                final String token = nextToken;
                final OffsetDateTime winAfter = cursor;
                final OffsetDateTime winBefore = winEnd;
                ListFinancialEventGroupsResponse resp = withRetry(
                        () -> api.listFinancialEventGroups(100, winBefore, winAfter, token));
                if (resp == null || resp.getPayload() == null) break;
                FinancialEventGroupList list = resp.getPayload().getFinancialEventGroupList();
                if (list != null) {
                    for (FinancialEventGroup g : list) {
                        String gid = g.getFinancialEventGroupId();
                        if (gid != null && !gid.isEmpty()) merged.put(gid, g);
                    }
                }
                nextToken = resp.getPayload().getNextToken();
                updateJob(jobId, "RUNNING", 0, merged.size(), 0, 0, "枚举事件组: 已获取 " + merged.size() + " 组");
                if (nextToken != null && !nextToken.isEmpty()) {
                    sleep(API_INTERVAL_MS);
                }
                pageGuard++;
            } while (nextToken != null && !nextToken.isEmpty() && pageGuard < 200);
            cursor = winEnd;
            guard++;
            if (guard > 20) break;
        }
        return new ArrayList<>(merged.values());
    }

    private static String describe(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof ApiException) {
                ApiException ae = (ApiException) cur;
                String body = ae.getResponseBody();
                return "ApiException[" + ae.getCode() + "] " + (body == null ? "" : body.replaceAll("\\s+", " "));
            }
            cur = cur.getCause();
        }
        return t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
    }

    // ------------------------------------------------------------------
    // 事件 → staging 行
    // ------------------------------------------------------------------

    private List<Object[]> extract(long authId, String groupId, FinancialEvents fe, LocalDateTime fallbackUtc) {
        List<Object[]> out = new ArrayList<>();
        if (fe == null) return out;

        if (fe.getShipmentEventList() != null) {
            for (ShipmentEvent ev : fe.getShipmentEventList()) extractShipmentLike(out, authId, groupId, "Shipment", ev, fallbackUtc);
        }
        if (fe.getRefundEventList() != null) {
            for (ShipmentEvent ev : fe.getRefundEventList()) extractShipmentLike(out, authId, groupId, "Refund", ev, fallbackUtc);
        }
        if (fe.getGuaranteeClaimEventList() != null) {
            for (ShipmentEvent ev : fe.getGuaranteeClaimEventList()) extractShipmentLike(out, authId, groupId, "GuaranteeClaim", ev, fallbackUtc);
        }
        if (fe.getChargebackEventList() != null) {
            for (ShipmentEvent ev : fe.getChargebackEventList()) extractShipmentLike(out, authId, groupId, "Chargeback", ev, fallbackUtc);
        }

        // ServiceFeeEvent：无 postedDate，按事件组结束日归属（与既有 AmazonSettlementOpenServiceImpl 一致）
        if (fe.getServiceFeeEventList() != null) {
            for (ServiceFeeEvent ev : fe.getServiceFeeEventList()) {
                if (ev.getFeeList() == null) continue;
                for (FeeComponent f : ev.getFeeList()) {
                    add(out, authId, groupId, "ServiceFeeEvent", "Fee", f.getFeeType(), f.getFeeAmount(),
                            ev.getAmazonOrderId(), null, ev.getSellerSKU(), null, null, null, null, fallbackUtc);
                }
            }
        }

        if (fe.getAdjustmentEventList() != null) {
            for (AdjustmentEvent ev : fe.getAdjustmentEventList()) {
                if (ev.getAdjustmentItemList() != null && !ev.getAdjustmentItemList().isEmpty()) {
                    for (AdjustmentItem it : ev.getAdjustmentItemList()) {
                        add(out, authId, groupId, "Adjustment", "", ev.getAdjustmentType(), it.getTotalAmount(),
                                null, null, it.getSellerSKU(), parseInt(it.getQuantity()), null, null, ev.getPostedDate(), fallbackUtc);
                    }
                } else if (ev.getAdjustmentAmount() != null) {
                    add(out, authId, groupId, "Adjustment", "", ev.getAdjustmentType(), ev.getAdjustmentAmount(),
                            null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
                }
            }
        }

        if (fe.getRetrochargeEventList() != null) {
            for (RetrochargeEvent ev : fe.getRetrochargeEventList()) {
                if (ev.getBaseTax() != null) add(out, authId, groupId, "Retrocharge", "ItemPrice", "Tax", ev.getBaseTax(),
                        ev.getAmazonOrderId(), null, null, null, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                if (ev.getShippingTax() != null) add(out, authId, groupId, "Retrocharge", "ItemPrice", "ShippingTax", ev.getShippingTax(),
                        ev.getAmazonOrderId(), null, null, null, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                if (ev.getRetrochargeTaxWithheldList() != null) {
                    for (TaxWithheldComponent tw : ev.getRetrochargeTaxWithheldList()) {
                        if (tw.getTaxesWithheld() == null) continue;
                        for (ChargeComponent c : tw.getTaxesWithheld()) {
                            add(out, authId, groupId, "Retrocharge", "ItemWithheldTax", c.getChargeType(), c.getChargeAmount(),
                                    ev.getAmazonOrderId(), null, null, null, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                        }
                    }
                }
            }
        }

        if (fe.getFbALiquidationEventList() != null) {
            for (FBALiquidationEvent ev : fe.getFbALiquidationEventList()) {
                if (ev.getLiquidationProceedsAmount() != null) add(out, authId, groupId, "FBALiquidation", "ItemPrice", "Principal",
                        ev.getLiquidationProceedsAmount(), null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
                if (ev.getLiquidationFeeAmount() != null) add(out, authId, groupId, "FBALiquidation", "ItemFees", "LiquidationsBrokerageFee",
                        ev.getLiquidationFeeAmount(), null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getRemovalShipmentEventList() != null) {
            for (RemovalShipmentEvent ev : fe.getRemovalShipmentEventList()) {
                if (ev.getRemovalShipmentItemList() == null) continue;
                for (RemovalShipmentItem it : ev.getRemovalShipmentItemList()) {
                    String sku = it.getFulfillmentNetworkSKU();
                    if (it.getRevenue() != null) add(out, authId, groupId, "RemovalShipment", "ItemPrice", "Principal",
                            it.getRevenue(), ev.getOrderId(), null, sku, it.getQuantity(), null, null, ev.getPostedDate(), fallbackUtc);
                    if (it.getFeeAmount() != null) add(out, authId, groupId, "RemovalShipment", "ItemFees", "RemovalFee",
                            it.getFeeAmount(), ev.getOrderId(), null, sku, it.getQuantity(), null, null, ev.getPostedDate(), fallbackUtc);
                    if (it.getTaxAmount() != null) add(out, authId, groupId, "RemovalShipment", "ItemPrice", "Tax",
                            it.getTaxAmount(), ev.getOrderId(), null, sku, it.getQuantity(), null, null, ev.getPostedDate(), fallbackUtc);
                    if (it.getTaxWithheld() != null) add(out, authId, groupId, "RemovalShipment", "ItemWithheldTax", "WithheldTax",
                            it.getTaxWithheld(), ev.getOrderId(), null, sku, it.getQuantity(), null, null, ev.getPostedDate(), fallbackUtc);
                }
            }
        }

        if (fe.getRemovalShipmentAdjustmentEventList() != null) {
            for (RemovalShipmentAdjustmentEvent ev : fe.getRemovalShipmentAdjustmentEventList()) {
                if (ev.getRemovalShipmentItemAdjustmentList() == null) continue;
                for (RemovalShipmentItemAdjustment it : ev.getRemovalShipmentItemAdjustmentList()) {
                    String sku = it.getFulfillmentNetworkSKU();
                    if (it.getRevenueAdjustment() != null) add(out, authId, groupId, "RemovalShipmentAdj", "ItemPrice", "RevenueAdjustment",
                            it.getRevenueAdjustment(), ev.getOrderId(), null, sku, it.getAdjustedQuantity(), null, null, ev.getPostedDate(), fallbackUtc);
                    if (it.getTaxAmountAdjustment() != null) add(out, authId, groupId, "RemovalShipmentAdj", "ItemPrice", "TaxAmountAdjustment",
                            it.getTaxAmountAdjustment(), ev.getOrderId(), null, sku, it.getAdjustedQuantity(), null, null, ev.getPostedDate(), fallbackUtc);
                    if (it.getTaxWithheldAdjustment() != null) add(out, authId, groupId, "RemovalShipmentAdj", "ItemWithheldTax", "TaxWithheldAdjustment",
                            it.getTaxWithheldAdjustment(), ev.getOrderId(), null, sku, it.getAdjustedQuantity(), null, null, ev.getPostedDate(), fallbackUtc);
                }
            }
        }

        if (fe.getCouponPaymentEventList() != null) {
            for (CouponPaymentEvent ev : fe.getCouponPaymentEventList()) {
                if (ev.getFeeComponent() != null) add(out, authId, groupId, "Coupon", "ItemFees",
                        ev.getFeeComponent().getFeeType(), ev.getFeeComponent().getFeeAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
                if (ev.getChargeComponent() != null) add(out, authId, groupId, "Coupon", "ItemPrice",
                        ev.getChargeComponent().getChargeType(), ev.getChargeComponent().getChargeAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getSellerDealPaymentEventList() != null) {
            for (SellerDealPaymentEvent ev : fe.getSellerDealPaymentEventList()) {
                String ft = (ev.getEventType() == null ? "" : ev.getEventType()) + "|" + (ev.getFeeType() == null ? "" : ev.getFeeType());
                if (ev.getFeeAmount() != null) add(out, authId, groupId, "SellerDealPayment", "Fee", ft, ev.getFeeAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
                if (ev.getTaxAmount() != null) add(out, authId, groupId, "SellerDealPayment", "Tax", ft, ev.getTaxAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getSellerReviewEnrollmentPaymentEventList() != null) {
            for (SellerReviewEnrollmentPaymentEvent ev : fe.getSellerReviewEnrollmentPaymentEventList()) {
                if (ev.getFeeComponent() != null) add(out, authId, groupId, "SellerReviewEnrollment", "ItemFees",
                        ev.getFeeComponent().getFeeType(), ev.getFeeComponent().getFeeAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
                if (ev.getChargeComponent() != null) add(out, authId, groupId, "SellerReviewEnrollment", "ItemPrice",
                        ev.getChargeComponent().getChargeType(), ev.getChargeComponent().getChargeAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getImagingServicesFeeEventList() != null) {
            for (ImagingServicesFeeEvent ev : fe.getImagingServicesFeeEventList()) {
                if (ev.getFeeList() == null) continue;
                for (FeeComponent f : ev.getFeeList()) {
                    add(out, authId, groupId, "ImagingServicesFee", "Fee", f.getFeeType(), f.getFeeAmount(),
                            null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
                }
            }
        }

        if (fe.getValueAddedServiceChargeEventList() != null) {
            for (ValueAddedServiceChargeEvent ev : fe.getValueAddedServiceChargeEventList()) {
                add(out, authId, groupId, "ValueAddedService", "", ev.getTransactionType(), ev.getTransactionAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getCapacityReservationBillingEventList() != null) {
            for (CapacityReservationBillingEvent ev : fe.getCapacityReservationBillingEventList()) {
                add(out, authId, groupId, "CapacityReservation", "", ev.getTransactionType(), ev.getTransactionAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getTaxWithholdingEventList() != null) {
            for (TaxWithholdingEvent ev : fe.getTaxWithholdingEventList()) {
                add(out, authId, groupId, "TaxWithholding", "ItemWithheldTax", "TaxWithholding", ev.getWithheldAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getSaFETReimbursementEventList() != null) {
            for (SAFETReimbursementEvent ev : fe.getSaFETReimbursementEventList()) {
                add(out, authId, groupId, "SAFET", "", ev.getReasonCode(), ev.getReimbursedAmount(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getDebtRecoveryEventList() != null) {
            for (DebtRecoveryEvent ev : fe.getDebtRecoveryEventList()) {
                add(out, authId, groupId, "DebtRecovery", "", ev.getDebtRecoveryType(), ev.getRecoveryAmount(),
                        null, null, null, null, null, null, null, fallbackUtc);
            }
        }

        if (fe.getProductAdsPaymentEventList() != null) {
            for (ProductAdsPaymentEvent ev : fe.getProductAdsPaymentEventList()) {
                add(out, authId, groupId, "ProductAdsPayment", "", ev.getTransactionType(), ev.getTransactionValue(),
                        null, null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getNetworkComminglingTransactionEventList() != null) {
            for (NetworkComminglingTransactionEvent ev : fe.getNetworkComminglingTransactionEventList()) {
                add(out, authId, groupId, "NetworkCommingling", "", ev.getTransactionType(), ev.getTaxExclusiveAmount(),
                        null, null, null, null, null, ev.getMarketplaceId(), ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getAffordabilityExpenseEventList() != null) {
            for (AffordabilityExpenseEvent ev : fe.getAffordabilityExpenseEventList()) {
                add(out, authId, groupId, "Affordability", "", ev.getTransactionType(), ev.getTotalExpense(),
                        ev.getAmazonOrderId(), null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        if (fe.getAffordabilityExpenseReversalEventList() != null) {
            for (AffordabilityExpenseEvent ev : fe.getAffordabilityExpenseReversalEventList()) {
                add(out, authId, groupId, "AffordabilityReversal", "", ev.getTransactionType(), ev.getTotalExpense(),
                        ev.getAmazonOrderId(), null, null, null, null, null, ev.getPostedDate(), fallbackUtc);
            }
        }

        return out;
    }

    private void extractShipmentLike(List<Object[]> out, long authId, String groupId, String evType, ShipmentEvent ev,
                                     LocalDateTime fallbackUtc) {
        if (ev == null) return;
        // 事件级费用/收费（部分 Refund / 特殊调整只在事件级给出）
        if (ev.getOrderChargeList() != null) {
            for (ChargeComponent c : ev.getOrderChargeList()) {
                add(out, authId, groupId, evType, "ItemPrice", c.getChargeType(), c.getChargeAmount(),
                        ev.getAmazonOrderId(), null, null, null, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
            }
        }
        if (ev.getOrderChargeAdjustmentList() != null) {
            for (ChargeComponent c : ev.getOrderChargeAdjustmentList()) {
                add(out, authId, groupId, evType, "ItemPrice", c.getChargeType(), c.getChargeAmount(),
                        ev.getAmazonOrderId(), null, null, null, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
            }
        }
        if (ev.getShipmentFeeList() != null) {
            for (FeeComponent f : ev.getShipmentFeeList()) {
                add(out, authId, groupId, evType, "ItemFees", f.getFeeType(), f.getFeeAmount(),
                        ev.getAmazonOrderId(), null, null, null, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
            }
        }
        if (ev.getShipmentFeeAdjustmentList() != null) {
            for (FeeComponent f : ev.getShipmentFeeAdjustmentList()) {
                add(out, authId, groupId, evType, "ItemFees", f.getFeeType(), f.getFeeAmount(),
                        ev.getAmazonOrderId(), null, null, null, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
            }
        }
        if (ev.getOrderFeeList() != null) {
            for (FeeComponent f : ev.getOrderFeeList()) {
                add(out, authId, groupId, evType, "ItemFees", f.getFeeType(), f.getFeeAmount(),
                        ev.getAmazonOrderId(), null, null, null, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
            }
        }
        if (ev.getOrderFeeAdjustmentList() != null) {
            for (FeeComponent f : ev.getOrderFeeAdjustmentList()) {
                add(out, authId, groupId, evType, "ItemFees", f.getFeeType(), f.getFeeAmount(),
                        ev.getAmazonOrderId(), null, null, null, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
            }
        }
        // 正常发货行使用 ShipmentItemList；退款/调整行使用 ShipmentItemAdjustmentList
        extractShipmentItems(out, authId, groupId, evType, ev, ev.getShipmentItemList(), fallbackUtc);
        extractShipmentItems(out, authId, groupId, evType, ev, ev.getShipmentItemAdjustmentList(), fallbackUtc);
    }

    private void extractShipmentItems(List<Object[]> out, long authId, String groupId, String evType, ShipmentEvent ev,
                                      ShipmentItemList items, LocalDateTime fallbackUtc) {
        if (items == null) return;
        for (ShipmentItem it : items) {
            if (it == null) continue;
            String sku = it.getSellerSKU();
            String oiId = it.getOrderItemId() != null ? it.getOrderItemId() : it.getOrderAdjustmentItemId();
            Integer qty = it.getQuantityShipped();
            if (it.getItemChargeList() != null) {
                for (ChargeComponent c : it.getItemChargeList()) {
                    add(out, authId, groupId, evType, "ItemPrice", c.getChargeType(), c.getChargeAmount(),
                            ev.getAmazonOrderId(), oiId, sku, qty, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                }
            }
            if (it.getItemChargeAdjustmentList() != null) {
                for (ChargeComponent c : it.getItemChargeAdjustmentList()) {
                    add(out, authId, groupId, evType, "ItemPrice", c.getChargeType(), c.getChargeAmount(),
                            ev.getAmazonOrderId(), oiId, sku, qty, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                }
            }
            if (it.getItemFeeList() != null) {
                for (FeeComponent f : it.getItemFeeList()) {
                    add(out, authId, groupId, evType, "ItemFees", f.getFeeType(), f.getFeeAmount(),
                            ev.getAmazonOrderId(), oiId, sku, qty, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                }
            }
            if (it.getItemFeeAdjustmentList() != null) {
                for (FeeComponent f : it.getItemFeeAdjustmentList()) {
                    add(out, authId, groupId, evType, "ItemFees", f.getFeeType(), f.getFeeAmount(),
                            ev.getAmazonOrderId(), oiId, sku, qty, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                }
            }
            if (it.getItemTaxWithheldList() != null) {
                for (TaxWithheldComponent tw : it.getItemTaxWithheldList()) {
                    if (tw.getTaxesWithheld() == null) continue;
                    for (ChargeComponent c : tw.getTaxesWithheld()) {
                        add(out, authId, groupId, evType, "ItemWithheldTax", c.getChargeType(), c.getChargeAmount(),
                                ev.getAmazonOrderId(), oiId, sku, qty, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                    }
                }
            }
            if (it.getPromotionList() != null) {
                for (Promotion p : it.getPromotionList()) {
                    add(out, authId, groupId, evType, "Promotion", p.getPromotionType(), p.getPromotionAmount(),
                            ev.getAmazonOrderId(), oiId, sku, qty, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                }
            }
            if (it.getPromotionAdjustmentList() != null) {
                for (Promotion p : it.getPromotionAdjustmentList()) {
                    add(out, authId, groupId, evType, "Promotion", p.getPromotionType(), p.getPromotionAmount(),
                            ev.getAmazonOrderId(), oiId, sku, qty, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
                }
            }
            if (it.getCostOfPointsGranted() != null) {
                add(out, authId, groupId, evType, "ItemFees", "CostOfPointsGranted", it.getCostOfPointsGranted(),
                        ev.getAmazonOrderId(), oiId, sku, qty, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
            }
            if (it.getCostOfPointsReturned() != null) {
                add(out, authId, groupId, evType, "ItemFees", "CostOfPointsReturned", it.getCostOfPointsReturned(),
                        ev.getAmazonOrderId(), oiId, sku, qty, ev.getMarketplaceName(), null, ev.getPostedDate(), fallbackUtc);
            }
        }
    }

    private void add(List<Object[]> out, long authId, String groupId, String evType, String component, String ftype,
                     Currency amt, String orderId, String orderItemId, String sku, Integer qty,
                     String marketNameRaw, String currencyHint, String postedStr, LocalDateTime fallbackUtc) {
        if (amt == null || amt.getCurrencyAmount() == null) return;
        BigDecimal amount = amt.getCurrencyAmount();
        if (amount.signum() == 0) return;
        String currency = amt.getCurrencyCode() != null ? amt.getCurrencyCode() : currencyHint;
        String market = resolveMarket(marketNameRaw, currency);
        LocalDateTime utc = parseUtc(postedStr);
        if (utc == null) utc = fallbackUtc;
        if (utc == null) utc = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime local = utc.atOffset(ZoneOffset.UTC)
                .atZoneSameInstant(zoneFor(market, currency)).toLocalDateTime();
        out.add(new Object[]{
                authId,
                cut(groupId, 64),
                cut(evType, 64),
                cut(nz(component), 40),
                cut(nz(ftype), 100),
                amount,
                cut(currency, 8),
                cut(orderId, 64),
                cut(orderItemId, 64),
                cut(sku, 100),
                qty,
                cut(market, 40),
                Timestamp.valueOf(utc),
                Timestamp.valueOf(local),
                java.sql.Date.valueOf(local.toLocalDate())
        });
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static String resolveMarket(String raw, String currency) {
        if (raw != null && raw.contains("Amazon.")) return raw.trim();
        if (currency == null) return "";
        switch (currency.toUpperCase()) {
            case "USD": return "Amazon.com";
            case "CAD": return "Amazon.ca";
            case "MXN": return "Amazon.com.mx";
            case "BRL": return "";
            default: return "";
        }
    }

    private static ZoneId zoneFor(String market, String currency) {
        String m = market == null ? "" : market.toLowerCase();
        if (m.contains(".ca")) return ZoneId.of("America/Toronto");
        if (m.contains(".mx")) return ZoneId.of("America/Mexico_City");
        if (m.contains(".com.br") || "BRL".equalsIgnoreCase(currency)) return ZoneId.of("America/Sao_Paulo");
        return ZoneId.of("America/Los_Angeles");
    }

    private static LocalDateTime parseUtc(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        String t = s.trim();
        try {
            return java.time.OffsetDateTime.parse(t).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (Exception ignore) {
        }
        try {
            return LocalDateTime.parse(t.replace('T', ' '), DATE_TIME_SPACE);
        } catch (Exception ignore) {
        }
        try {
            return LocalDateTime.parse(t);
        } catch (Exception ignore) {
        }
        return null;
    }

    private static Integer parseInt(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        try {
            return Integer.valueOf(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void updateJob(long jobId, String status, int done, int total, long pages, long rows, String message) {
        try {
            jdbc.update("UPDATE t_amz_settlement_history_job SET status=?, windows_done=?, windows_total=?, pages=?, "
                            + "rows_written=?, message=?, updated_at=NOW() WHERE id=?",
                    status, done, total, pages, rows, cut(message, 1900), jobId);
        } catch (Exception e) {
            log.warn("[结算历史回补] 更新任务进度失败: " + e.getMessage());
        }
    }

    private interface ApiCall<T> {
        T call() throws Exception;
    }

    private <T> T withRetry(ApiCall<T> call) throws Exception {
        int attempt = 0;
        while (true) {
            try {
                return call.call();
            } catch (ApiException e) {
                int code = e.getCode();
                if ((code == 429 || code >= 500) && attempt < 8) {
                    attempt++;
                    long wait = Math.min(30000L, 3000L * attempt);
                    log.warn("[结算历史回补] API " + code + "，第" + attempt + "次重试，等待 " + wait + "ms");
                    sleep(wait);
                    continue;
                }
                throw e;
            } catch (LWAException e) {
                if (attempt < 5) {
                    attempt++;
                    sleep(3000L * attempt);
                    continue;
                }
                throw e;
            }
        }
    }
}
