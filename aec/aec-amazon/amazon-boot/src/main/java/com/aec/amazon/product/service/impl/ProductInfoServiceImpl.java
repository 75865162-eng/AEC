package com.aec.amazon.product.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.aec.amazon.api.AdminClientOneFeignManager;
import com.aec.amazon.api.ErpClientOneFeignManager;
import com.aec.amazon.auth.pojo.entity.AmazonAuthority;
import com.aec.amazon.auth.pojo.entity.Marketplace;
import com.aec.amazon.auth.service.IAmazonAuthorityService;
import com.aec.amazon.auth.service.IMarketplaceService;
import com.aec.amazon.common.mapper.AmzAmountDescriptionMapper;
import com.aec.amazon.common.mapper.DimensionsInfoMapper;
import com.aec.amazon.common.pojo.entity.AmzAmountDescription;
import com.aec.amazon.common.pojo.entity.DimensionsInfo;
import com.aec.amazon.common.service.IExchangeRateHandlerService;
import com.aec.amazon.feed.pojo.entity.AmzSubmitFeedQueue;
import com.aec.amazon.feed.service.ISubmitfeedService;
import com.aec.amazon.feed.service.impl.FeedFileProductPriceXML;
import com.aec.amazon.finances.mapper.FBAStorageFeeReportMapper;
import com.aec.amazon.finances.pojo.entity.FBAStorageFeeReport;
import com.aec.amazon.finances.pojo.entity.OrdersFinancial;
import com.aec.amazon.finances.service.IAmzFinUserItemDataService;
import com.aec.amazon.inbound.service.IShipInboundTransService;
import com.aec.amazon.inventory.mapper.AmzInventoryCountryReportMapper;
import com.aec.amazon.inventory.pojo.entity.AmzInventoryCountryReport;
import com.aec.amazon.orders.service.IOrderManagerService;
import com.aec.amazon.product.mapper.*;
import com.aec.amazon.product.pojo.dto.ProductListDTO;
import com.aec.amazon.product.pojo.dto.ProductListQuery;
import com.aec.amazon.product.pojo.entity.*;
import com.aec.amazon.product.pojo.vo.AmzProductListVo;
import com.aec.amazon.product.pojo.vo.ProductInfoListVo;
import com.aec.amazon.product.pojo.vo.ProductAnalysisWideVo;
import com.aec.amazon.product.service.IProductInOptService;
import com.aec.amazon.product.service.IProductInfoService;
import com.aec.amazon.profit.pojo.entity.ProfitConfig;
import com.aec.amazon.profit.pojo.vo.CostDetail;
import com.aec.amazon.profit.service.ICalculateProfitService;
import com.aec.amazon.profit.service.IProfitCfgService;
import com.aec.amazon.profit.service.IProfitService;
import com.aec.amazon.util.AmzDateUtils;
import com.aec.common.GeneralUtil;
import com.aec.common.mvc.BizException;
import com.aec.common.mvc.FileUpload;
import com.aec.common.pojo.entity.Picture;
import com.aec.common.result.Result;
import com.aec.common.service.IPictureService;
import com.aec.common.user.UserInfo;
import feign.FeignException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerException;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.*;
import java.util.function.Function;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

/**
 * <p>
 * 产品信息 服务实现类
 * </p>
 *
 * @author aec team
 * @since 2022-05-27
 */
@Service
public class ProductInfoServiceImpl extends ServiceImpl<ProductInfoMapper, ProductInfo> implements IProductInfoService {
    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(ProductInfoServiceImpl.class);
    @Autowired
    IProductInOptService iProductInOptService;
    @Autowired
    IAmazonAuthorityService amazonAuthorityService;
    @Autowired
    ErpClientOneFeignManager erpClientOneFeign;
    @Autowired
    AdminClientOneFeignManager adminClientOneFeign;
    @Autowired
    ProductInfoStatusDefineMapper productInfoStatusDefineMapper;
    @Autowired
    ProductPriceLockedMapper productPriceLockedMapper;
    @Autowired
    IMarketplaceService marketplaceService;
    @Autowired
    ISubmitfeedService submitfeedService;
    @Autowired
    ProductPriceMapper productPriceMapper;
    @Autowired
    ProductInOptMapper productInOptMapper;
    @Autowired
    AmzProductPriceOptMapper amzProductPriceOptMapper;
    @Autowired
    ProductRemarkHistoryMapper productRemarkHistoryMapper;
    @Autowired
    AmzInventoryCountryReportMapper amzInventoryCountryReportMapper;
	@Autowired
	ProductInProfitMapper productInProfitMapper;
	@Autowired
	ProductInOrderMapper productInOrderMapper;
	@Autowired
	IProfitCfgService profitCfgService;
	@Autowired
	DimensionsInfoMapper dimensionsInfoMapper;
	@Autowired
	ICalculateProfitService calculateProfitService;
	@Autowired
	IProfitService profitService;
	@Autowired
	IExchangeRateHandlerService exchangeRateHandlerService;
	@Autowired
	com.aec.amazon.profit.fact.ProfitFactService profitFactService;
	@Autowired
	IShipInboundTransService shipInboundTransService;
	@Autowired
	AmzAmountDescriptionMapper amzAmountDescriptionMapper;
	@Resource
	IOrderManagerService orderManagerService;
	@Autowired
	FBAStorageFeeReportMapper fBAStorageFeeReportMapper;
	@Autowired
	IAmzFinUserItemDataService iAmzFinUserItemDataService;
	@Autowired
	IPictureService iPictureService;
	@Autowired
	ProductInTagsMapper productInTagsMapper;
	@Autowired
	ProductFollowMapper productFollowMapper;
	@Autowired
	FollowOfferChangeMapper followOfferChangeMapper;
	@Autowired
	FileUpload fileUpload;
	@Autowired
	SalesProfitBridge salesProfitBridge;
	@Override
	public List<ProductInfo> selectBySku(String sku, String marketplaceid, String amazonAuthId) {
		// TODO Auto-generated method stub
		QueryWrapper<ProductInfo> query=new QueryWrapper<ProductInfo>();
		query.eq("sku", sku);
		if(StrUtil.isNotBlank(marketplaceid)) {
			query.eq("marketplaceid", marketplaceid);
		}
		query.eq("amazonAuthId", amazonAuthId);
		List<ProductInfo> list = this.baseMapper.selectList(query);
		if(list!=null&&list.size()>0) {
			return list;
		}else {
			return null;
		}
	}
	@Override
	public List<ProductInfo> selectByMSku(String sku, String marketplaceid,String groupid,String shopid) {
		// TODO Auto-generated method stub
		if(StrUtil.isBlank(groupid)) {
			groupid=null;
		}
		List<ProductInfo> list = this.baseMapper.selectByMSku(sku,marketplaceid,groupid,shopid);
		if(list!=null&&list.size()>0) {
			return list;
		}else {
			return null;
		}
	}
	@Override
	public ProductInfo productOnlyone(String amazonAuthId, String sku, String marketplaceid) {
		// TODO Auto-generated method stub
		List<ProductInfo> list = selectBySku(sku,marketplaceid,amazonAuthId);
		if(list!=null&&list.size()>0) {
			return list.get(0);
		}else {
			return null;
		}
	}
	
	@Override
	public List<ProductInfo> selectByAsin(String amazonAuthId, String asin, String marketplaceid) {
		// TODO Auto-generated method stub
		QueryWrapper<ProductInfo> query=new QueryWrapper<ProductInfo>();
		query.eq("asin", asin);
		query.eq("marketplaceid", marketplaceid);
		query.eq("amazonAuthId", amazonAuthId);
		query.eq("invalid", false);
		List<ProductInfo> list = this.baseMapper.selectList(query);
		if(list!=null&&list.size()>0) {
			return list;
		}else {
			return null;
		}
	 
	}
	@Override
	public String getMSKU(String amazonAuthId,  String marketplaceid,String sku) {
		// TODO Auto-generated method stub
		QueryWrapper<ProductInfo> query=new QueryWrapper<ProductInfo>();
		query.eq("sku", sku);
		query.eq("marketplaceid", marketplaceid);
		query.eq("amazonAuthId", amazonAuthId);
		 List<ProductInfo> result = this.baseMapper.selectList(query);
		 ProductInfo info =null;
		 if(result!=null&&result.size()>0) {
			 info=result.get(0);
		 }
		if(info==null) {
			return null;
		}
		ProductInOpt opt = iProductInOptService.getById(info.getId());
		if(opt!=null&&StrUtil.isNotBlank(opt.getMsku())) {
			return opt.getMsku();
		}else {
			return info.getSku();
		}
	 
	}
	
	public List<Map<String, Object>> findShopSku(String shopid, String sku) {
		return this.baseMapper.findShopSku(shopid, sku);
	}
	
	
    public List<String> getPidListByTagList(List<String> taglist,Object shopid,Object amazonAuthId,Object groupid,Object groupList,Object marketplace,Boolean withouttag) {
    	if(taglist!=null && taglist.size()>0) {
			Result<List<String>> results=null;
			String without=withouttag?"true":"false";
			HashMap<String,Object> param=new HashMap<String,Object>();
			try {
				if(taglist!=null&&taglist.size()>0) {
					results = erpClientOneFeign.getMskuByTagList(without,taglist);
				}
			} catch (Exception e) {
				e.printStackTrace();
			}
			if(Result.isSuccess(results)&&results!=null ){
				List<String> mskulist=results.getData();
				if( mskulist!=null && mskulist.size()>0) {
					param.put("mskulist", mskulist);
				}
			}
			param.put("taglist", taglist);
			param.put("shopid", shopid);
			param.put("amazonAuthId", amazonAuthId);
			if(groupid!=null&&StrUtil.isNotBlank(groupid.toString())) {
				param.put("groupid", groupid);
			}
			param.put("groupList", groupList);
			param.put("without", without);
			List<String> pidlist=	productInTagsMapper.getPidList(param);
			return pidlist;
		}
    	return null;
    }
    
