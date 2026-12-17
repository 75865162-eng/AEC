package com.aec.amazon.profit.engine.sales;

/**
 * 利润模式（任务书 3.1：正式利润与预测利润必须分离）。
 *
 * <p>CONFIRMED 与 FORECAST 的数据来源、费用成熟度、可展示位置均不同，
 * 引擎对两者使用同一套公式但输出不同的 mode 标识，禁止混用。</p>
 */
public enum ProfitMode {
    /** 正式已实现销售利润：订单已付款且商品已实际发货（部分发货只确认已发货行），不等待亚马逊结算 */
    CONFIRMED,
    /** 预测利润：未发货/未完全发货订单，费用尚未返回时按已验证规则估算，必须带 ESTIMATED 标记 */
    FORECAST;

    public boolean isConfirmed() {
        return this == CONFIRMED;
    }
}
