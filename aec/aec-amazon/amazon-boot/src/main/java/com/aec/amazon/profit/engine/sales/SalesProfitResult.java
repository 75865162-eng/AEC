package com.aec.amazon.profit.engine.sales;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 销售利润引擎统一输出模型（任务书 P2：三层利润分别计算、正式/预测分离、可追溯、幂等）。
 *
 * <p>三层利润严格按任务书 3.3：
 * <pre>
 * 净销售收入   = 收入类 - 商品折扣 - 运费折扣 - 商城征税（+ 买家运费/礼品包装费/税费/赔偿）
 * 商品毛利     = 净销售收入 - 采购成本 - 头程成本
 * 运营贡献利润 = 商品毛利 - 平台交易费 - 退款 - 广告推广 - 仓储服务 - 测评 - ASIN自定义 - 其他运营
 * 店铺经营利润 = 运营贡献利润 - 店铺级费用（订阅/店铺服务/调整/店铺自定义）
 * 各利润率     = 对应利润 / 净销售收入 × 100；净销售收入 &lt;= 0 时为 null（展示 --）
 * </pre></p>
 *
 * <p>三层各自带 dataStatus：底层缺失会导致上层 NEEDS_DATA，但商品毛利不因广告数据缺失而失效。</p>
 */
@Data
public class SalesProfitResult {

    // ===== 维度回显 =====
    private Long sellerAccountId;
    private Long shopId;
    private Long groupId;
    private String marketplace;
    private String currency;
    private String scopeType;
    private String sku;
    private String asin;
    private String parentAsin;
    private String msku;
    private String period;
    private ProfitMode profitMode;

    // ===== 净销售收入 =====
    private BigDecimal netSalesRevenue;

    // ===== 三层利润与三层利润率（同源一次计算）=====
    private BigDecimal productGrossProfit;        // 商品毛利
    private BigDecimal productGrossMargin;        // 商品毛利率
    private BigDecimal operatingContributionProfit; // 运营贡献利润
    private BigDecimal operatingContributionMargin; // 运营贡献利润率
    private BigDecimal shopOperatingProfit;       // 店铺经营利润
    private BigDecimal shopOperatingMargin;       // 店铺经营利润率

    // ===== 三层各自数据状态（四态）=====
    private String productStatus;
    private String operatingStatus;
    private String shopStatus;

    // ===== 质量标识 =====
    /** 是否含估算：成本来源 isEstimated()=true（ESTIMATED/MATERIAL_REFERENCE）或 FORECAST 模式；CALCULATED_REAL 为接近真实，不算估算 */
    private boolean estimated;
    /** 估算项清单 */
    private List<String> estimatedItems = new ArrayList<>();
    /** 缺失项清单（导致某层 NEEDS_DATA 的名称） */
    private List<String> missingItems = new ArrayList<>();
    /** 数据完整率 0-100 */
    private BigDecimal dataCompleteness;

    // ===== 费用明细回显（任务书 P4：各项形成独立明细、可溯源）=====
    /** 键=费用分类或字段名，值=金额（正数，按方向归类） */
    private Map<String, BigDecimal> breakdown = new LinkedHashMap<>();
    /** 采购/头程成本来源追溯 */
    private String purchaseSource;
    private String inboundSource;

    // ===== 可追溯与幂等 =====
    private String calcVersion;
    private String formulaVersion;
    private String ruleVersion;
    private String rawDataVersion;
    private String costVersion;
    /** 幂等键：同一输入+同一规则版本重复计算结果一致 */
    private String idempotencyKey;

    // ===== 常量 =====
    public static final String STATUS_COMPLETE = "COMPLETE";
    public static final String STATUS_NEEDS_DATA = "NEEDS_DATA";
    public static final String STATUS_NOT_APPLICABLE = "NOT_APPLICABLE";
    public static final String STATUS_INVALID = "INVALID";

    public static final String ITEM_PURCHASE_COST = "商品采购成本";
    public static final String ITEM_INBOUND_COST = "商品头程成本";
    public static final String ITEM_AD_SPEND = "广告推广费";
    public static final String ITEM_STORAGE = "仓储及服务费";

    /** 三层利润必需的核心成本项总数（用于完整率分母） */
    public static final int REQUIRED_COST_ITEM_COUNT = 4;

    public void addMissing(String item) {
        if (item != null && !missingItems.contains(item)) {
            missingItems.add(item);
        }
    }

    public void addEstimated(String item) {
        if (item != null && !estimatedItems.contains(item)) {
            estimatedItems.add(item);
        }
    }
}
