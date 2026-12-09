package com.aec.amazon.product.service;

import com.aec.amazon.product.pojo.dto.ProductPriceDTO;
import com.aec.amazon.product.pojo.entity.ProductInOpt;
import com.aec.amazon.product.pojo.entity.ProductInfo;
import com.aec.amazon.product.pojo.entity.ProductPrice;
import com.aec.amazon.product.pojo.vo.ProductPriceVo;
import com.aec.common.user.UserInfo;

import java.io.InputStream;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * 产品信息 服务类
 * </p>
 *
 * @author aec team
 * @since 2022-05-27
 */
public interface IProductInOptService extends IService<ProductInOpt> {

	void refreshAllProductAdv();
	void refreshAllProductFees();
	public  IPage<ProductPriceVo>  priceQueue(ProductPriceDTO dto);
	public List<Map<String, Object>> findMaterialSizeByCondition(Map<String, Object> param);
	public List<Map<String, Object>> getProRemarkHis(String pid,String ftype);
	public List<ProductPrice> findPrice(String pid);
	public List<Map<String, Object>> saveTagsByPid(String pid,String tagids,String userid);
	String findProductTagsByPid(String pid);
	String findOwnerById(String pid);
	String updateOwnerById(UserInfo user,String pid, String ownerid);
	public String saveformulaData(UserInfo user, String formuladata);
	void setExcelMskuBook(SXSSFWorkbook workbook, Map<String, Object> param);
	public void uploadMskuFile(UserInfo user, InputStream inputStream, Row info) ;
	void updateProductOwner(UserInfo user, String msku, String owner, String oldowner);
	ProductInOpt getCacheableById(Serializable id);
	List<Map<String, Object>> getMonthSumNum(Map<String,Object> param);
	List<Map<String, Object>> findSKUImageForProduct(Map<String, Object> param);
	void syncProductList(String shopid);
	/** ASIN 自动配对：写 msku=asin（仅补未配对，幂等；图片/尺寸由用户手动同步） */
	Map<String, Object> autoPairByAsin();

	/** 同步图片时按选中的物料SKU(=ASIN)写配对（仅补未配对、限定同店） */
	int pairByAsinList(List<String> skus, String shopid);
	void updateOptOwner(String owner, List<String> pidlist,String ftype);
	void updateFeeRate(UserInfo user, Float fee);
	Object selectFeeRate(UserInfo user);

    void downloadFeeRateList(SXSSFWorkbook workbook,String shopid, String groupid, String marketplaceid, String authid);

    List<ProductInfo> uploadLabelExcel(Sheet sheet, UserInfo user, String amazonAuthid, String marketplaceid);
}
