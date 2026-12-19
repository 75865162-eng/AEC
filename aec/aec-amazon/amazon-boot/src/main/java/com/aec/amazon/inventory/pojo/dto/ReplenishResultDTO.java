package com.aec.amazon.inventory.pojo.dto;

import java.math.BigDecimal;

import com.aec.common.pojo.entity.BasePageQuery;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 补货建议结果查询参数（主页面组合筛选+分页）。
 *
 * @author aec team
 * @since 2026-12-06
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ReplenishResultDTO extends BasePageQuery {

    private String shopid;
    private String groupid;
    private String marketplaceid;
    /** ASIN/SKU/产品名称 模糊搜索 */
    private String search;
    private String owner;
    private String productStatus;
    /** 补货状态：全部/紧急/高/中/低/无需补货 */
    private String priority;
    /** 断货状态 */
    private String stockoutStatus;
    /** 是否需要补货：1是 0否 */
    private String needReplenish;
    /** 是否存在在途：1是 0否 */
    private String hasInstock;
    /** 库存覆盖天数区间 */
    private BigDecimal coverDaysMin;
    private BigDecimal coverDaysMax;
    /** 预计断货日期区间 */
    private String stockoutDateStart;
    private String stockoutDateEnd;
    /** 排序字段：coverDays/avgSales/finalQty/salesSeven/salesFifteen/salesMonth/priority，排序方向由基类 sort/order 提供 */
    private String sortField;
    /** 优先级置顶：点击某优先级标签时把该状态排到最前，与 sortField='priority' 配合使用 */
    private String priorityTop;
    /** 聚合维度：sku(默认，子SKU/listing 明细) / parentsku(按父SKU=本地SKU 聚合) */
    private String groupBy;
}
