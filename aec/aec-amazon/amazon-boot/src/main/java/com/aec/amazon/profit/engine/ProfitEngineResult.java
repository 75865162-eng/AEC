package com.aec.amazon.profit.engine;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 统一利润引擎计算结果（P0）。
 *
 * <p>一次计算同时产出 grossProfit 与 grossMargin，二者同源，禁止分别取两个字段/两条链路。
 * 缺失的成本项保持 null（不补零），并计入 missingItems 与 dataCompleteness，
 * 由展示层按"数据不完整"处理，不得当成"零成本已完整计算"。</p>
 *
 * @see PROFIT-FORMULA-SPEC.md 统一公式
 */
@Data
public class ProfitEngineResult {

    /** 租户边界 */
    private Long sellerAccountId;
    private Long shopId;
    private Long groupId;
    private String marketplace;
    private String currency;

    /** 商品粒度 */
    private String scopeType;   // SKU / ASIN / PARENT / MONTH
    private String sku;
    private String asin;
    private String parentAsin;

    /** 统计周期 */
    private String period;      // yyyy-MM 或 yyyy-MM-dd

    // ===== 收入项 =====
    /** 销售收入 (principal) */
    private BigDecimal salesIncome;
    /** 销售调整收入 (shipping + promotion，按原始符号) */
    private BigDecimal salesAdjust;
    /** 其他收入 (含 FBA 赔偿 reimbursement) */
    private BigDecimal otherIncome;

    // ===== 扣减项（null = 未采集，不补零）=====
    /** 平台交易费 (commission) */
    private BigDecimal platformFee;
    /** 退款及相关 (refund) */
    private BigDecimal refundFee;
    /** 广告推广费 (share_adv_spend_fee，未采集=null) */
    private BigDecimal adFee;
    /** 仓储及服务费 (share_storage_fee + fbafee 等，未采集=null) */
    private BigDecimal storageFee;
    /** 产品采购成本 (local_fifo_cost，未采集=null) */
    private BigDecimal purchaseCost;
    /** 头程物流费（未采集=null） */
    private BigDecimal inboundCost;
    /** 自定义费用 (fin_sum_fee 等) */
    private BigDecimal customFee;

    // ===== 一次计算同时产出（自洽）=====
    /** 毛利润。任一必需成本项缺失时为"估算值"，见 estimated 标记。 */
    private BigDecimal grossProfit;
    /** 毛利率 = grossProfit / salesIncome * 100。销售收入<=0 时为 null（展示 --）。 */
    private BigDecimal grossMargin;

    /** 毛利润是否为估算（存在缺失成本项） */
    private boolean estimated;

    /**
     * 数据完整性状态（任务书 3.2 四态统一机制，派生字段，不改表结构）：
     * <ul>
     *   <li>COMPLETE：全部必需成本齐备且销售收入&gt;0，产出确定性毛利润；</li>
     *   <li>NEEDS_DATA：任一必需成本项未采集，毛利/毛利率置 null（不补零）；</li>
     *   <li>NOT_APPLICABLE：成本齐备但销售收入&lt;=0，毛利率不适用（展示 --）；</li>
     *   <li>INVALID：引擎输入对象为 null 等无法计算情形。</li>
     * </ul>
     * 与既有 estimated / missingItems / dataCompleteness 语义一致，仅提供单一枚举入口供 API/前端/导出统一判定。
     */
    private String dataStatus;

    /** 数据完整率 0-100：已采集成本项 / 应采集成本项 */
    private BigDecimal dataCompleteness;

    /** 缺失成本项清单，如 "广告推广费;采购成本;头程物流费" */
    private List<String> missingItems = new ArrayList<>();

    // ===== 可追溯 =====
    private String calcVersion;
    private String rawDataVersion;
    private String costVersion;
    private String calcScope;
    private String recalcReason;

    // ===== 成本项名称常量（用于缺失标注与完整率计算）=====
    public static final String ITEM_AD_FEE = "广告推广费";
    public static final String ITEM_STORAGE_FEE = "仓储及服务费";
    public static final String ITEM_PURCHASE_COST = "产品采购成本";
    public static final String ITEM_INBOUND_COST = "头程物流费";
    public static final String ITEM_FINANCE_FEE = "财务费用";

    /** 应采集的成本项总数（用于完整率分母） */
    public static final int REQUIRED_COST_ITEM_COUNT = 5;

    // ===== 数据完整性四态常量（任务书 3.2）=====
    public static final String STATUS_COMPLETE = "COMPLETE";
    public static final String STATUS_NEEDS_DATA = "NEEDS_DATA";
    public static final String STATUS_NOT_APPLICABLE = "NOT_APPLICABLE";
    public static final String STATUS_INVALID = "INVALID";
}