	@Override
	public IPage<AmzProductListVo> getListByUser(UserInfo userinfo, ProductListQuery query, Map<String, Object> parameter) {
		// TODO Auto-generated method stub
		parameter.put("shopid", userinfo.getCompanyid());
		List<String> taglist = query.getTaglist();//123,456,122,
		if(parameter.get("groupList")!=null) {
			@SuppressWarnings("unchecked")
			List<String> groupList = (List<String>)parameter.get("groupList");
			if(groupList.size()==0) {
				parameter.put("groupList",null);
			}
		}
		if(taglist!=null&&taglist.size()>0) {
			parameter.put("pidlist",getPidListByTagList(taglist
					,parameter.get("shopid")
					,parameter.get("amazonAuthId")
					,parameter.get("groupid")
					,parameter.get("groupList")
					,Arrays.asList(parameter.get("marketplace")),false));
		}
		IPage<AmzProductListVo> productList = this.baseMapper.selectDetialByAuth(query.getPage(),parameter);
		if(productList!=null && productList.getRecords()!=null && !productList.getRecords().isEmpty() &&!query.getDownloadMSku()) {
			handleProductListVo(userinfo,parameter,productList.getRecords());
		}
		return productList;
	}
	
	@Override
	public List<AmzProductListVo> getListDetailByUser(UserInfo userinfo, ProductListQuery query, Map<String, Object> parameter) {
		// TODO Auto-generated method stub
		parameter.put("shopid", userinfo.getCompanyid());
		List<String> taglist = query.getTaglist();//123,456,122,
		if(parameter.get("groupList")!=null) {
			@SuppressWarnings("unchecked")
			List<String> groupList = (List<String>)parameter.get("groupList");
			if(groupList.size()==0) {
				parameter.put("groupList",null);
			}
		}
		if(taglist!=null&&taglist.size()>0) {
			parameter.put("pidlist",getPidListByTagList(taglist
					,parameter.get("shopid")
					,parameter.get("amazonAuthId")
					,parameter.get("groupid")
					,parameter.get("groupList")
					,Arrays.asList(parameter.get("marketplace")),false));
		}
		List<AmzProductListVo> productList = this.baseMapper.selectDetialByAuth(parameter);
		if(productList!=null  && productList.size()>0) {
			handleProductListVo(userinfo,parameter,productList);
		}
		return productList;
	}
    public void handleProductListVo(UserInfo userinfo,Map<String, Object> parameter,List<AmzProductListVo> list) {
    	List<AmzProductListVo> euVolist=new LinkedList<AmzProductListVo>();
    	List<Map<String,Object>> skulist=new LinkedList<Map<String,Object>>();
    	List<String> mskuList=new ArrayList<String>();
		Result<Map<String,Object>> tagnamelistResult=adminClientOneFeign.findTagsName(userinfo.getCompanyid());
		Map<String, String> userNameMap = adminClientOneFeign.getAllUserName();
		boolean haseu=false;
		LambdaQueryWrapper<AmzInventoryCountryReport> queryWrapper2=new LambdaQueryWrapper<AmzInventoryCountryReport>();
		for(AmzProductListVo item:list) {
			item.setChangeprice(item.getLandedAmount());
			item.setItemshow(false);
			if(item.getOwner()!=null) {
				item.setOwnername(userNameMap.get(item.getOwner()));
			}
			if(item.getOptstatuscolor()!=null) {
				item.setOptstatuscolor(GeneralUtil.getColorType(item.getOptstatuscolor()).toString());
			}
			if(item.getRegion().equals("EU")) {
				 haseu=true;
				 euVolist.add(item);
				 LambdaQueryWrapper<AmzInventoryCountryReport> orone = queryWrapper2.or();
				 orone.eq(AmzInventoryCountryReport::getAuthid, item.getAmazonAuthId());
				 orone.eq(AmzInventoryCountryReport::getSku, item.getSku());
			}
			mskuList.add(item.getMsku());
			Map<String, Object> myparameter = new HashMap<String, Object>();
			String sku = item.getSku();
			String marketplaceid = item.getMarketplaceid();
			String groupid = item.getGroupid();
			myparameter.put("sku", sku);
			myparameter.put("marketplaceid", marketplaceid);
			myparameter.put("groupid", groupid);
			myparameter.put("shopid", userinfo.getCompanyid());
			skulist.add(parameter);
		}
		if(haseu) {
			List<AmzInventoryCountryReport> eulist = amzInventoryCountryReportMapper.selectList(queryWrapper2);
			if(eulist!=null && eulist.size()>0) {
				Map<String,List<AmzInventoryCountryReport>>  countryinv=new HashMap<String,List<AmzInventoryCountryReport>>();
				for (int i = 0; i < eulist.size(); i++) {
					AmzInventoryCountryReport items = eulist.get(i);
					String ckey=items.getAuthid().toString()+items.getSku();
					List<AmzInventoryCountryReport> clist = countryinv.get(ckey);
					if(clist==null) {
						clist=new LinkedList<AmzInventoryCountryReport>();
					}
					clist.add(items);
					countryinv.put(ckey, clist);
				}
				for(AmzProductListVo item:euVolist) {
					String ckey=item.getAmazonAuthId().toString()+item.getSku();
					List<AmzInventoryCountryReport> clist = countryinv.get(ckey);
					if(clist!=null&&clist.size()>0) {
						int sum=0;
						for(AmzInventoryCountryReport items:clist) {
							if(items.getCountry().equals("DE") || items.getCountry().equals("PL")) {
								sum+=items.getQuantity();
							}
							if(items.getCountry().equals(item.getCountry())) {
								item.setCountryinv(items.getQuantity());
							}
						}
						item.setCzinv(sum);
					}
					
				}
			}
			
		}
		try {
			if(mskuList.size()>0) {
				Result<Map<String,String>> materialTagsIdsListResult  =erpClientOneFeign.getTagsIdsListByMsku(userinfo.getCompanyid(),mskuList);
				if(materialTagsIdsListResult!=null&&Result.isSuccess(materialTagsIdsListResult)
						&&tagnamelistResult!=null&&Result.isSuccess(tagnamelistResult)) {
					Map<String, Object> tagsNameMap = tagnamelistResult.getData();
					Map<String,String> mskuTagsIdsMap=materialTagsIdsListResult.getData();
						for(AmzProductListVo item:list) {
						    List<String> tags=new ArrayList<String>();
							if(item.getTagids()!=null) {
								tags.addAll(Arrays.asList(item.getTagids().split(",")));
							}
							if(mskuTagsIdsMap!=null && mskuTagsIdsMap.get(item.getMsku())!=null) {
								String mtags=mskuTagsIdsMap.get(item.getMsku());
								List<String> tagids = Arrays.asList(mtags.split(","));
								for(String tagid:tagids) {
                                    if(!tags.contains(tagid)) {
                                    	tags.add(tagid);
                                    }
								}
								
							}
							if(tags.size()>0) {
								List<Map<String, Object>> tagNameList = new ArrayList<Map<String,Object>>();
								for(String id:tags) {
									if(StrUtil.isNotBlank(id)) {
										Object tagobj = tagsNameMap.get(id);
										if(tagobj!=null) {
											tagNameList.add(BeanUtil.beanToMap(tagobj));
										}
									}
								}
								if(tagNameList.size()>0) {
									tagNameList.sort(new Comparator<Map<String, Object>>() {
										@Override
										public int compare(Map<String, Object> o1, Map<String, Object> o2) {
											// TODO Auto-generated method stub
											return o1.get("sort").toString().compareTo(o2.get("sort").toString());
										}
										
									});
									item.setTagNameList(tagNameList);
								}
							}
						}
				}
			}
		}catch(Exception e) {
			e.printStackTrace();
		}
         getWeekOtherCostForSKU(userinfo, list,skulist,mskuList);
    }
    
    
	public IPage<AmzProductListVo> getListParentByUser(UserInfo userinfo, ProductListQuery query, Map<String, Object> parameter) {
		// TODO Auto-generated method stub
		parameter.put("shopid", userinfo.getCompanyid());
		List<String> taglist = query.getTaglist();//123,456,122,
		if(parameter.get("groupList")!=null) {
			@SuppressWarnings("unchecked")
			List<String> groupList = (List<String>)parameter.get("groupList");
			if(groupList.size()==0) {
				parameter.put("groupList",null);
			}
		}
		if(taglist!=null&&taglist.size()>0) {
			parameter.put("pidlist",getPidListByTagList(taglist
					,parameter.get("shopid")
					,parameter.get("amazonAuthId")
					,parameter.get("groupid")
					,parameter.get("groupList")
					,Arrays.asList(parameter.get("marketplace")),false));
		}
		Set<String> set=new HashSet<String>(Arrays.asList("amazonAuthId","marketplaceid","parentAsin","name","image","landed_amount","landed_currency","changeprice",
				"averageSalesDay","averageSalesWeek","averageSalesMonth","listing_currency","sumweek","summonth","orderweek","sales15","ordermonth","sessions",
				"sessionrate","unitsordered7","advimpr","advsales","advcpc","advclick","advspc","advspend","advctr","advacos","afn_fulfillable_quantity",
				"buybox","prorate","profitrate","profitall","proprate","marketplacename","pointName","groupname","newprorate","country","marketindex"
				));
		 
		if(!set.contains(query.getSort()) ) {
			query.setSort("sku,marketindex");
		}
		IPage<AmzProductListVo> productList = this.baseMapper.selectParentDetialByAuth(query.getPage(),parameter);
		 for(AmzProductListVo item:productList.getRecords()) {
			 parameter.put("parentasin", item.getParentAsin());
			 parameter.put("amazonAuthId", item.getAmazonAuthId());
			 parameter.put("marketplace", item.getMarketplaceid());
			 parameter.put("isparent", null);
			 //List<AmzProductListVo> children = this.baseMapper.selectDetialByAuth(parameter);
			 //this.handleProductListVo(userinfo, parameter, children);
			 item.setLandedCurrency(GeneralUtil.formatCurrency(item.getLandedCurrency()));
			 //item.setChildren(children);
			 item.setHasChildren(true);
		 }
		return productList;
	}
	@Override
	public IPage<ProductInfoListVo> findByCondition(ProductListDTO dto) {
		if(StrUtil.isEmpty(dto.getSearch())) {
			dto.setSearch(null);
		}else {
			dto.setSearch("%"+dto.getSearch()+"%");
		}
		AmazonAuthority auth =null;
		if(StrUtil.isBlankOrUndefined(dto.getSellerid())) {
			  auth = amazonAuthorityService.selectByGroupAndMarket(dto.getGroupid(), dto.getMarketplaceid());
		}else {
			  auth = amazonAuthorityService.selectBySellerId(dto.getSellerid());
			  if(auth!=null) {
				  dto.setGroupid(auth.getGroupid());
			  }
		}
		if(auth!=null)dto.setAmazonauthid(auth.getId());
		IPage<ProductInfoListVo> list = this.baseMapper.findByCondition(dto.getPage(),dto);
		String ftype=dto.getFtype();
		if(dto.getWarehouseid()!=null&&"shipment".equals(ftype)) {
			String warehouseid = dto.getWarehouseid();
			for(ProductInfoListVo item:list.getRecords()) {
				if(item.getId()!=null) {
					if("1".equals(item.getIssfg())) {
						String materialid=item.getId();
						Result<Integer> data = erpClientOneFeign.getAssemblyCanAction(materialid, warehouseid,dto.getShopid());
						item.setWillfulfillable(data.getData());
					}
				}
			}
		}
		return list;
	}
	
