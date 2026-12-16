package com.aec.amazon.profit.engine.sales;

/**
 * 统一费用分类（任务书 3.3 / P1：建立统一费用分类）。
 *
 * <p>赛狐 Q1 毛利润公式把所有费用项"带符号相加"，难以直接映射到三层利润与分摊规则。
 * 本分类把赛狐全费用项归一到 7 类，每类在 {@link SalesProfitEngine} 中有明确的利润层归属：
 * <ul>
 *   <li>INCOME 收入类 → 构成净销售收入</li>
 *   <li>TRADE 平台交易类 → 运营贡献利润扣减（跟订单）</li>
 *   <li>REFUND 退款类 → 运营贡献利润扣减（跟订单）</li>
 *   <li>MARKETING 营销类 → 运营贡献利润扣减（跟活动）</li>
 *   <li>STORAGE_SERVICE 库存/仓储服务类 → 运营贡献利润扣减（跟计费周期）</li>
 *   <li>COST 商品成本类 → 商品毛利扣减（跟采购批次/发货）</li>
 *   <li>SHOP_LEVEL 店铺级费用 → 店铺经营利润扣减</li>
 * </ul>
 * 分类依据：E数通"费用按归属分三类：交易类跟订单、库存类跟计费周期、营销类跟活动，不可一套分摊"。</p>
 */
public enum FeeCategory {
    /** 收入类：销售额、买家运费、礼品包装费、税费、赔偿等（增加净销售收入） */
    INCOME("收入类"),
    /** 平台交易类：销售佣金、FBA/FBM配送费、买家运费扣除、礼品包装费扣除、积分、COD、订单其他费、商城征税 */
    TRADE("平台交易类"),
    /** 退款类：退款金额、信用卡拒付退款、A-Z索赔退款 */
    REFUND("退款类"),
    /** 营销类：广告花费、秒杀费、优惠券、Vine、商品/运费折扣 */
    MARKETING("营销类"),
    /** 库存/仓储服务类：月仓储、长期仓储、超量仓储、卫星仓、服务费、清算费 */
    STORAGE_SERVICE("库存及仓储服务类"),
    /** 商品成本类：采购成本、头程费用、测评费用 */
    COST("商品成本类"),
    /** 店铺级费用：订阅费、店铺服务费、调整费、店铺自定义费 */
    SHOP_LEVEL("店铺级费用");

    private final String label;

    FeeCategory(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
