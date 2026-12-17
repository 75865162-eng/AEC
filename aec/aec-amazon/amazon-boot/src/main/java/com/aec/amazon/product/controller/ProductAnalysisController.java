package com.aec.amazon.product.controller;


import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.aec.amazon.auth.pojo.entity.AmazonAuthority;
import com.aec.amazon.auth.service.IAmazonAuthorityService;
import com.aec.amazon.product.pojo.dto.ProductListDTO;
import com.aec.amazon.product.pojo.entity.ProductInOpt;
import com.aec.amazon.product.pojo.entity.ProductInfo;
import com.aec.amazon.product.service.IProductInOptService;
import com.aec.amazon.product.service.IProductInOrderService;
import com.aec.amazon.product.service.IProductInfoService;
import com.aec.common.mvc.BizException;
import com.aec.common.result.Result;
import com.aec.common.service.impl.SystemControllerLog;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;
import com.aec.common.user.UserLimitDataType;

import cn.hutool.core.util.StrUtil;
import io.swagger.annotations.Api;
import lombok.RequiredArgsConstructor;

/**
 * <p>
 * 产品信息的订单销售数据 前端控制器
 * </p>
 *
 * @author aec team
 * @since 2022-05-27
 */
@Api(tags = "商品分析")
@RestController
@SystemControllerLog("商品分析")
@RequestMapping("/api/v1/report/product/analysis")
@RequiredArgsConstructor
public class ProductAnalysisController {
	@Autowired
	IProductInfoService iProductInfoService;
	final IAmazonAuthorityService amazonAuthorityService;
	final IProductInOrderService iProductInOrderService;
	final IProductInOptService iProductInOptService;
	@PostMapping("/productAsinList")
	public Result<IPage<Map<String, Object>>> productListAction(@RequestBody ProductListDTO query) {
		String search =query.getSearch();
		String searchtype = query.getFtype();
		Map<String, Object> parameter = new HashMap<String, Object>();
		parameter.put("searchtype", searchtype);
		parameter.put("search", search != null && !search.isEmpty() ? "%" + search.trim() + "%" : null);
		String marketplaceid = query.getMarketplaceid();
		String groupid = query.getGroupid();
		parameter.put("marketplaceid", marketplaceid != null && !marketplaceid.isEmpty() && !"all".equals(marketplaceid) ? marketplaceid.trim() : null);
		UserInfo userinfo = UserInfoContext.get();
		if (userinfo.isLimit(UserLimitDataType.operations)) {
			parameter.put("myself", userinfo.getId());
		}
		
		parameter.put("shopid", userinfo.getCompanyid());
		if(!"all".equals(groupid)&&StrUtil.isNotEmpty(groupid)) {
			if(StrUtil.isNotEmpty(marketplaceid)) {
			 AmazonAuthority auth = amazonAuthorityService.selectByGroupAndMarket(groupid, marketplaceid);
			 if(auth!=null) {
				 parameter.put("amazonAuthId",auth.getId());
			 }
			} 
		} 
		
		if (StrUtil.isBlankOrUndefined(groupid)||"all".equals(groupid)) {
			    parameter.put("groupid", null);
			    if(userinfo.getGroups()!=null&&userinfo.getGroups().size()>0) {
			    	parameter.put("groupList", userinfo.getGroups());
			    }
			}else  {
				parameter.put("groupid", groupid);
			}
		IPage<Map<String, Object>> list = iProductInfoService.getAsinList(query.getPage(),parameter);
		return Result.success(list);
	}