	@Override
	public Map<String, Object> findNameAndPicture(String sku_p, String marketplaceid, String groupid) {
		// TODO Auto-generated method stub
		return this.baseMapper.findNameAndPicture(sku_p,marketplaceid,groupid);
	}
	public void getWeekOtherCostForSKU(UserInfo user, List<AmzProductListVo> productList, List<Map<String, Object>> skulist, List<String> mskuList) {
		if (productList != null) {
			List<Map<String, Object>> allItemList = null;
			if(skulist!=null&&skulist.size()>0) {
				allItemList=iAmzFinUserItemDataService.getFinDataLastWeek(skulist);
			}
			Map<String, Map<String, Object>> mskuDimInfoMap=null;
			if(mskuList!=null&&mskuList.size()>0) {
    	    	 mskuDimInfoMap = erpClientOneFeign.getMaterialBySKUAction(user.getCompanyid(),mskuList);
    	    }
			Map<String,List<Map<String, Object>>> itemMap=new HashMap<String,List<Map<String, Object>>>();
			if(allItemList!=null) {
				for(Map<String, Object> item:allItemList) {
					String sku=item.get("sku").toString();
					String marketplaceid=item.get("marketplaceid").toString();
					String groupid=item.get("groupid").toString();
					String key=sku+marketplaceid+groupid;
					List<Map<String, Object>> list = itemMap.get(key);
					if(list==null) {
						list=new LinkedList<Map<String,Object>>();
					}
					list.add(item);
					itemMap.put(key, list);
				}
			}
			for (AmzProductListVo  item : productList) {
				Map<String, Object> parameter = new HashMap<String, Object>();
				String sku = item.getSku();
				String marketplaceid = item.getMarketplaceid();
				String groupid = item.getGroupid();
				parameter.put("sku", sku);
				parameter.put("marketplaceid", marketplaceid);
				parameter.put("groupid", groupid);
				parameter.put("shopid", user.getCompanyid());
				BigDecimal otherCost = new BigDecimal("0");// 每个sku对应的othercost
				String key=sku+marketplaceid+groupid;
				List<Map<String, Object>> itemList = itemMap.get(key);
				if (itemList != null) {
					for (Map<String, Object> itemFin : itemList) {
						String currency = itemFin.get("currency").toString();
						String amount = itemFin.get("amount").toString();
						// 货币转换，转换为当前sku所对应的国家货币
						otherCost = otherCost.add(exchangeRateHandlerService.changeCurrencyByLocal(currency, item.getLandedCurrency(), new BigDecimal(amount), 2));
					}
					item.setOthercost(otherCost);
				}
				parameter.put("pid", item.getId());
				parameter.put("myprice", item.getLandedAmount());
				parameter.put("productpricetype", "has");
				parameter.put("onlymargin", "has");
				
				item.setInSnl(profitService.checkLight(item.getCountry(), true, item.getLandedAmount(),item.getPgroup()!=null?item.getPgroup():item.getTypename())?"1":null);
				ProductInfo info =new ProductInfo();
				info.setAmazonAuthId(new BigInteger(item.getAmazonAuthId()));
				info.setId(item.getId());
				info.setSku(item.getSku());
				info.setAsin(item.getAsin());
				info.setInSnl(profitService.checkLight(item.getCountry(), true, item.getLandedAmount(),item.getPgroup()!=null?item.getPgroup():item.getTypename()));
				info.setName(item.getName());
				info.setTypename(item.getTypename());
				info.setManufacturer(item.getManufacturer());
				info.setMarketplaceid(item.getMarketplaceid());
				AmazonAuthority auth = amazonAuthorityService.getById(info.getAmazonAuthId());
				ProductInOpt opt =null;
				if(item.getProfitid()!=null){
					opt =new ProductInOpt();
					opt.setPid(new BigInteger(item.getId()));
					opt.setProfitid(new BigInteger(item.getProfitid()));
				}
		        parameter.put("msku",item.getMsku());
		        parameter.put("productInProfit",null);
		        parameter.put("info",info);
		        parameter.put("proopt",opt);
		        parameter.put("auth",auth);
				try {
		    	    
		    	    if(mskuDimInfoMap!=null &&mskuDimInfoMap.get(item.getMsku().trim())!=null) {
		    	    	parameter.put("mskuDim",mskuDimInfoMap.get(item.getMsku().trim()));
		    	    }
				} catch (FeignException e) {
					 throw new BizException(BizException.getMessage(e, "本地SKU异常"));
				}
				
				this.showProfitDetial(parameter);
			 
			    if(parameter.get("profit" )!=null) {
			    		item.setNewprorate(parameter.get("profit").toString());
						item.setParam(parameter);
			    }

				item.setLandedCurrency(GeneralUtil.formatCurrency(item.getLandedCurrency()));
			} 
		}
	}



	@Override
	public List<ProductInfoStatusDefine> getProStatusList(String shopid) {
		List<ProductInfoStatusDefine> list = productInfoStatusDefineMapper.getProStatusByShop(shopid);
		return list;
	}

	@Override
	@CacheEvict(value = { "ProductInfoCache" }, allEntries = true)
	public Map<String, Object> updateProductPrice(UserInfo user, Map<String, Object> map, String ftype) {
		String productid= map.get("productid").toString();
		ProductPriceLocked locked = productPriceLockedMapper.selectById(productid);
		if(locked!=null) {
			if(locked.getDisable()==true && locked.getEndtime().after(new Date())==true) {
				throw new BizException("当前含有未失效的冻结调价,如需操作请先去取消冻结!");
			}
		}
		ProductInfo proinfo = this.baseMapper.selectById(productid);
		BigDecimal oldprice = proinfo.getPrice();
		// String groupid=request.getParameter("groupid");
		String authid = proinfo.getAmazonAuthId().toString();
		String sku = proinfo.getSku();
		String marketplaceid = proinfo.getMarketplaceid();
		AmazonAuthority auth = null;
		if (StrUtil.isNotEmpty(authid)) {
			auth = amazonAuthorityService.getById(authid);
		}
		if(!auth.getShopId().equals(user.getCompanyid())) {
			throw new BizException("您已切换用户请刷新后重试!");
		}
		map.put("auth", auth);
		map.put("sku", sku);
		ByteArrayOutputStream priceXml=null;
		try {
			priceXml = FeedFileProductPriceXML.getFile(map, ftype);
		} catch (TransformerException e) {
			// TODO Auto-generated catch block
			throw new BizException("XML格式生成失败!");
		} catch (ParserConfigurationException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
			throw new BizException("XML格式生成失败!");
		}
		AmzSubmitFeedQueue response = null;
		if (priceXml != null && auth != null && user != null && StrUtil.isNotEmpty(marketplaceid)) {
			Marketplace marketplace = marketplaceService.getById(marketplaceid);
			auth.setMarketPlace(marketplace);
			response = submitfeedService.SubmitFeedQueue(priceXml, "productPrice"+sku, auth, FeedFileProductPriceXML.type, user,null);
		} else {
			throw new BizException("系统改价出现异常，未能正常提交至亚马逊!");
		}
		Map<String, Object> maps = new HashMap<String, Object>();
		// 当永久调价时同步更新价格。
		String standardPrice=map.get("standardPrice").toString();
		String businessprice = null;
		String businesstype=null;
		String bussinesslist=null;
		if("isBusiness".equals(ftype)) {
			if(map.containsKey("businessprice")&&map.get("businessprice")!=null) {
				businessprice=map.get("businessprice").toString();
				if(map.containsKey("businesslist")&&map.get("businesslist")!=null) {
					businesstype=map.get("businesstype").toString();
					bussinesslist=map.get("businesslist").toString();
				}
			}
			
		}
		if (StrUtil.isNotEmpty(sku) && StrUtil.isNotEmpty(marketplaceid) && auth != null&&standardPrice!=null) {
			BigDecimal updateprice = new BigDecimal(standardPrice);
			List<ProductPrice> propriceList = productPriceMapper.selectBySkuAndSeller(sku, marketplaceid, auth.getSellerid());
			if (propriceList != null && propriceList.size() > 0) {
				for (int i = 0; i < propriceList.size(); i++) {
					propriceList.get(i).setLandedAmount(updateprice);
					propriceList.get(i).setListingAmount(updateprice);
					propriceList.get(i).setShippingAmount(updateprice);
					productPriceMapper.updateById(propriceList.get(i));
				}
			}
				ProductInOpt productOpt = null;
				if (StrUtil.isNotEmpty(productid)) {
					productOpt = productInOptMapper.selectById(productid);
				}
				if (productOpt != null) {
					productOpt.setBuyprice(updateprice);
					if("isBusiness".equals(ftype)) {
						if(map.get("submittype")!=null&&"deletebusiness".equals(map.get("submittype").toString())) {
							productOpt.setBusinessprice(null);	
							productOpt.setBusinesstype(null);
							productOpt.setBusinesslist(null);
						}else {
							if(businessprice!=null) {
								productOpt.setBusinessprice(new BigDecimal(businessprice));	
							}
							if(bussinesslist!=null) {
								productOpt.setBusinesstype(businesstype);
								productOpt.setBusinesslist(bussinesslist);
							}
						}
						
					}
					productInOptMapper.updateById(productOpt);
				}else {
					productOpt = new ProductInOpt();
					productOpt.setPid(new BigInteger(productid));
					productOpt.setBuyprice(updateprice);
					if("isBusiness".equals(ftype)) {
						if(map.get("submittype")!=null&&"deletebusiness".equals(map.get("submittype").toString())) {
							productOpt.setBusinessprice(null);	
							productOpt.setBusinesstype(null);
							productOpt.setBusinesslist(null);
						}else {
							if(businessprice!=null) {
								productOpt.setBusinessprice(new BigDecimal(businessprice));	
							}
							if(bussinesslist!=null) {
								productOpt.setBusinesstype(businesstype);
								productOpt.setBusinesslist(bussinesslist);
							}
						}
					}
					productInOptMapper.insert(productOpt);
				} 
				if (proinfo != null) {
					proinfo.setPrice(updateprice);
					this.baseMapper.updateById(proinfo);
				}
			}
		

		if ("isForever".equals(ftype)) {
			ftype = "forever";
		} else if("isFortime".equals(ftype)) {
			ftype = "times";
		} else if("isBusiness".equals(ftype)) {
			ftype = "business";
		}
		String submissionid =  response.getId();
		Map<String, Object> map2 = new HashMap<String, Object>();
		map2.put("oldstandardprice",oldprice);
		map2.put("standardprice", map.get("standardPrice"));
		map2.put("saleprice", map.get("salesPrice"));
		map2.put("starttime", map.get("startDate"));
		map2.put("endtime", map.get("endDate"));
		map2.put("businessprice",map.get("businessprice"));
		if(map.get("submittype")!=null&&"deletebusiness".equals(map.get("submittype").toString())) {
			map2.put("businesstype", "delete");
			map2.put("businesslist","");
		}else {
			map2.put("businesstype", map.get("businesstype"));
			map2.put("businesslist", map.get("businesslist"));
		}
		map2.put("userid", user.getId());
		map2.put("ftype", ftype);
		 if (StrUtil.isNotEmpty(productid) && StrUtil.isNotEmpty(submissionid)) {
			map2.put("pid", productid);
			map2.put("submissionid", submissionid);
			// 向历史操作表中插入数据
			this.optProductPrice(map2);
			maps.put("msg", "操作成功");
			if(StrUtil.isNotEmpty(submissionid)) {
				maps.put("submissionid", submissionid);
			}
		 }
		return maps;
		
	}
	
	 
		
