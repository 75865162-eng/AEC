package com.aec.amazon.replenish3.pojo.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * P3 智能补货场景结果：每 SKU 每站点每场景一行（保守/基准/ growth 三场景）。
 * 承载三场景预测 + 逐日模拟汇总 + 最晚发货日 + 旺季阶段 + 双向预警。
 *
 * <p>唯一键 uk_sku_market_scenario(sku, marketplaceid, scenario)，不含可为 NULL 的
 * seller_account_id，避免 MySQL 唯一键对 NULL 不判等导致重算累加。</p>
 */
@Data
@TableName("product_replenish_scenarios")
public class ProductReplenishScenario {
    private Long id;
    private Long sellerAccountId;
    private Long shopid;
    private Long groupid;
    private String sku;
    private String asin;
    private String marketplaceid;

    /** 场景：CONSERVATIVE / BASE / GROWTH */
    private String scenario;

    // ===== 三场景需求预测（总需求=自然+广告增量，不重复计广告归因）=====
    private BigDecimal naturalForecast30;
    private BigDecimal adIncremental30;
    private BigDecimal forecast30;
    private BigDecimal forecast60;
    private BigDecimal forecast90;
    private String confidence;
    private Boolean lowBaseRisk;

    // ===== 逐日模拟汇总（90~180 天）=====
    private Integer simulationDays;
    private Integer firstStockoutDay;      // 首次断货距今天数，null=模拟期内不断货
    private Date firstStockoutDate;
    private BigDecimal gapQty;             // 缺口量（目标覆盖内短缺）
    private Integer minProjectedQty;       // 模拟期内最低预计库存（可为负=缺口）
    private BigDecimal dailySales;         // 模拟用日均销量
    private String simulationJson;         // 逐日明细（JSON，可追溯）

    // ===== 补货建议：最晚发货日 + 分段周期（不重复扣减）=====
    private Integer suggestQty;            // 建议补货量 MAX(0,目标库存-可售-有效在途)
    private Integer targetStock;
    private Date latestShipDate;           // 最晚发货日
    private Integer totalLeadDays;
    private String leadDetail;             // 分段周期分解（可解释）

    // ===== 旺季联动 + 双向预警 =====
    private String seasonPhase;            // PRE_SEASON / IN_SEASON / POST_SEASON / NORMAL / NEEDS_DATA
    private Integer targetMonth;
    private Integer targetWeight;
    private String alertType;              // STOCKOUT / OVERSTOCK / NONE / NEEDS_DATA
    private Boolean dataEnough;
    private String reason;
    private String formulaVersion;
    private Date calcTime;
    private Date createdAt;
    private Date updatedAt;
}
