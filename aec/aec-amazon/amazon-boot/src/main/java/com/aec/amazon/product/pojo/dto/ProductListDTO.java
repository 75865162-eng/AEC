package com.aec.amazon.product.pojo.dto;

import com.aec.common.pojo.entity.BasePageQuery;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@ApiModel(value="ProductListDTO对象", description="获取商品列表")
public class ProductListDTO extends BasePageQuery{

	@ApiModelProperty(value = "仓库ID")
	String warehouseid;
	
	@ApiModelProperty(value = "查询列表类型[shipment和非shipment]")
	String ftype;
	
	@ApiModelProperty(value = "站点")
	String marketplaceid;
	
	@ApiModelProperty(value = "公司ID[自动填充]")
	String shopid;
	
	@ApiModelProperty(value = "店铺ID")
	String groupid;
	
	@ApiModelProperty(value = "authid[自动填充]")
	String amazonauthid;
	
	@ApiModelProperty(value = "sellerid")
	String sellerid;
	
	@ApiModelProperty(value = "查询内容")
	String search;
	
	@ApiModelProperty(value = "查询内容")
	String searchType;

	/* ===== 产品分析时间段+对比（独立接口 wideListByPeriod 使用，旧接口忽略） ===== */
	@ApiModelProperty(value = "主区间开始日期 yyyy-MM-dd")
	String beginDate;

	@ApiModelProperty(value = "主区间结束日期 yyyy-MM-dd")
	String endDate;

	@ApiModelProperty(value = "对比模式: none/yoy(同比)/mom(环比)/custom(自定义)")
	String compareMode;

	@ApiModelProperty(value = "对比区间开始日期 yyyy-MM-dd(custom)")
	String compareBegin;

	@ApiModelProperty(value = "对比区间结束日期 yyyy-MM-dd(custom)")
	String compareEnd;

	/* ===== 产品分析宽表排序（SQL 白名单，仅允许已知列） ===== */
	@ApiModelProperty(value = "排序字段(宽表白名单列)")
	String sort;

	@ApiModelProperty(value = "排序方向 asc/desc")
	String order;

	/* ===== 销售利润宽表聚合维度 ===== */
	@ApiModelProperty(value = "聚合维度: sku(默认,子SKU明细) / parentsku(按父SKU=本地SKU聚合)")
	String groupBy;

}