		public void optProductPrice(Map<String, Object> map) {
			AmzProductPriceOpt productprice=new AmzProductPriceOpt();
			productprice.setPid(map.get("pid").toString());
			productprice.setFeedSubmissionId(map.get("submissionid").toString());
			productprice.setOperator(map.get("userid").toString());
			productprice.setOpttime(new Date());
			String ftype=map.get("ftype").toString();
			productprice.setFtype(ftype);
			if(map.get("saleprice")!=null && StrUtil.isNotBlank(map.get("saleprice").toString())){
				BigDecimal saleprice=new BigDecimal(map.get("saleprice").toString());
				productprice.setSaleprice(saleprice);
			}
			if( ftype.equals("forever")&&map.get("oldstandardprice")!=null){
				BigDecimal oldstandardprice=new BigDecimal(map.get("oldstandardprice").toString());
				productprice.setOldstandardprice(oldstandardprice);
			}
			if(map.get("standardprice")!=null&&StrUtil.isNotBlank(map.get("standardprice").toString())){
				BigDecimal standardprice=new BigDecimal(map.get("standardprice").toString());
				productprice.setStandardprice(standardprice);
			}
		
			if(map.get("businessprice")!=null&&StrUtil.isNotBlank(map.get("businessprice").toString())){
				BigDecimal businessprice=new BigDecimal(map.get("businessprice").toString());
				productprice.setBusinessprice(businessprice);
			}
			if(map.get("businesstype")!=null){
				productprice.setBusinesstype(map.get("businesstype").toString());
			}
			if(map.get("businesslist")!=null){
				productprice.setBusinesslist(map.get("businesslist").toString());
			}
			if(map.get("starttime")!=null &&StrUtil.isNotBlank(map.get("starttime").toString())){
				Date starttime = GeneralUtil.getDatez(map.get("starttime").toString()) ;
				productprice.setStarttime(starttime);
			}
			if(map.get("endtime")!=null&&StrUtil.isNotBlank(map.get("endtime").toString())){
				Date endtime = GeneralUtil.getDatez(map.get("endtime").toString()) ;
				productprice.setEndtime(endtime);
			}
			if(map.get("remark")!=null&&StrUtil.isNotBlank(map.get("remark").toString())){
				productprice.setRemark(map.get("remark").toString());
			}
			amzProductPriceOptMapper.insert(productprice);
		}

		@Override
		@CacheEvict(value = { "ProductInfoCache" }, allEntries = true)
		public int updateUpdateRemark(String id, String remark, String ftype, String userid) {
			int result=0;
			ProductInOpt old = productInOptMapper.selectById(id);
			if (old == null) {
				ProductInOpt product = new ProductInOpt();
				product.setPid(new BigInteger(id));
				if ("pro".equals(ftype)) {
					product.setRemark(remark);
				}
				if ("price".equals(ftype)) {
					product.setPriceremark(remark);
				}
				product.setDisable(false);
				product.setLastupdate(new Date());
				result= productInOptMapper.insert(product);
			} else {
				if ("pro".equals(ftype)) {
					old.setRemark(remark);
				}
				if ("price".equals(ftype)) {
					old.setPriceremark(remark);
				}
				old.setLastupdate(new Date());
				result=productInOptMapper.updateById(old);
			}
			if(result>0) {
				ProductRemarkHistory history=new ProductRemarkHistory();
				history.setPid(id);
				history.setFtype(ftype);
				history.setOperator(userid);
				history.setOpttime(new Date());
				history.setRemark(remark);
				productRemarkHistoryMapper.insert(history);
				return result;
			}else {
				return 0;
			}
		}

		@Override
		public Map<String, Object> saveProductPriceLocked(String pid, String userid, String price, String days) {
			Map<String,Object> map=new HashMap<String, Object>();
			ProductPriceLocked oldentity = productPriceLockedMapper.selectById(pid);
			Date times = GeneralUtil.getDatez(days);
			int result=0;
			if(oldentity!=null) {
				oldentity.setDisable(true);
				oldentity.setPid(pid);
				oldentity.setOperator(userid);
				oldentity.setOpttime(new Date());
				oldentity.setPrice(new BigDecimal(price));
				oldentity.setStarttime(new Date());
				oldentity.setEndtime(times);
				result = productPriceLockedMapper.updateById(oldentity);
				map.put("obj", oldentity);
			}else {
				ProductPriceLocked record=new ProductPriceLocked();
				record.setDisable(true);
				record.setPid(pid);
				record.setOperator(userid);
				record.setOpttime(new Date());
				record.setPrice(new BigDecimal(price));
				record.setStarttime(new Date());
				record.setEndtime(times);
				result = productPriceLockedMapper.insert(record);
				map.put("obj", record);
			}
			if(result>0) {
				map.put("isok", "true");
			}else {
				map.put("isok", "false");
				map.put("obj", null);
			}
			return map;
		}

		@Override
		public Map<String, Object> deleteProductPriceLocked(String pid, String userid) {
			Map<String,Object> map=new HashMap<String, Object>();
			ProductPriceLocked entity = productPriceLockedMapper.selectById(pid);
			entity.setDisable(false);
			entity.setOperator(userid);
			entity.setOpttime(new Date());
			entity.setEndtime(new Date());
			int res = productPriceLockedMapper.updateById(entity);
			if(res>0) {
				map.put("isok", "true");
			}else {
				map.put("isok", "false");
			}
			return map;
		}
		
		@Override
		@SuppressWarnings("unchecked")
		public void showProfitDetial(Map<String, Object> map) {
			if(map.get("pid")==null||map.get("myprice")==null) {
				return;
			}
			String pid = map.get("pid").toString();
			BigDecimal myprice = new BigDecimal(map.get("myprice").toString());
			ProductInProfit productInProfit =map.get("productInProfit")!=null?(ProductInProfit) map.get("productInProfit"):null;
			ProductInfo info = (ProductInfo) map.get("info");
			ProductInOpt proopt =map.get("proopt")!=null? (ProductInOpt) map.get("proopt"):null;
			AmazonAuthority auth = (AmazonAuthority) map.get("auth");
			String msku=map.get("msku").toString().trim();
			String profitcfgid=null;
			//使用opt上面带的利润id(假如设置了)
			if(proopt!=null) {
				if(proopt.getProfitid()!=null) {
					profitcfgid=proopt.getProfitid().toString();
				}
			} 
			if(StrUtil.isEmpty(profitcfgid)) {
				profitcfgid = profitCfgService.findDefaultPlanIdByGroup(auth.getGroupid());
			}
		    String costDetailStr = null;
		    	BigDecimal cost =new BigDecimal("0");
				DimensionsInfo dim_local = null;
				if(map.get("mskuDim")!=null) {
					Map<String, Object> data = (Map<String, Object>) map.get("mskuDim");
						String length=data.get("length")!=null?data.get("length").toString():"0";
						String width=data.get("width")!=null?data.get("width").toString():"0";
						String height=data.get("height")!=null?data.get("height").toString():"0";
						String weight=data.get("weight")!=null?data.get("weight").toString():"0";
						dim_local = new DimensionsInfo();
						dim_local.setHeight(new BigDecimal(height));
						dim_local.setLength(new BigDecimal(length));
						dim_local.setWidth(new BigDecimal(width));
						dim_local.setWeight(new BigDecimal(weight));
						dim_local.setHeightUnits("cm");
						dim_local.setLengthUnits("cm");
						dim_local.setWidthUnits("cm");
						dim_local.setWeightUnits("kg");
						cost=data.get("cost")!=null?new BigDecimal(data.get("cost").toString()):null;
				}
				
			if (productInProfit != null&&map.get("productpricetype")==null) {
				map.put("profit", productInProfit.getMarginWeek() + "%");
				if(map.get("onlymargin")==null) {
					ProductInOrder order = productInOrderMapper.selectById(pid);
					if (order != null) {
						BigDecimal priceweek = order.getPriceWeek();
						Integer saleseven = order.getSalesSeven();
						if (saleseven != 0) {
							BigDecimal avgsales = priceweek.divide(new BigDecimal(saleseven), 2, RoundingMode.HALF_EVEN);
							map.put("avgsales", avgsales);
						} else {
							map.put("avgsales", myprice);
							map.put("isLocalPrice", 1);
						}
					}
					map.put("productopt", proopt);

					map.put("profitcfg", productInProfit.getPlanName());
					map.put("dimensionsInfo", productInProfit.getDimensions());
					map.put("dimensionsWeight", productInProfit.getWeight());
					costDetailStr = productInProfit.getCostdetail();
				}
				map.put("costDetailMapPofit", productInProfit.getCostdetail());
			} else {
				CostDetail costDetail = calculateProfitService.getProfit(info, myprice, auth,dim_local,cost,profitcfgid);
				if(costDetail==null) {
					return ;
				}
				map.put("profit", costDetail.getMargin());
				if(map.get("onlymargin")==null) {
					costDetailStr = GeneralUtil.toJSON(costDetail);
					map.put("avgsales", myprice);
					map.put("productopt", proopt);
					map.put("isLocalPrice", 1);
					ProfitConfig profitcfg = profitCfgService.findConfigAction(profitcfgid);
					map.put("profitcfg", profitcfg.getName());
					 if (dim_local!=null) {
							String lengthValue = dim_local.getInputDimensions().getLength().value.toString() + dim_local.getInputDimensions().getLength().units;
							String widthValue = dim_local.getInputDimensions().getWidth().value.toString() + dim_local.getInputDimensions().getWidth().units;
							String heightValue = dim_local.getInputDimensions().getHeight().value.toString() + dim_local.getInputDimensions().getHeight().units;
							String weightValue = dim_local.getInputDimensions().getWeight().value.toString() + dim_local.getInputDimensions().getWeight().units;
							map.put("dimensionsInfo", lengthValue + "-" + widthValue + "-" + heightValue);
							map.put("dimensionsWeight", weightValue);
					} else {
						DimensionsInfo dim_amz = dimensionsInfoMapper.selectById(info.getPageDimensions());
						 if (dim_amz != null) {
							 String lengthValue = dim_amz.getInputDimensions().getLength().value.toString() + dim_amz.getInputDimensions().getLength().units;
							 String widthValue = dim_amz.getInputDimensions().getWidth().value.toString() + dim_amz.getInputDimensions().getWidth().units;
							 String heightValue = dim_amz.getInputDimensions().getHeight().value.toString() + dim_amz.getInputDimensions().getHeight().units;
							 String weightValue = dim_amz.getInputDimensions().getWeight().value.toString() + dim_amz.getInputDimensions().getWeight().units;
							 map.put("dimensionsInfo", lengthValue + "-" + widthValue + "-" + heightValue);
							 map.put("dimensionsWeight", weightValue);
						 }
					}
				}
				map.put("costDetailMap", costDetail);
			}
			if(map.get("onlymargin")==null) {
				Map<String, String> costDetailMap = profitService.jsonToMap(costDetailStr);
				CostDetail costDetail =null;
				if (costDetailMap != null) {
					costDetail = new CostDetail(costDetailMap);
					map.put("costDetailMap", costDetail);
				}
				map.put("profitcfgid", profitcfgid);
				setLocalValue(map,pid,msku);
			}
		}
		
