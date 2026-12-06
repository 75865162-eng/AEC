package com.aec.amazon.product.service;


import java.util.List;
import java.util.Map;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.aec.amazon.product.pojo.dto.ProductListDTO;
import com.aec.amazon.product.pojo.dto.ProductListQuery;
import com.aec.amazon.product.pojo.entity.ProductInProfit;
import com.aec.amazon.product.pojo.entity.ProductInfo;
import com.aec.amazon.product.pojo.entity.ProductInfoStatusDefine;
import com.aec.amazon.product.pojo.vo.AmzProductListVo;
import com.aec.amazon.product.pojo.vo.ProductInfoListVo;
import com.aec.amazon.product.pojo.vo.ProductAnalysisWideVo;
import com.aec.common.user.UserInfo;

/**
 * <p>
 * 产品信息 服务类
 * </p>
 *
 * @author aec team
 * @since 2022-05-27
 */
public interface IProductInfoService extends IService<ProductInfo> {

	public List<String> getPidListByTagList(List<String> taglist,Object shopid,Object amazonAuthId,Object groupid,Object groupList,Object marketplace,Boolean withoutTag) ;
	
	List<ProductInfo> selectBySku(String sku, String marketplaceid, String amazonAuthId);

	ProductInfo productOnlyone(String amazonAuthId, String sku, String marketplaceid);

	List<Map<String, Object>> findShopSku(String shopid, String sku);

	List<ProductInfo> selectByAsin(String amazonAuthId, String asin, String marketplaceid);

	String getMSKU(String amazonAuthId, String marketplaceid, String sku);

	IPage<AmzProductListVo> getListByUser(UserInfo userinfo, ProductListQuery query, Map<String, Object> parameter);
	
    IPage<AmzProductListVo> getListParentByUser(UserInfo userinfo, ProductListQuery query, Map<String, Object> parameter);
    
	IPage<ProductInfoListVo> findByCondition(ProductListDTO dto);
 
	Map<String, Object> findNameAndPicture(String sku_p, String marketplaceid, String groupid);

	List<ProductInfoStatusDefine> getProStatusList(String shopid);

	Map<String, Object> updateProductPrice(UserInfo user, Map<String, Object> map, String ftype);

	int updateUpdateRemark(String id, String remark, String ftype, String userid);

	Map<String, Object> saveProductPriceLocked(String pid, String userid, String price, String days);

	Map<String, Object> deleteProductPriceLocked(String pid, String userid);

	List<ProductInfo> selectByMSku(String sku, String marketplaceid,String groupid ,String shopid);

	void showProfitDetial(Map<String, Object> map);

	Map<String, Object> productSimpleInfoOnlyone(String amazonAuthId, String sku, String marketplaceid);

	public String findMSKUBySKUMarket(String psku, String marketplaceid, String id);

	public int productDisable(UserInfo user, String id);

	public int productUnDisable(UserInfo user, String id);

	public List<Map<String, Object>> productFollow(String followid);

	public IPage<Map<String, Object>> getProductInfoWithFnSKU(Page<Object> page, Map<String, Object> map);

	public IPage<Map<String, Object>> getAsinList(Page<?> page, Map<String, Object> parameter);
	
	public void optProductPrice(Map<String, Object> map);

	public List<Map<String, Object>> getInfoSimple( Map<String, Object> parameter);

	public boolean updateProInvlidByPid(String pid);

	public ProductInProfit getInPorfit(String pid);

	List<AmzProductListVo> getListDetailByUser(UserInfo userinfo, ProductListQuery query,
			Map<String, Object> parameter);

	/** 产品分析宽表：分页列表（对标赛狐），隔离新增 */
	IPage<ProductAnalysisWideVo> getAnalysisWideList(Page<?> page, Map<String, Object> parameter);

	/** 产品分析宽表——时间段+对比（独立接口，权限口径与 getAnalysisWideList 一致） */
	IPage<ProductAnalysisWideVo> getAnalysisWideByPeriod(Page<?> page, Map<String, Object> parameter);

}
