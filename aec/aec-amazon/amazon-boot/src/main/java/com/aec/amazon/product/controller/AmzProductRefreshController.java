package com.aec.amazon.product.controller;


import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;

import com.aec.amazon.product.service.*;
import com.aec.amazon.product.pojo.entity.AmzProductRefreshType;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.amazon.spapi.model.catalogitems.ItemSearchResults;
import com.amazon.spapi.model.listings.Item;
import com.amazon.spapi.model.productpricing.GetPricingResponse;
import com.aec.amazon.auth.pojo.entity.AmazonAuthority;
import com.aec.amazon.auth.service.IAmazonAuthorityService;
import com.aec.amazon.product.pojo.dto.ProductCatalogItemsDTO;
import com.aec.common.result.Result;
import com.aec.common.service.IPictureService;

import cn.hutool.core.util.StrUtil;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * <p>
 *  前端控制器
 * </p>
 *
 * @author aec team
 * @since 2022-06-17
 */
@Api(tags = "产品任务接口")
@RestController
@Component("amzProductRefreshController")
@Slf4j
@RequiredArgsConstructor
@RequestMapping("/api/v1/report/product/amzProductRefresh")
public class AmzProductRefreshController {

	final IAmzProductRefreshTypeService iAmzProductRefreshTypeService;
	final IProductListingsItemService iProductListingsItemService;
	final IAmazonAuthorityService amazonAuthorityService;
	final IProductCatalogItemService iProductCatalogItemService;
	final IProductProductPriceService iProductProductPriceService;
	final IProductInReviewService iProductInReviewService;
	final IProductListingSmallAndLightService iProductListingSmallAndLightService;
	final IProductBatchSyncService iProductBatchSyncService;
	final IPictureService pictureService;

    @ApiOperation(value = "批量同步当前在售listing(补图片/价格)")
    @GetMapping("/syncListingsBatch")
    public Result<?> syncListingsBatchAction(String authid, String marketplaceid, Integer maxPages) {
    	log.info("syncListingsBatchAction-----authid={}, marketplaceid={}, maxPages={}", authid, marketplaceid, maxPages);
    	return iProductBatchSyncService.syncByAuth(authid, marketplaceid, maxPages == null ? 0 : maxPages);
    }

    @ApiOperation(value = "创建对象")
    @GetMapping("/insert")
    public Result<Boolean> insertAction() {
    	new Thread(new Runnable() {
			@Override
			public void run() {
				// TODO Auto-generated method stub
				iAmzProductRefreshTypeService.insert();
			}
    	}).start();
        return Result.judge(true);
    }
	
    //
    @ApiOperation(value = "更新商品对象")
    @GetMapping("/refresh")
    public Result<Boolean> refreshAction() {
    	log.info("refreshProductAction-----"+new Date());
    	amazonAuthorityService.executTask(iProductListingsItemService);
     
        return Result.judge(true);
    }
    
    @ApiOperation(value = "更新商品对象")
    @GetMapping("/refreshByAuth")
    public Result<Boolean> refreshAction(String authid) {
    	AmazonAuthority auth = amazonAuthorityService.getById(authid);
    	iProductListingsItemService.runApi(auth);
        return Result.judge(true);
    }
    
    @ApiOperation(value = "更新")
    @GetMapping("/refreshCatalog")
    public Result<Boolean> refreshCatalogAction() {
    	log.info("refreshCatalogAction-----"+new Date());
    	amazonAuthorityService.executTask(iProductCatalogItemService);
        return Result.judge(true);
    }
    
    @ApiOperation(value = "更新")
    @GetMapping("/refreshPrice")
    public Result<Boolean> refreshPriceAction() {
    	log.info("refreshPriceAction-----"+new Date());
    	amazonAuthorityService.executTask(iProductProductPriceService);
        return Result.judge(true);
    }
    