	    public void setLocalValue(Map<String, Object> map,String pid ,String msku) {
			ProductInfo info = this.baseMapper.selectById(pid);
			AmazonAuthority auth = amazonAuthorityService.getById(info.getAmazonAuthId());
			BigDecimal currShipmentFee= new BigDecimal("0");
			BigDecimal currtotal= new BigDecimal("0");
			Marketplace market = marketplaceService.findMapByMarketplaceId().get(info.getMarketplaceid());
			Result<Map<String, Object>> result =null;
			try {
				 result =erpClientOneFeign.getRealityPrice(auth.getShopId(), msku);
			}catch(FeignException e) {
				throw new BizException(BizException.getMessage(e, "获取本地产品价格失败"));
			}
			 
			if(Result.isSuccess(result)) {
				Map<String, Object> mpriceMap = result.getData();
					if(mpriceMap!=null) {
						if(mpriceMap.get("totalamount")!=null) {
							BigDecimal currPrice=new BigDecimal(mpriceMap.get("totalamount").toString());
							BigDecimal repriceRMB=new BigDecimal(mpriceMap.get("totalamount").toString());
							currPrice=exchangeRateHandlerService.changeCurrencyByLocal(auth.getShopId(),"CNY", market.getCurrency(), currPrice);
							currPrice=currPrice.setScale(2, RoundingMode.HALF_UP);
							map.put("reprice",currPrice);
							map.put("repricetime","实时计算,最近10个采购单的均价,第一笔订单的时间:"
							+GeneralUtil.formatDate(AmzDateUtils.getDate(mpriceMap.get("audittime")))+"，对应金额RMB："+repriceRMB);
						}
					}
				}
		 
			Map<String, Object> transFeeMap = shipInboundTransService.shipmentTransFee(auth.getShopId(),info.getMarketplaceid(),auth.getGroupid(),info.getSku());
			if(transFeeMap!=null&&transFeeMap.get("skufeeavg")!=null) {
				Date opttime = AmzDateUtils.getDate(transFeeMap.get("opttime"));
				Object mcurrShipmentFee = transFeeMap.get("skufeeavg");
				if(mcurrShipmentFee!=null) {
					BigDecimal currShipmentFeeRMB=new BigDecimal(mcurrShipmentFee.toString());
					currShipmentFeeRMB=currShipmentFeeRMB.setScale(2, RoundingMode.HALF_UP);
					currShipmentFee=exchangeRateHandlerService.changeCurrencyByLocal(auth.getShopId(),"CNY", market.getCurrency(), currShipmentFeeRMB);
					currShipmentFee=currShipmentFee.setScale(2, RoundingMode.HALF_UP);
					currtotal=currtotal.add(currShipmentFee);
					map.put("reshipmentfee",currShipmentFee);
					map.put("reshipmentfeetime",GeneralUtil.formatDate(opttime));
					map.put("reshipmentfeeRMB",currShipmentFeeRMB);
				}
			}
	 
			  List<OrdersFinancial> listfin = orderManagerService.lastShippedOrderFin(auth,info);
			List<AmzAmountDescription> deslist = amzAmountDescriptionMapper.selectList(null);
			Map<String, String> descName = new HashMap<String, String>();
			for (AmzAmountDescription item : deslist) {
				descName.put(item.getEname(), item.getCname());
			}
			if(listfin!=null) {
				for(int i=0;i<listfin.size();i++) {
					   OrdersFinancial fin = listfin.get(i);
					 if("Commission".equals(fin.getFtype())){
						 BigDecimal ovalue = fin.getAmount().multiply(new BigDecimal("-1"));
						 currtotal=currtotal.add(ovalue);
						 map.put("order_Commission",ovalue);
						 
					 }
		             if("FBAPerUnitFulfillmentFee".equals(fin.getFtype())){
		            	 BigDecimal ovalue = fin.getAmount().multiply(new BigDecimal("-1"));
		            	 currtotal=currtotal.add(ovalue);
		            	 map.put("order_FBAPerUnitFulfillmentFee",ovalue);
					 }
		             if("MarketplaceFacilitatorVAT-Shipping".equals(fin.getFtype())){
		            	 BigDecimal ovalue = fin.getAmount().multiply(new BigDecimal("-1"));
		            	 currtotal=currtotal.add(ovalue);
		            	 map.put("order_vat",ovalue);
		             }
		             map.put("orderid",fin.getAmazonOrderId());
		             if(descName.get(fin.getFtype())!=null) {
		            	 fin.setFtype(descName.get(fin.getFtype()));
		             }
				}
				LambdaQueryWrapper<FBAStorageFeeReport> query=new LambdaQueryWrapper<FBAStorageFeeReport>();
				query.eq(FBAStorageFeeReport::getAmazonauthid, info.getAmazonAuthId());
				query.eq(FBAStorageFeeReport::getAsin, info.getAsin());
				query.eq(FBAStorageFeeReport::getCountryCode, market.getMarket());
				query.orderByDesc(FBAStorageFeeReport::getMonthOfCharge);
				List<FBAStorageFeeReport> fbastorageList = fBAStorageFeeReportMapper.selectList(query);
				if(fbastorageList!=null&&fbastorageList.size()>0) {
					map.put("fbastorage",null);
				}else {
					map.put("fbastorage",null);
				}
				map.put("orderFinDetailList",listfin);
			}
			map.put("groupid",auth.getGroupid());
			map.put("marketplaceid",info.getMarketplaceid());
			map.put("sku",info.getSku());
			map.put("currtotal",currtotal);
	    }
	    
		@Override
		//@Cacheable(value = "productSimpleInfoOnlyone#600" )
		public Map<String, Object> productSimpleInfoOnlyone(String amazonAuthId, String sku, String marketplaceid) {
			// TODO Auto-generated method stub
			Map<String,Object> result=new HashMap<String,Object>();
			ProductInfo info = this.productOnlyone(amazonAuthId, sku, marketplaceid);
			ProductInOpt opt =null;
			String msku=sku;
			if(info!=null&&info.getId()!=null) {
				result.put("name", info.getName());
				result.put("opendate",GeneralUtil.formatDate(AmzDateUtils.getDate(info.getOpenDate())) );
				if(info.getImage()!=null) {
					Picture picture = iPictureService.getById(info.getImage());
					if(picture.getLocation()!=null) {
						result.put("image",picture.getLocation());
					}else {
						result.put("image",picture.getUrl());
					}
				}
				
				opt=iProductInOptService.getById(info.getId());
				
				if(opt!=null&&opt.getMsku()!=null) {
					msku=opt.getMsku();
				}
			}
			result.put("msku",msku);
			return result;
		}
		
		@Override
		public String findMSKUBySKUMarket(String psku, String marketplaceid, String id) {
			// TODO Auto-generated method stub
			return this.baseMapper.findMSKUBySKUMarket(psku, marketplaceid, id);
		}
		@Override
		@CacheEvict(value = { "ProductInfoCache" }, allEntries = true)
		public int productDisable(UserInfo user, String id) {
			ProductInOpt oldone = productInOptMapper.selectById(id);
			if (oldone != null) {
				oldone.setPid(new BigInteger(id));
				oldone.setDisable(true);
				oldone.setLastupdate(new Date());
				oldone.setOperator(new BigInteger(user.getId()));
				return productInOptMapper.updateById(oldone);
			} else {
				ProductInOpt product = new ProductInOpt();
				product.setPid(new BigInteger(id));
				product.setDisable(true);
				product.setLastupdate(new Date());
				product.setOperator(new BigInteger(user.getId()));
				return productInOptMapper.insert(product);
			}
		}
		