	/**
	 * 产品分析（宽表）—— 对标赛狐。隔离新增接口，权限过滤口径与 productAsinList 完全一致。
	 * 数据源与算法复用生产既有表（销售/流量/广告/利润/库存/评分），不改动任何现有接口。
	 */
	@PostMapping("/wideList")
	public Result<IPage<com.aec.amazon.product.pojo.vo.ProductAnalysisWideVo>> wideList(@RequestBody ProductListDTO query) {
		String search = query.getSearch();
		String searchtype = query.getFtype();
		Map<String, Object> parameter = new HashMap<String, Object>();
		parameter.put("searchtype", searchtype);
		// 手册口径区间（下单日 stat_date）：用于挂载 28 项利润字段（缺失默认近30天）
		parameter.put("beginDate", query.getBeginDate());
		parameter.put("endDate", query.getEndDate());
		parameter.put("search", search != null && !search.isEmpty() ? "%" + search.trim() + "%" : null);
		String marketplaceid = query.getMarketplaceid();
		String groupid = query.getGroupid();
		parameter.put("marketplaceid", marketplaceid != null && !marketplaceid.isEmpty() && !"all".equals(marketplaceid) ? marketplaceid.trim() : null);
		UserInfo userinfo = UserInfoContext.get();
		if (userinfo.isLimit(UserLimitDataType.operations)) {
			parameter.put("myself", userinfo.getId());
		}
		parameter.put("shopid", userinfo.getCompanyid());
		if (!"all".equals(groupid) && StrUtil.isNotEmpty(groupid)) {
			if (StrUtil.isNotEmpty(marketplaceid)) {
				AmazonAuthority auth = amazonAuthorityService.selectByGroupAndMarket(groupid, marketplaceid);
				if (auth != null) {
					parameter.put("amazonAuthId", auth.getId());
				}
			}
		}
		if (StrUtil.isBlankOrUndefined(groupid) || "all".equals(groupid)) {
			parameter.put("groupid", null);
			if (userinfo.getGroups() != null && userinfo.getGroups().size() > 0) {
				parameter.put("groupList", userinfo.getGroups());
			}
		} else {
			parameter.put("groupid", groupid);
		}
		// 排序（SQL 白名单，仅允许已知列；缺省由 SQL 按 sales7 降序）
		parameter.put("sort", query.getSort());
		parameter.put("order", query.getOrder());
		// 聚合维度：sku(默认) / parentsku(按父SKU=本地SKU聚合)
		parameter.put("groupBy", query.getGroupBy());
		IPage<com.aec.amazon.product.pojo.vo.ProductAnalysisWideVo> list =
				iProductInfoService.getAnalysisWideList(query.getPage(), parameter);
		return Result.success(list);
	}
	
	/**
	 * 产品分析（宽表）—— 时间段 + 对比。独立新增接口，权限过滤口径与 wideList 完全一致。
	 * 主区间/对比区间的销售类指标由 t_orders_summary 按 purchase_date 真实聚合，
	 * 无历史数据的区间返回 null（前端显示 '-'），不臆造数值。
	 */
	@PostMapping("/wideListByPeriod")
	public Result<IPage<com.aec.amazon.product.pojo.vo.ProductAnalysisWideVo>> wideListByPeriod(@RequestBody ProductListDTO query) {
		String search = query.getSearch();
		String searchtype = query.getFtype();
		Map<String, Object> parameter = new HashMap<String, Object>();
		parameter.put("searchtype", searchtype);
		parameter.put("search", search != null && !search.isEmpty() ? "%" + search.trim() + "%" : null);
		String marketplaceid = query.getMarketplaceid();
		String groupid = query.getGroupid();
		parameter.put("marketplaceid", marketplaceid != null && !marketplaceid.isEmpty() && !"all".equals(marketplaceid) ? marketplaceid.trim() : null);
		UserInfo userinfo = UserInfoContext.get();
		if (userinfo.isLimit(UserLimitDataType.operations)) {
			parameter.put("myself", userinfo.getId());
		}
		parameter.put("shopid", userinfo.getCompanyid());
		if (!"all".equals(groupid) && StrUtil.isNotEmpty(groupid)) {
			if (StrUtil.isNotEmpty(marketplaceid)) {
				AmazonAuthority auth = amazonAuthorityService.selectByGroupAndMarket(groupid, marketplaceid);
				if (auth != null) {
					parameter.put("amazonAuthId", auth.getId());
				}
			}
		}
		if (StrUtil.isBlankOrUndefined(groupid) || "all".equals(groupid)) {
			parameter.put("groupid", null);
			if (userinfo.getGroups() != null && userinfo.getGroups().size() > 0) {
				parameter.put("groupList", userinfo.getGroups());
			}
		} else {
			parameter.put("groupid", groupid);
		}
		// 时间段 + 对比参数
		parameter.put("beginDate", query.getBeginDate());
		parameter.put("endDate", query.getEndDate());
		parameter.put("compareMode", query.getCompareMode());
		parameter.put("compareBegin", query.getCompareBegin());
		parameter.put("compareEnd", query.getCompareEnd());
		// 排序（SQL 白名单，仅允许已知列；缺省由 SQL 按 sales7 降序）
		parameter.put("sort", query.getSort());
		parameter.put("order", query.getOrder());
		// 聚合维度：sku(默认) / parentsku(按父SKU=本地SKU聚合)
		parameter.put("groupBy", query.getGroupBy());
		IPage<com.aec.amazon.product.pojo.vo.ProductAnalysisWideVo> list =
				iProductInfoService.getAnalysisWideByPeriod(query.getPage(), parameter);
		return Result.success(list);
	}

