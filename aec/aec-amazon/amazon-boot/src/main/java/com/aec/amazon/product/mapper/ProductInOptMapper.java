package com.aec.amazon.product.mapper;

import com.aec.amazon.product.pojo.entity.ProductInOpt;
import com.aec.amazon.product.pojo.entity.ProductInfo;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * <p>
 * 产品信息 Mapper 接口
 * </p>
 *
 * @author aec team
 * @since 2022-05-27
 */
@Mapper
public interface ProductInOptMapper extends BaseMapper<ProductInOpt> {
	
	int updateByAdvReport(@Param("marketplaceid")String marketplaceid, @Param("sellerid")String sellerid);
	
	int updateAllOpt();

	void updateBySessionRpt(@Param("marketplaceid")String marketplaceid, @Param("amazonauthid")String amazonauthid);

	List<Map<String, Object>> selectMaterialSize(@Param("param")Map<String, Object> param);

	List<Map<String, Object>> findMSKUByShopid(Map<String, Object> param);
	
	ProductInfo findProductInfoByUpload(@Param("sku")String sku,@Param("marketname") String marketname, @Param("shopid")String shopid, @Param("groupname")String groupname);

	List<Map<String,Object>> findAdvert(Map<String,Object> paramter);
	
	List<Map<String, Object>> getMonthSumNum(Map<String,Object> param);
	
	
	List<Map<String, Object>> findSKUImageForProduct(@Param("maps")Map<String, Object> param);
	
	void syncProductList(@Param("shopid")String shopid);

	/** ASIN 自动配对：写入 msku=asin（仅补未配对的商品） */
	int autoPairWriteMsku();

	/** 同步图片时按选中的物料SKU(=ASIN)写配对（仅补未配对、限定同店） */
	int pairByAsinList(@Param("skus") List<String> skus, @Param("shopid") String shopid);
}
