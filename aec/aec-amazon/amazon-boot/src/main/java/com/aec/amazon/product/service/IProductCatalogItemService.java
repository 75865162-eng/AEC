package com.aec.amazon.product.service;


import java.util.List;
import java.util.Map;

import com.amazon.spapi.client.ApiException;
import com.amazon.spapi.model.catalogitems.Item;
import com.amazon.spapi.model.catalogitems.ItemSearchResults;
import com.aec.amazon.auth.pojo.entity.AmazonAuthority;
import com.aec.amazon.auth.service.IRunAmazonService;
import com.aec.amazon.product.pojo.dto.ProductCatalogItemsDTO;
import com.aec.amazon.product.pojo.entity.AmzProductRefreshType;

public interface IProductCatalogItemService extends IRunAmazonService{

	void captureCatalogProductSync(AmazonAuthority amazonAuthority, AmzProductRefreshType amzProductRefresh, List<String> marketList);
	public Item captureCatalogProduct(AmazonAuthority auth, AmzProductRefreshType skuRefresh, List<String> market);
	void handlerResult(AmazonAuthority auth, AmzProductRefreshType skuRefresh, com.amazon.spapi.model.catalogitems.Item result);
	void handlerFailure(AmazonAuthority auth, AmzProductRefreshType skuRefresh, ApiException e);
	void stopTask();
	void runTask();
	public Item captureCatalogProductDim(AmazonAuthority auth,String asin, List<String> market);
	public Item captureCatalogProduct(AmazonAuthority auth,String asin, List<String> market, List<String> includedData);
	public ItemSearchResults searchCatalogProducts(AmazonAuthority auth,ProductCatalogItemsDTO dto) ;
	public List<String> captureCatalogProductChildren(AmazonAuthority auth, String asin, List<String> market) ;
	public List<Item> captureCatalogProduct( AmazonAuthority auth, List<String> asins, List<String> market );

	/**
	 * 批量补全商品名称：扫描指定授权/站点下 name 为空且有 asin 的商品，
	 * 逐个同步调用 Catalog(summaries) 回填 name。单条容错、限速。
	 * @return 统计结果 scanned/filled/skipped/failed
	 */
	Map<String, Object> fillMissingNames(AmazonAuthority auth, String marketplaceid, int limit);

	/**
	 * 全量补全所有残缺商品名：遍历所有 name 为空且有 asin 的商品，
	 * 按 (授权, 站点) 分组逐组调用 fillMissingNames，直至补不动为止。
	 * 幂等：仅补 name IS NULL 的记录；quartz 无参自愈入口。
	 * @return 统计结果 groups/scanned/filled/skipped/failed
	 */
	Map<String, Object> refreshAllMissingNames();

	/**
	 * 从亚马逊 Catalog API（includedData=relationships）批量拉回父ASIN/父子关系，
	 * 回填 t_product_info.parentAsin / parentMarketplace / isparent（子→父、父→子双向）。
	 * 按 ASIN 批量查询（每批20），单批失败不阻断其它批；limit<=0 表示指定授权+站点全量。
	 * @return 统计结果 scanned/batches/parentSet/parentMarked/childUpdated/standalone/failed
	 */
	Map<String, Object> refreshParentRelations(AmazonAuthority auth, String marketplaceid, int limit);

	/**
	 * 全量拉回所有 (授权,站点) 的父ASIN关系（异步由 controller 触发），
	 * 每站点内部按 ASIN 批量查 Catalog relationships 并回填。
	 */
	Map<String, Object> refreshAllParentRelations();

}