		@Override
		@CacheEvict(value = { "ProductInfoCache" }, allEntries = true)
		public int productUnDisable(UserInfo user,String id) {
			ProductInOpt oldone = productInOptMapper.selectById(id);
			if (oldone != null) {
				oldone.setPid(new BigInteger(id));
				oldone.setDisable(false);
				oldone.setLastupdate(new Date());
				oldone.setOperator(new BigInteger(user.getId()));
				return productInOptMapper.updateById(oldone);
			} else {
				ProductInOpt product = new ProductInOpt();
				product.setPid(new BigInteger(id));
				product.setDisable(false);
				product.setLastupdate(new Date());
				product.setOperator(new BigInteger(user.getId()));
				return productInOptMapper.insert(product);
			}
		}
		
		@Override
		@CacheEvict(value = { "ProductInfoCache" }, allEntries = true)
		public List<Map<String, Object>> productFollow(String followid) {
			// TODO Auto-generated method stub
			ProductFollow follow = productFollowMapper.selectById(followid);
			if (follow!=null&&!follow.getIsread()) {
				follow.setIsread(true);
				productFollowMapper.updateById(follow);
			} 
			Integer limit=follow.getFlownumber()!=null?follow.getFlownumber()+5:5;
			return followOfferChangeMapper.findByFollowID(followid,limit);
		}
		@Override
		public IPage<Map<String, Object>> getProductInfoWithFnSKU(Page<Object> page, Map<String, Object> map) {
			// TODO Auto-generated method stub
			AmazonAuthority auth = amazonAuthorityService.selectByGroupAndMarket(map.get("groupid").toString(), map.get("marketplaceid").toString());
			if(auth!=null) {
				map.put("authid", auth.getId());
			}
			IPage<Map<String, Object>> list = this.baseMapper.getProductInfoWithFnSKU(page, map);
			if(list!=null&&list.getRecords()!=null&&list.getRecords().size()>0) {
				for(Map<String, Object> item:list.getRecords()) {
					if(item.get("pimage")!=null) {
						String pimage=item.get("pimage").toString();
						item.put("pimage",fileUpload.getPictureImage(pimage));
					}
				}
			}
			return list;
		}
		@Override
		public IPage<Map<String, Object>> getAsinList(Page<?> page, Map<String, Object> parameter) {
			// TODO Auto-generated method stub
			return this.baseMapper.getAsinList(page, parameter) ;
		}
		@Override
		public IPage<ProductAnalysisWideVo> getAnalysisWideList(Page<?> page, Map<String, Object> parameter) {
			Object groupBy = parameter.get("groupBy");
			if (!"parentsku".equalsIgnoreCase(String.valueOf(groupBy))) {
				// 默认：子SKU明细，沿用原分页查询；对每行调用统一引擎重算"最终利润"
				IPage<ProductAnalysisWideVo> result = this.baseMapper.selectAnalysisWideList(page, parameter);
				enrichFinalProfit(result.getRecords());
				attachProfit(result.getRecords(), parameter);
				return result;
			}
			// 父SKU模式：按本地SKU(msku)聚合。宽表 SQL 权限/搜索/过滤口径完全复用，
			// 仅取全量后在内存按父键聚合，可加指标求和、率值用汇总分子分母重算，
			// 缺失数据保持 null（不补零、不臆造），再按原分页参数手工分页返回。
			return aggregateByParentSku(page, parameter);
		}

		/**
		 * 手册口径（2026-12-18）：按所选区间（下单日 stat_date）从 fact_metric_daily 挂载 28 项公式字段/毛利润。
		 * 与左侧销量/销售额同区间同源，消除旧"结算月快照"双时间轴；缺失不补零（profit 可为 null）。
		 */
		private void attachProfit(List<ProductAnalysisWideVo> records, Map<String, Object> parameter) {
			if (records == null || records.isEmpty()) return;
			try {
				Object b = parameter.get("beginDate");
				Object e = parameter.get("endDate");
				profitFactService.attachProfit(records,
						b == null ? null : String.valueOf(b), e == null ? null : String.valueOf(e));
			} catch (Exception ex) {
				// 事实层未就绪/查询异常不阻断旧列展示：新字段保持 null（前端显示 '-'）
				logger.warn("attachProfit failed: " + ex.getMessage());
			}
		}

		/**
		 * 对宽表每一行调用唯一权威 SalesProfitEngine 重算"最终利润"（运营贡献利润口径），
		 * 页面只展示这一个数字。不改结算表、不影响利润中心V2、不触碰任何敏感资料。
		 */
		private void enrichFinalProfit(List<ProductAnalysisWideVo> records) {
			if (records == null) return;
			for (ProductAnalysisWideVo v : records) {
				if (v == null) continue;
				try {
					salesProfitBridge.applyTo(v, salesProfitBridge.calculate(v));
				} catch (Exception e) {
					// 单行计算异常不影响整页：宁可该行显示缺口，也不让整页 500
					salesProfitBridge.applyTo(v, null);
				}
			}
		}

		/**
		 * 销售利润宽表——按父SKU(=本地SKU msku，回退平台sku)聚合。
		 * 说明：数据库无独立 parentSku 字段；本地SKU 是 ERP 侧父级编码，一个本地SKU下挂多个子变体，
		 * 与"父ASIN"是不同聚合维度。取全量子体行后按父键合并，避免分页下同一父键跨页拆散。
		 */
		private IPage<ProductAnalysisWideVo> aggregateByParentSku(Page<?> page, Map<String, Object> parameter) {
			// 取全量：以足够大的单页拉取，聚合后再按前端当前页/每页条数截取
			Page<?> allPage = new Page<>(1, 50000);
			IPage<ProductAnalysisWideVo> all = this.baseMapper.selectAnalysisWideList(allPage, parameter);
			List<ProductAnalysisWideVo> rows = all.getRecords() == null
					? new ArrayList<ProductAnalysisWideVo>() : all.getRecords();
			// 聚合前先用统一引擎重算子行最终利润，随后 mergeParentSku 对 finalProfit 求和
			enrichFinalProfit(rows);
			attachProfit(rows, parameter);
			return manualPage(groupByParentSku(rows), page);
		}

		/** 按父键分组聚合，保持子体首次出现顺序 */
		private List<ProductAnalysisWideVo> groupByParentSku(List<ProductAnalysisWideVo> rows) {
			Map<String, List<ProductAnalysisWideVo>> grouped =
					new LinkedHashMap<String, List<ProductAnalysisWideVo>>();
			for (ProductAnalysisWideVo r : rows) {
				String key = parentSkuKey(r);
				List<ProductAnalysisWideVo> bucket = grouped.get(key);
				if (bucket == null) { bucket = new ArrayList<ProductAnalysisWideVo>(); grouped.put(key, bucket); }
				bucket.add(r);
			}
			List<ProductAnalysisWideVo> merged = new ArrayList<ProductAnalysisWideVo>();
			for (Map.Entry<String, List<ProductAnalysisWideVo>> e : grouped.entrySet()) {
				merged.add(mergeParentSku(e.getKey(), e.getValue()));
			}
			return merged;
		}

		/** 对已聚合列表按前端 current/size 手工分页 */
		private IPage<ProductAnalysisWideVo> manualPage(List<ProductAnalysisWideVo> merged, Page<?> page) {
			long current = page.getCurrent() <= 0 ? 1L : page.getCurrent();
			long size = page.getSize() <= 0 ? 20L : page.getSize();
			long total = merged.size();
			long fromIndex = (current - 1) * size;
			List<ProductAnalysisWideVo> pageRows = new ArrayList<ProductAnalysisWideVo>();
			if (fromIndex < total) {
				int to = (int) Math.min(fromIndex + size, total);
				pageRows.addAll(merged.subList((int) fromIndex, to));
			}
			Page<ProductAnalysisWideVo> result = new Page<ProductAnalysisWideVo>(current, size, total);
			result.setRecords(pageRows);
			return result;
		}

		/** 父SKU键：本地SKU(msku)优先，空则回退平台sku；并带站点+店铺隔离，禁止跨币种合并金额；再空用 id 兜底保证不丢行 */
		private String parentSkuKey(ProductAnalysisWideVo r) {
			String base;
			if (r.getMsku() != null && !r.getMsku().trim().isEmpty()) base = r.getMsku().trim();
			else if (r.getSku() != null && !r.getSku().trim().isEmpty()) base = r.getSku().trim();
			else base = "__id_" + String.valueOf(r.getId());
			return base + "|" + String.valueOf(r.getMarketplaceid()) + "|" + String.valueOf(r.getAmazonAuthId());
		}