	@GetMapping("/productdetail")
	public Result<Map<String, Object>> productListAction(String pid) {
		UserInfo userinfo = UserInfoContext.get();
		return Result.success(iProductInOrderService.selectDetialById(pid, userinfo.getCompanyid()));
	}
	
	@GetMapping("/productdetailByInfo")
	public Result<Map<String, Object>> productdetailByInfoAction(String sku,String marketplaceid,String sellerid,String groupid) {
		UserInfo userinfo = UserInfoContext.get();
		AmazonAuthority auth = amazonAuthorityService.selectByGroupAndMarket(groupid, marketplaceid);
		if(auth!=null) {
			LambdaQueryWrapper<ProductInfo> queryWrapper=new LambdaQueryWrapper<ProductInfo>();
			queryWrapper.eq(ProductInfo::getAmazonAuthId, auth.getId());
			queryWrapper.eq(ProductInfo::getMarketplaceid, marketplaceid);
			queryWrapper.eq(ProductInfo::getSku, sku);
			ProductInfo info = iProductInfoService.getOne(queryWrapper);
			if(info!=null) {
				return Result.success(iProductInOrderService.selectDetialById(info.getId(), userinfo.getCompanyid()));
			}else {
				return Result.failed();
			}
		}else {
			return Result.failed();
		}
		
	}
	 
	
	@SystemControllerLog("修改分析备注")
	@GetMapping("/updateAnyRemark")
	public Result<?> updateAnyRemarkAction(String pid,String remark) {
		ProductInOpt opt = iProductInOptService.getById(pid);
		 if(opt!=null) {
			 opt.setRemarkAnalysis(remark);
			 return Result.success(iProductInOptService.updateById(opt));
		 }else {
			 opt =new ProductInOpt();
			 opt.setPid(new BigInteger(pid));
			 opt.setRemarkAnalysis(remark);
			 return Result.success(iProductInOptService.save(opt));
		 }
	}
	
	@GetMapping("/getChartData")
	public Result<List<Map<String, Object>>> getChartDataAction(String sku,String marketplaceid,String groupid,String ftype,String fromDate,
			String endDate) {
		List<Map<String, Object>> maps = null;
		UserInfo user = UserInfoContext.get();
		Map<String, Object> parameter = new HashMap<String, Object>();
		parameter.put("shopid", user.getCompanyid());
		parameter.put("marketplace", marketplaceid != null && !marketplaceid.isEmpty() ? marketplaceid.trim() : null);
		parameter.put("groupid", groupid != null && !groupid.isEmpty() ? groupid.trim() : null);

		if (StrUtil.isEmpty(groupid) || StrUtil.isEmpty(marketplaceid)) {
			throw new BizException("必须有店铺和站点");
		}
		AmazonAuthority amazonAuthority = amazonAuthorityService.selectByGroupAndMarket(groupid, marketplaceid);
		if (amazonAuthority != null) {
			parameter.put("amazonAuthId", amazonAuthority.getId());
		}
		parameter.put("userid", user.getId());
		String beginDate = fromDate;
		Map<String, Integer> ftypeset = new HashMap<String, Integer>();
		if ("sales".equals(ftype)) {
			ftypeset.put("uns", 0);
			ftypeset.put("ods", 1);
		} else if ("hisrank".equals(ftype)) {
			ftypeset.put("rnks", 0);
		} else {
			String[] ftypeStr = ftype.split(",");
			for (int i = 0; i < ftypeStr.length; i++) {
				if(StrUtil.isNotEmpty(ftypeStr[i])) {
					ftypeset.put(ftypeStr[i], i);
				}
			}
		}
		if (beginDate != null) {
			beginDate = beginDate.substring(0, 10);
		}
		parameter.put("endDate", endDate);
		parameter.put("beginDate", beginDate);
		parameter.put("sku", sku);
		if (StrUtil.isNotEmpty(ftype)) {
			maps = iProductInOrderService.getChartData(ftypeset, parameter, user);
		} else {
			maps = null;
		}
		return Result.success(maps);
	}

}

