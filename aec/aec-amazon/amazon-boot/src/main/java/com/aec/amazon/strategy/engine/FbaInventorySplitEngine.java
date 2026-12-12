package com.aec.amazon.strategy.engine;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * D12 FBA 库存即时可售 / 补货模拟分列引擎（无状态纯计算，可单测）。
 *
 * <p>冻结口径 D12：即时可售与补货模拟必须分列，禁止混用。</p>
 * <ul>
 *   <li>即时可售（immediateAvailable）= fulfillable，仅当前可拣货打包发货量；
 *       reserved / inbound / unfulfillable 一律不计入。</li>
 *   <li>补货模拟库存（replenishAvailable）= fulfillable + 已确认在途（inbound），
 *       且在途按预计到货日期进入模拟；未到货不计入即时可售。</li>
 *   <li>reserved（fcTransfer/fcProcessing/customerOrder）、unfulfillable、
 *       researching 各自独立列示，不并入可售。</li>
 *   <li>任一关键输入缺失（fulfillable 为 null）→ NEEDS_DATA，不补零、不生成貌似精确的库存数。</li>
 * </ul>
 * 数据来源：FBA Inventory SP-API / InventoryDetails（官方字段注释见 amazon-sp-api 模型）。
 */
@Component
public class FbaInventorySplitEngine {

    public static final String CALC_VERSION = "v1.0.0-d12-split";
    public static final String STATUS_OK = "OK";
    public static final String STATUS_NEEDS_DATA = "NEEDS_DATA";

    /** 单站点库存输入，全部为官方原始数量字段。null = 未提供。 */
    public static class Input {
        public Integer fulfillable;              // 即时可售
        public Integer reservedFcTransfer;       // 库内调拨预留
        public Integer reservedFcProcessing;     // 处理中预留
        public Integer reservedCustomerOrder;    // 客户订单预留
        public Integer inboundShipped;           // 已发运在途
        public Integer inboundReceiving;         // 收货中在途
        public Integer inboundWorking;           // 处理中在途
        public Integer unfulfillable;            // 不可售（damaged/defective/expired 等）
        public Integer researching;              // 调查中
        public boolean inboundConfirmedArrived;  // 在途是否已确认到货（进入模拟的开关）
    }

    /** 分列结果。 */
    public static class Result {
        public Integer immediateAvailable;   // 即时可售 = fulfillable
        public Integer reservedTotal;        // 预留合计（独立列示，不计入可售）
        public Integer inboundTotal;         // 在途合计（独立列示）
        public Integer unfulfillableTotal;   // 不可售合计
        public Integer researchingTotal;     // 调查中合计
        public Integer replenishAvailable;   // 补货模拟库存 = fulfillable + 已确认到货在途
        public String status;                // OK / NEEDS_DATA
        public List<String> missingItems = new ArrayList<>();
        public String calcVersion = CALC_VERSION;
    }

    private static int nz(Integer v) { return v == null ? 0 : v; }

    /** 就地按 D12 口径分列。 */
    public Result evaluate(Input in) {
        Result r = new Result();
        if (in == null || in.fulfillable == null) {
            r.status = STATUS_NEEDS_DATA;
            r.missingItems.add("fulfillable");
            return r;
        }
        r.reservedTotal = nz(in.reservedFcTransfer) + nz(in.reservedFcProcessing) + nz(in.reservedCustomerOrder);
        r.inboundTotal = nz(in.inboundWorking) + nz(in.inboundShipped) + nz(in.inboundReceiving);
        r.unfulfillableTotal = nz(in.unfulfillable);
        r.researchingTotal = nz(in.researching);

        // 即时可售：仅 fulfillable，绝不含 reserved / inbound / unfulfillable
        r.immediateAvailable = in.fulfillable;

        // 补货模拟：仅"已确认到货"的在途才进入模拟；未到货在途不提前抵扣
        int arrivedInbound = in.inboundConfirmedArrived ? r.inboundTotal : 0;
        r.replenishAvailable = in.fulfillable + arrivedInbound;

        r.status = STATUS_OK;
        return r;
    }

    /** 覆盖月数：即时可售角度 vs 补货模拟角度（分母为月销量，<=0 返回 null/NEEDS_DATA）。 */
    public String coverMonths(Result r, Integer salesMonth) {
        if (r == null || r.status == STATUS_NEEDS_DATA || salesMonth == null || salesMonth <= 0) {
            return STATUS_NEEDS_DATA;
        }
        BigDecimal sales = BigDecimal.valueOf(salesMonth);
        BigDecimal immediate = BigDecimal.valueOf(r.immediateAvailable)
                .divide(sales, 2, java.math.RoundingMode.HALF_UP);
        BigDecimal replenish = BigDecimal.valueOf(r.replenishAvailable)
                .divide(sales, 2, java.math.RoundingMode.HALF_UP);
        return "immediate=" + immediate.stripTrailingZeros().toPlainString()
                + ",replenish=" + replenish.stripTrailingZeros().toPlainString();
    }
}
