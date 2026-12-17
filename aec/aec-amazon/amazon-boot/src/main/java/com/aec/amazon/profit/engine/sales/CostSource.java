package com.aec.amazon.profit.engine.sales;

/**
 * 采购/头程成本来源与优先级（任务书 P3 成本及费用分摊引擎）。
 *
 * <p>优先级数字越小越可信。ENGINE 依据本枚举判定"是否可产出确定性利润"与"是否需标 ESTIMATED"：
 * <ul>
 *   <li>ACTUAL_BATCH / FBA_AVERAGE / FIXED / CALCULATED_REAL：真实或接近真实成本（CALCULATED_REAL 为亚马逊尺寸重量×海运单价计算实值），可产出确定性利润；</li>
 *   <li>MATERIAL_REFERENCE / ESTIMATED：估算来源，可产出但必须标 ESTIMATED；</li>
 *   <li>NEEDS_DATA：缺失，禁止按 0 代替，对应层利润置 null（展示 --/NEEDS_DATA）。</li>
 * </ul></p>
 */
public enum CostSource {
    /** 1. 实际批次采购/头程成本（最优） */
    ACTUAL_BATCH("实际批次成本", 1, false),
    /** 2. FBA 库存平均采购/头程成本 */
    FBA_AVERAGE("FBA库存平均成本", 2, false),
    /** 3. 商品维护的固定采购/头程成本 */
    FIXED("商品固定成本", 3, false),
    /** 4. 计算实值：基于亚马逊官方尺寸重量 × 配置海运单价算出的头程（接近真实，非估算） */
    CALCULATED_REAL("计算实值", 4, false),
    /** 5. 物料表参考单价 / 规则估算（明确标记为估算） */
    MATERIAL_REFERENCE("物料表参考单价", 5, true),
    /** 6. 其他规则估算值 */
    ESTIMATED("估算值", 6, true),
    /** 缺失：不得补零，标记 NEEDS_DATA */
    NEEDS_DATA("缺失", 99, false);

    private final String label;
    private final int priority;
    private final boolean estimated;

    CostSource(String label, int priority, boolean estimated) {
        this.label = label;
        this.priority = priority;
        this.estimated = estimated;
    }

    public String getLabel() { return label; }
    public int getPriority() { return priority; }
    public boolean isEstimated() { return estimated; }

    /** 是否可用于产出利润（缺失不可用） */
    public boolean isUsable() {
        return this != NEEDS_DATA;
    }
}