		/** 把同一父SKU下的多个子体行合并成一行：可加求和、率值重算、维度取代表值、缺失不补零 */
		private ProductAnalysisWideVo mergeParentSku(String key, List<ProductAnalysisWideVo> gs) {
			ProductAnalysisWideVo o = new ProductAnalysisWideVo();
			ProductAnalysisWideVo first = gs.get(0);
			// 维度/展示字段：取首行代表值；父SKU模式下 SKU 列显示父SKU编码（本地SKU/平台SKU），不暴露内部分组键
			String displayKey = (first.getMsku() != null && !first.getMsku().trim().isEmpty())
					? first.getMsku().trim() : (first.getSku() != null ? first.getSku().trim() : key);
			o.setId(first.getId());
			o.setSku(displayKey);
			o.setMsku(displayKey);
			o.setParentAsin(first.getParentAsin());
			o.setSpu(first.getSpu());
			o.setName(first.getName());
			o.setImage(first.getImage());
			o.setGroupid(first.getGroupid());
			o.setGroupname(first.getGroupname());
			o.setMarketplaceid(first.getMarketplaceid());
			o.setMarketplacename(first.getMarketplacename());
			o.setCountry(first.getCountry());
			o.setBrand(first.getBrand());
			o.setPrice(first.getPrice());
			o.setOpendate(first.getOpendate());

			// 可加指标：可加字段求和（全组均缺失则保持 null，不补零）
			o.setSales7(sumInt(gs, ProductAnalysisWideVo::getSales7));
			o.setSales15(sumInt(gs, ProductAnalysisWideVo::getSales15));
			o.setSales30(sumInt(gs, ProductAnalysisWideVo::getSales30));
			o.setOrder7(sumInt(gs, ProductAnalysisWideVo::getOrder7));
			o.setOrder30(sumInt(gs, ProductAnalysisWideVo::getOrder30));
			o.setSalesAmount7(sumDec(gs, ProductAnalysisWideVo::getSalesAmount7));
			o.setSessions(sumInt(gs, ProductAnalysisWideVo::getSessions));
			o.setPv(sumLong(gs, ProductAnalysisWideVo::getPv));
			o.setUnitsOrdered(sumInt(gs, ProductAnalysisWideVo::getUnitsOrdered));
			o.setAdImpressions(sumDec(gs, ProductAnalysisWideVo::getAdImpressions));
			o.setAdClicks(sumDec(gs, ProductAnalysisWideVo::getAdClicks));
			o.setAdSpend(sumDec(gs, ProductAnalysisWideVo::getAdSpend));
			o.setAdSales(sumDec(gs, ProductAnalysisWideVo::getAdSales));
			o.setGrossProfit(sumDec(gs, ProductAnalysisWideVo::getGrossProfit));
			// 最终利润（统一引擎运营贡献利润口径）：可加求和；利润率用 Σ利润/Σ净收入 重算，分母<=0 显示 --
			o.setFinalProfit(sumDec(gs, ProductAnalysisWideVo::getFinalProfit));
			o.setNetRevenue(sumDec(gs, ProductAnalysisWideVo::getNetRevenue));
			o.setFinalMargin(divPct(o.getFinalProfit(), o.getNetRevenue()));
			o.setProfitEstimated(gs.stream().anyMatch(x -> Boolean.TRUE.equals(x.getProfitEstimated())));
			boolean allMissing = gs.stream().allMatch(x -> x.getFinalProfit() == null);
			o.setProfitMissingItems(allMissing ? "结算数据未拉取或采购成本缺失" : "");
			o.setProfitCalcVersion(gs.isEmpty() ? null : gs.get(0).getProfitCalcVersion());
			// 明细溯源：父SKU为聚合行，breakdown 按 key 逐项求和（金额可加），版本/来源取首行
			o.setProfitBreakdown(mergeBreakdown(gs));
			if (!gs.isEmpty()) {
				o.setProfitEstimatedItems(first.getProfitEstimatedItems());
				o.setProfitPurchaseSource(first.getProfitPurchaseSource());
				o.setProfitInboundSource(first.getProfitInboundSource());
				o.setProfitFormulaVersion(first.getProfitFormulaVersion());
				o.setProfitRuleVersion(first.getProfitRuleVersion());
				o.setProfitRawDataVersion(first.getProfitRawDataVersion());
				o.setProfitCostVersion(first.getProfitCostVersion());
				o.setProfitIdempotencyKey(first.getProfitIdempotencyKey());
				// 对账口径：结算基准月取首行，广告费快照/实时值按可加金额求和（父SKU聚合行对账用）
				o.setSettlePeriod(first.getSettlePeriod());
				o.setRptAdvSpendFee(sumDec(gs, ProductAnalysisWideVo::getRptAdvSpendFee));
				o.setRptAdvSpendLive(sumDec(gs, ProductAnalysisWideVo::getRptAdvSpendLive));
				o.setProfitProductGross(sumDec(gs, ProductAnalysisWideVo::getProfitProductGross));
				o.setProfitShopOperating(sumDec(gs, ProductAnalysisWideVo::getProfitShopOperating));
				// 手册口径（下单日期 28 项）：可加字段求和，利润率用 Σ利润/Σ销售额 重算
				sumFactProfitFields(o, gs);
				o.setProfitRate(divPct(o.getProfit(), o.getSalePrice()));
				o.setSettlementFlag(gs.stream().anyMatch(x -> x.getSettlementFlag() != null && x.getSettlementFlag() > 0) ? 1 : 0);
				o.setProfitPeriod(first.getProfitPeriod());
				o.setProfitFormulaVer(first.getProfitFormulaVer());
			}
			o.setReturnCount(sumInt(gs, ProductAnalysisWideVo::getReturnCount));
			o.setNegativeMentions(sumInt(gs, ProductAnalysisWideVo::getNegativeMentions));
			o.setFbaFulfillable(sumInt(gs, ProductAnalysisWideVo::getFbaFulfillable));
			o.setFbaAvailable(sumInt(gs, ProductAnalysisWideVo::getFbaAvailable));
			o.setFbaInbound(sumInt(gs, ProductAnalysisWideVo::getFbaInbound));
			o.setReservedTransfers(sumInt(gs, ProductAnalysisWideVo::getReservedTransfers));
			o.setReservedProcessing(sumInt(gs, ProductAnalysisWideVo::getReservedProcessing));
			o.setReservedCustomerOrders(sumInt(gs, ProductAnalysisWideVo::getReservedCustomerOrders));
			o.setInboundWorking(sumInt(gs, ProductAnalysisWideVo::getInboundWorking));
			o.setInboundShipped(sumInt(gs, ProductAnalysisWideVo::getInboundShipped));
			o.setInboundReceiving(sumInt(gs, ProductAnalysisWideVo::getInboundReceiving));
			o.setFbaUnsellable(sumInt(gs, ProductAnalysisWideVo::getFbaUnsellable));
			o.setResearching(sumInt(gs, ProductAnalysisWideVo::getResearching));
			o.setSuggestedReplenish(sumInt(gs, ProductAnalysisWideVo::getSuggestedReplenish));
			o.setAge0to90(sumInt(gs, ProductAnalysisWideVo::getAge0to90));
			o.setAge91to180(sumInt(gs, ProductAnalysisWideVo::getAge91to180));
			o.setAge181to270(sumInt(gs, ProductAnalysisWideVo::getAge181to270));
			o.setAge271to365(sumInt(gs, ProductAnalysisWideVo::getAge271to365));
			o.setAge365plus(sumInt(gs, ProductAnalysisWideVo::getAge365plus));
			o.setAvgSalesDay(sumDec(gs, ProductAnalysisWideVo::getAvgSalesDay));

			// 率值：7日窗口口径，用汇总分子/分母重算（分母缺失或为0则 null，前端显示 '-'）
			o.setConversionRate(divPct(dec(o.getOrder7()), dec(o.getSessions())));
			o.setAdCtr(divRatio(dec(o.getAdClicks()), dec(o.getAdImpressions())));
			o.setAdCpc(divPlain(dec(o.getAdSpend()), dec(o.getAdClicks()), 2));
			o.setAdAcos(divRatio(dec(o.getAdSpend()), dec(o.getAdSales())));
			// 毛利率/单件毛利为结算月口径，宽表未保留结算分母(principal/结算销量)，
			// 无法用子体销售额正确重算——遵循"不臆造"置 null（前端显示 '--'）。
			o.setGrossMargin(null);
			o.setAvgGrossProfit(null);
			// 占比/均值型快照无简单分子分母，按子体做 null 安全算术平均（合理聚合近似）
			o.setBuybox(avgDec(gs, ProductAnalysisWideVo::getBuybox));
			o.setNegativeStarImpact(avgDec(gs, ProductAnalysisWideVo::getNegativeStarImpact));
			o.setDaysOfSupplyFba(avgDec(gs, ProductAnalysisWideVo::getDaysOfSupplyFba));

			// 对比字段（时间段接口 usePeriod 时子体已算好）：主区间/对比期值可加求和，变化率用汇总重算
			o.setPeriodDays(first.getPeriodDays());
			o.setCompareMode(first.getCompareMode());
			o.setSalesCmp(sumInt(gs, ProductAnalysisWideVo::getSalesCmp));
			o.setOrderCmp(sumInt(gs, ProductAnalysisWideVo::getOrderCmp));
			o.setSalesAmountCmp(sumDec(gs, ProductAnalysisWideVo::getSalesAmountCmp));
			o.setSalesDelta(divPct(dec(sumInt(gs, ProductAnalysisWideVo::getSales7)), dec(o.getSalesCmp())));
			o.setOrderDelta(divPct(dec(sumInt(gs, ProductAnalysisWideVo::getOrder7)), dec(o.getOrderCmp())));
			o.setSalesAmountDelta(divPct(sumDec(gs, ProductAnalysisWideVo::getSalesAmount7), o.getSalesAmountCmp()));

			// 毛利诊断：任一子体有结算真实毛利即 ok
			boolean anyOk = false;
			for (ProductAnalysisWideVo g : gs) {
				if ("ok".equals(g.getProfitDiagnosis())) { anyOk = true; break; }
			}
			o.setProfitDiagnosis(anyOk ? "ok" : "missing_settlement");
			o.setLocalCost(first.getLocalCost());
			o.setFbaFeeReady(first.getFbaFeeReady());
			o.setMajorNegativeTopic(first.getMajorNegativeTopic());
			return o;
		}