    @ApiOperation(value = "刷新产品价格")
    @GetMapping("/refreshPriceBySKU")
    public Result<GetPricingResponse> refreshPriceBySKUAction(String groupid,String marketplaceid,String sku) {
    	log.info("refreshPriceAction-----"+new Date());
    	AmazonAuthority auth = amazonAuthorityService.selectByGroupAndMarket(groupid, marketplaceid);
    	GetPricingResponse reponse = iProductProductPriceService.captureProductPrice(auth, sku,marketplaceid);
    	iProductProductPriceService.handlerResult(reponse, auth, marketplaceid);
        return Result.success(reponse);
    }
    
    
    @ApiOperation(value = "刷新产品")
    @GetMapping("/refreshItemBySKU")
    @CacheEvict(value = { "ProductInfoCache" }, allEntries = true)
    public Result<?> refreshItemBySKUAction(String groupid,String marketplaceid,String sku) {
    	log.info("refreshPriceAction-----"+new Date());
    	AmazonAuthority auth = amazonAuthorityService.selectByGroupAndMarket(groupid, marketplaceid);
		List<String> includedData=new ArrayList<String>();
		includedData.add("summaries");
		includedData.add("attributes");
		includedData.add("fulfillmentAvailability");
    	Item item = iProductListingsItemService.captureListMatchingProduct(auth, sku, Arrays.asList(marketplaceid),null,includedData);
    	iProductListingsItemService.handlerResult(item, auth,null);
    	this.refreshPriceBySKUAction(groupid, marketplaceid, sku);
    	if(item!=null&&item.getSummaries()!=null&&item.getSummaries().size()>0) {
    		String asin=item.getSummaries().get(0).getAsin();
    		if(StrUtil.isNotBlank(asin)) {
    			this.refreshCatalogBySKUAction(groupid, marketplaceid, asin, sku);
			}
    		//iProductListingSmallAndLightService.refreshSmallAndLight(auth,sku,Arrays.asList(marketplaceid));
    	}

    	return Result.success(item);
    }
    
    
    @ApiOperation(value = "刷新产品关系")
    @GetMapping("/refreshCatalogBySKU")
    public Result<?> refreshCatalogBySKUAction(String groupid,String marketplaceid,String asin,String sku) {
    	AmazonAuthority auth = amazonAuthorityService.selectByGroupAndMarket(groupid, marketplaceid);
    	AmzProductRefreshType skuRefresh=new AmzProductRefreshType();
    	skuRefresh.setAmazonauthid(new BigInteger(auth.getId()));
    	skuRefresh.setAsin(asin);
    	skuRefresh.setSku(sku);
    	skuRefresh.setMarketplaceid(marketplaceid);
		com.amazon.spapi.model.catalogitems.Item item = iProductCatalogItemService.captureCatalogProduct(auth, skuRefresh, Arrays.asList(marketplaceid));
		iProductCatalogItemService.handlerResult(auth, skuRefresh, item); 
        return Result.success(item);
    }  
    
    @ApiOperation(value = "批量补全商品名称(name为空且有asin的商品)")
    @GetMapping("/refreshNamesBatch")
    public Result<?> refreshNamesBatchAction(String authid, String marketplaceid, Integer limit) {
    	log.info("refreshNamesBatchAction-----authid={}, marketplaceid={}, limit={}", authid, marketplaceid, limit);
    	AmazonAuthority auth = amazonAuthorityService.getById(authid);
    	Map<String, Object> stat = iProductCatalogItemService.fillMissingNames(auth,
    			marketplaceid, limit == null ? 50 : limit);
        return Result.success(stat);
    }

    @ApiOperation(value = "幂等补齐本地磁盘缺失的图片文件（历史回填/新店铺自愈通用）")
    @GetMapping("/backfillImageFiles")
    public Result<?> backfillImageFiles(String locationPrefix, Integer limit) {
        log.info("backfillImageFiles-----locationPrefix={}, limit={}", locationPrefix, limit);
        Map<String, Object> stat = pictureService.backfillMissingFiles(locationPrefix, limit == null ? 0 : limit);
        return Result.success(stat);
    }

    @ApiOperation(value = "从亚马逊API拉回父ASIN关系（指定授权+站点，limit=0全量）")
    @GetMapping("/refreshParentRelations")
    public Result<?> refreshParentRelationsAction(String authid, String marketplaceid, Integer limit) {
        log.info("refreshParentRelationsAction-----authid={}, marketplaceid={}, limit={}", authid, marketplaceid, limit);
        AmazonAuthority auth = amazonAuthorityService.getById(authid);
        if (auth == null) return Result.failed("未找到对应授权");
        return Result.success(iProductCatalogItemService.refreshParentRelations(auth, marketplaceid, limit == null ? 0 : limit));
    }

    @ApiOperation(value = "全量从亚马逊API拉回父ASIN关系，异步执行，quartz自愈入口")
    @GetMapping("/refreshAllParentRelations")
    public Result<?> refreshAllParentRelationsAction() {
        log.info("refreshAllParentRelationsAction-----" + new Date());
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Map<String, Object> stat = iProductCatalogItemService.refreshAllParentRelations();
                    log.info("refreshAllParentRelationsAction 完成: {}", stat);
                } catch (Exception e) {
                    log.error("refreshAllParentRelationsAction 异常", e);
                }
            }
        }, "parent-asin-backfill").start();
        return Result.judge(true);
    }

    @ApiOperation(value = "全量补全残缺商品名(name为空且有asin)，异步执行，quartz自愈入口")
    @GetMapping("/refreshAllMissingNames")
    public Result<?> refreshAllMissingNamesAction() {
        log.info("refreshAllMissingNamesAction-----" + new Date());
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Map<String, Object> stat = iProductCatalogItemService.refreshAllMissingNames();
                    log.info("refreshAllMissingNamesAction 完成: {}", stat);
                } catch (Exception e) {
                    log.error("refreshAllMissingNamesAction 异常", e);
                }
            }
        }, "name-backfill").start();
        return Result.judge(true);
    }

    @ApiOperation(value = "刷新产品关系")
    @PostMapping("/searchCatalogProducts")
    public Result<?> searchCatalogProductsAction(@RequestBody ProductCatalogItemsDTO dto) {
    	AmazonAuthority auth = null;
    	if(dto.getSellerId()!=null) {
    		auth=amazonAuthorityService.selectBySellerId(dto.getSellerId());
    	}else {
    		auth=amazonAuthorityService.selectByGroupAndMarket(dto.getGroupid(), dto.getMarketplaceid());
    	}
    	 
    	 ItemSearchResults response = iProductCatalogItemService.searchCatalogProducts(auth,dto) ;
        return Result.success(response);
    }  

}