		/** null 安全的 Integer 求和：全组缺失返回 null，否则累加非 null 值 */
		private Integer sumInt(List<ProductAnalysisWideVo> gs, Function<ProductAnalysisWideVo, Integer> f) {
			Integer s = null;
			for (ProductAnalysisWideVo g : gs) { Integer v = f.apply(g); if (v != null) s = (s == null ? 0 : s) + v; }
			return s;
		}
		private Long sumLong(List<ProductAnalysisWideVo> gs, Function<ProductAnalysisWideVo, Long> f) {
			Long s = null;
			for (ProductAnalysisWideVo g : gs) { Long v = f.apply(g); if (v != null) s = (s == null ? 0L : s) + v; }
			return s;
		}
		private BigDecimal sumDec(List<ProductAnalysisWideVo> gs, Function<ProductAnalysisWideVo, BigDecimal> f) {
			BigDecimal s = null;
			for (ProductAnalysisWideVo g : gs) { BigDecimal v = f.apply(g); if (v != null) s = (s == null ? BigDecimal.ZERO : s).add(v); }
			return s;
		}
		/** 父SKU聚合：把各子行 breakdown(JSON) 按 key 逐项求和，返回聚合 JSON；全缺返回 null（不臆造） */
		private String mergeBreakdown(List<ProductAnalysisWideVo> gs) {
			Map<String, BigDecimal> merged = new LinkedHashMap<>();
			boolean any = false;
			for (ProductAnalysisWideVo g : gs) {
				String js = g.getProfitBreakdown();
				if (js == null || js.isEmpty()) continue;
				try {
					JSONObject obj = JSON.parseObject(js);
					for (String k : obj.keySet()) {
						BigDecimal v = obj.getBigDecimal(k);
						if (v == null) continue;
						merged.merge(k, v, BigDecimal::add);
						any = true;
					}
				} catch (Exception ignored) { /* 单行坏数据隔离，不影响聚合行 */ }
			}
			return any ? JSON.toJSONString(merged) : null;
		}
		private BigDecimal avgDec(List<ProductAnalysisWideVo> gs, Function<ProductAnalysisWideVo, BigDecimal> f) {
			BigDecimal s = null; int n = 0;
			for (ProductAnalysisWideVo g : gs) { BigDecimal v = f.apply(g); if (v != null) { s = (s == null ? BigDecimal.ZERO : s).add(v); n++; } }
			return (s == null || n == 0) ? null : s.divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP);
		}
		private BigDecimal dec(Number n) { return n == null ? null : new BigDecimal(n.toString()); }
		/** 比率×100（百分数，如 12.3456） */
		private static final String[] FACT_PROFIT_FIELDS = {"saleNum","orderNum","refundNum","salePrice","refundPrice",
			"purchaseRefundPrice","promotionPrice","giftWrapAmount","shippingChargeAmount","taxPrice","withheldTaxAmount",
			"shippingPrice","amazonCommissionPrice","shippingChargebackAmount","giftwrapChargebackAmount","orderOtherPriceAmount",
			"compensationAmount","adTotalCost","promotionTotalAmount","storageFeeAmount","serviceFeeAmount","revenueAmount",
			"otherPriceAmount","purchaseCost","headTripPrice","evaluationFee","customAsinFee","customShopFee","profit"};
		/** 父SKU聚合：手册口径字段（BigDecimal）可加求和，全组缺失保持 null（不补零） */
		private void sumFactProfitFields(ProductAnalysisWideVo o, List<ProductAnalysisWideVo> gs) {
			for (String f : FACT_PROFIT_FIELDS) {
				BigDecimal sum = null;
				String cap = Character.toUpperCase(f.charAt(0)) + f.substring(1);
				try {
					java.lang.reflect.Method getter = ProductAnalysisWideVo.class.getMethod("get" + cap);
					for (ProductAnalysisWideVo x : gs) {
						Object v = getter.invoke(x);
						if (v != null) sum = (sum == null ? BigDecimal.ZERO : sum).add((BigDecimal) v);
					}
					ProductAnalysisWideVo.class.getMethod("set" + cap, BigDecimal.class).invoke(o, sum);
				} catch (Exception ignore) { }
			}
		}

		private BigDecimal divPct(BigDecimal num, BigDecimal den) {
			if (num == null || den == null || den.compareTo(BigDecimal.ZERO) == 0) return null;
			return num.multiply(BigDecimal.valueOf(100)).divide(den, 2, RoundingMode.HALF_UP);
		}
		/** 小数比率（如 0.8935，前端 fmtRatio 再×100 显示） */
		private BigDecimal divRatio(BigDecimal num, BigDecimal den) {
			if (num == null || den == null || den.compareTo(BigDecimal.ZERO) == 0) return null;
			return num.divide(den, 4, RoundingMode.HALF_UP);
		}
		/** 普通除法（如 CPC=花费/点击） */
		private BigDecimal divPlain(BigDecimal num, BigDecimal den, int scale) {
			if (num == null || den == null || den.compareTo(BigDecimal.ZERO) == 0) return null;
			return num.divide(den, scale, RoundingMode.HALF_UP);
		}

		@Override
		public IPage<ProductAnalysisWideVo> getAnalysisWideByPeriod(Page<?> page, Map<String, Object> parameter) {
			boolean parentSku = "parentsku".equalsIgnoreCase(String.valueOf(parameter.get("groupBy")));
			// 1) 主列表：复用生产宽表 SQL；父SKU模式取全量以便跨子体聚合后分页
			Page<?> queryPage = parentSku ? new Page<>(1, 50000) : page;
			IPage<ProductAnalysisWideVo> result = this.baseMapper.selectAnalysisWideList(queryPage, parameter);
			List<ProductAnalysisWideVo> records = result.getRecords();
			// 2026-12-18：旧口径（最近结算月快照）不保留，本页只输出赛狐口径当前区间毛利润/毛利率（手册 28 项）
			attachProfit(records, parameter);
			String mode = (String) parameter.get("compareMode");
			for (ProductAnalysisWideVo vo : records) {
				vo.setCompareMode(mode == null ? "none" : mode);
			}
			if (records == null || records.isEmpty()) return result;

			// 2) 归一化主区间（缺省近30天）
			java.time.LocalDate end, begin;
			try {
				end = java.time.LocalDate.parse((String) parameter.get("endDate"));
				begin = java.time.LocalDate.parse((String) parameter.get("beginDate"));
			} catch (Exception e) {
				end = java.time.LocalDate.now().minusDays(1);
				begin = end.minusDays(29);
			}
			if (begin.isAfter(end)) { java.time.LocalDate t = begin; begin = end; end = t; }
			final java.time.LocalDate fBegin = begin, fEnd = end;
			final int days = (int) (java.time.temporal.ChronoUnit.DAYS.between(begin, end) + 1);

			// 3) 计算对比区间：环比=紧邻的前等长区间；同比=去年同区间；自定义=前端传入
			java.time.LocalDate cmpBegin, cmpEnd;
			if ("mom".equals(mode)) {
				cmpEnd = begin.minusDays(1);
				cmpBegin = cmpEnd.minusDays(days - 1);
			} else if ("yoy".equals(mode)) {
				cmpBegin = begin.minusYears(1);
				cmpEnd = end.minusYears(1);
			} else if ("custom".equals(mode)) {
				try {
					cmpBegin = java.time.LocalDate.parse((String) parameter.get("compareBegin"));
					cmpEnd = java.time.LocalDate.parse((String) parameter.get("compareEnd"));
				} catch (Exception e) {
					cmpBegin = fBegin; cmpEnd = fEnd;
				}
			} else {
				cmpBegin = fBegin; cmpEnd = fEnd;
			}
			final java.time.LocalDate cBegin = cmpBegin, cEnd = cmpEnd;

			// 4) 当前页 sku 集合（用于按天聚合只查本页，避免全表扫描）
			List<String> skuList = new java.util.ArrayList<String>();
			for (ProductAnalysisWideVo vo : records) {
				if (vo.getSku() != null && !skuList.contains(vo.getSku())) skuList.add(vo.getSku());
			}
			Map<String, Object> aggParam = new java.util.HashMap<String, Object>(parameter);
			aggParam.put("skuList", skuList);
			aggParam.put("beginDate", fBegin.toString());
			aggParam.put("endDate", fEnd.toString());
			aggParam.put("compareBegin", cBegin.toString());
			aggParam.put("compareEnd", cEnd.toString());
			List<Map<String, Object>> aggs = this.baseMapper.selectSalesPeriodAgg(aggParam);

			// 5) 按 sku+站点+店铺 建索引（同一 sku 多站点多币种必须分行隔离，禁止跨站点合并后覆盖到每一行）
			Map<String, Map<String, Object>> aggBySku = new java.util.HashMap<String, Map<String, Object>>();
			if (aggs != null) {
				for (Map<String, Object> a : aggs) {
					String k = String.valueOf(a.get("sku")) + "|" + String.valueOf(a.get("marketplaceid")) + "|" + String.valueOf(a.get("amazonAuthId"));
					aggBySku.put(k, a);
				}
			}

			// 6) 覆盖销售类字段为主区间真实值，并填充对比值
			for (ProductAnalysisWideVo vo : records) {
				vo.setPeriodDays(days);
				String rowKey = String.valueOf(vo.getSku()) + "|" + String.valueOf(vo.getMarketplaceid()) + "|" + String.valueOf(vo.getAmazonAuthId());
				Map<String, Object> a = aggBySku.get(rowKey);
				if (a == null) continue;
				int curQty = (int) num(a.get("curQty"));
				int curOrders = (int) num(a.get("curOrders"));
				double curAmt = num(a.get("curAmount"));
				int cmpQty = (int) num(a.get("cmpQty"));
				int cmpOrders = (int) num(a.get("cmpOrders"));
				double cmpAmt = num(a.get("cmpAmount"));
				// 主区间值（真实按天聚合）
				vo.setSales7(curQty);
				vo.setOrder7(curOrders);
				vo.setSalesAmount7(java.math.BigDecimal.valueOf(curAmt));
				vo.setAvgSalesDay(java.math.BigDecimal.valueOf(days == 0 ? 0 : curQty * 1.0 / days).setScale(1, java.math.RoundingMode.HALF_UP));
				// 对比值 + 变化率：对比期为0或无数据时置 null（前端显示 '-'），不臆造
				vo.setSalesCmp(cmpQty);
				vo.setOrderCmp(cmpOrders);
				vo.setSalesAmountCmp(java.math.BigDecimal.valueOf(cmpAmt));
				vo.setSalesDelta(cmpQty == 0 ? null : pct(curQty, cmpQty));
				vo.setOrderDelta(cmpOrders == 0 ? null : pct(curOrders, cmpOrders));
				vo.setSalesAmountDelta(cmpAmt == 0 ? null : pct(curAmt, cmpAmt));
			}
			// 父SKU模式：子体对比值已算好，按父键聚合（对比值随之合并）+ 手工分页
			if (parentSku) {
				return manualPage(groupByParentSku(records), page);
			}
			return result;
		}

		private static double num(Object o) {
			if (o == null) return 0d;
			try { return Double.parseDouble(o.toString()); } catch (Exception e) { return 0d; }
		}
		private static java.math.BigDecimal pct(double cur, double cmp) {
			return java.math.BigDecimal.valueOf((cur - cmp) / Math.abs(cmp) * 100)
					.setScale(2, java.math.RoundingMode.HALF_UP);
		}

		@Override
		public List<Map<String, Object>> getInfoSimple(Map<String, Object> parameter) {
			// TODO Auto-generated method stub
			String sellerid=parameter.get("sellerid").toString();
			AmazonAuthority auth = amazonAuthorityService.selectBySellerId(sellerid);
			parameter.put("amazonauthid", auth.getId());
			List<Map<String, Object>> result=this.baseMapper.getInfoSimple(parameter);
			return result;
		}
		@Override
		public boolean updateProInvlidByPid(String pid) {
			// TODO Auto-generated method stub
			return this.lambdaUpdate().set(ProductInfo::getInvalid, false).eq(ProductInfo::getId, pid).update();
			 
		}
		@Override
		public ProductInProfit getInPorfit(String pid) {
			// TODO Auto-generated method stub
			return this.productInProfitMapper.selectById(pid);
		}
}
