package com.aec.erp.api;

import com.aec.common.mvc.BizException;
import com.aec.common.result.Result;
import com.aec.erp.ship.pojo.dto.ShipInboundPlanDTO;
import com.aec.erp.ship.pojo.dto.ShipInboundShipmenSummarytVo;
import com.aec.erp.ship.pojo.dto.ShipInboundShipmentDTO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class AmazonClientOneFeignManager {
    @Autowired
    AmazonClientOneFeignApi api;
	public Result<ShipInboundShipmenSummarytVo> infoAction(String shipmentid){
		return api.infoAction(shipmentid);
	}

	public Result<ShipInboundShipmenSummarytVo> infosAction(List<String> shipments) {
		// TODO Auto-generated method stub
		return api.infosAction(shipments);
	}
	
	public Result<ShipInboundShipmentDTO> getShipmentidAction( String shipmentid){
		return api.getShipmentidAction(shipmentid);
	}
	
	public Result<?> getAmazonGroupByIdAction(  String id){
		return api.getAmazonGroupByIdAction(id);
	}
	
	public Result<String> createShipmentAction( ShipInboundShipmentDTO dto){
		return api.createShipmentAction(dto);
	}
	
	public Result<?> saveInboundPlanAction( ShipInboundPlanDTO inplan){
		return saveInboundPlanAction(inplan);
	}

	public Result<String> updateShipmentAction(  ShipInboundShipmentDTO dto) {
		return api.updateShipmentAction(dto);
	}
 

 
	public Result<ShipInboundShipmenSummarytVo> getUnSyncShipmentAction( String groupid, 
			                                                             String marketplaceid, 
			                                           	                 String shipmentid,
			                                                             String warehouseid){
		return api.getUnSyncShipmentAction(groupid, marketplaceid, shipmentid, warehouseid);
	}
    public Result<?> getMarketplaceAction(String name) {
    	return api.getMarketplaceAction(name);
    }
    
    public Result<?> getMarketplaceByCountryAction( String country){
    	return api.getMarketplaceAction(country);
    }
    
	public Result<?> confirmSyncShipment(  String shipmentid ){
		return api.confirmSyncShipment(shipmentid);
	}
	
	public Result<List<Map<String, Object>>> getPlanItem( String groupid){
		return api.getPlanItem(groupid);
	}

	public void updateProductOwner(String msku,String owner,String oldowner) {
		api.updateProductOwner(msku, owner, oldowner);
	}
	
	public Integer refreshOutbound(String warehouseid,String msku) {
		Result<Integer> result = api.refreshOutbound(warehouseid, msku);
		if(Result.isSuccess(result)&&result.getData()!=null) {
			return result.getData();
		}else {
			throw new BizException("获取货件待入库失败");
		}
	}

    public Map<String,Object> getLastShipmentQty(Map<String,Object> param) {
		Result<Map<String,Object>> result = api.getLastShipmentQty(param);
		if(Result.isSuccess(result)&&result.getData()!=null) {
			return result.getData();
		}else {
			return null;
		}
    }

	public Map<String,String> getAmazonGroupAction(){
		Result<List<Map<String, Object>>> result = api.getAmazonGroupAction();
		Map<String,String> groupNameMap = new HashMap<String,String>();
		if(Result.isSuccess(result)&&result.getData()!=null) {
			for(Map<String, Object> item:result.getData()){
				String id=item.get("id")!=null?item.get("id").toString():null;
				String name=item.get("name")!=null?item.get("name").toString():null;
				groupNameMap.put(id,name);
			}
			return groupNameMap;
		}else {
			return null;
		}
	}

	// ===== 经营标签 / 淡旺季权重（产品导入导出合并用）；跨服务失败返回空，不中断主流程 =====

	/** 查询单个 SKU 的淡旺季权重（w1~w12 + source/confidence/reason），查不到返回 null */
	public Map<String, Object> getSeasonWeight(String sku) {
		try {
			Result<Map<String, Object>> result = api.getSeasonWeight(sku, null);
			if (Result.isSuccess(result)) return result.getData();
		} catch (Exception e) { /* 跨服务不可用：降级为空 */ }
		return null;
	}

	/** 按维度批量查询经营标签（dimension=A/B/C/D/F，limit 放大到 5000），失败返回空列表 */
	public List<Map<String, Object>> queryStrategyTags(String dimension, Integer limit) {
		try {
			Result<List<Map<String, Object>>> result = api.queryStrategyTags(null, dimension, limit);
			if (Result.isSuccess(result) && result.getData() != null) return result.getData();
		} catch (Exception e) { /* 跨服务不可用：降级为空 */ }
		return java.util.Collections.emptyList();
	}

	/** 批量写回淡旺季权重；返回逐行导入结果，失败返回 null */
	public Map<String, Object> batchImportWeights(List<Map<String, Object>> rows, Long operator, boolean skipLocked) {
		try {
			Result<Map<String, Object>> result = api.batchImportWeights(rows, operator, skipLocked);
			if (Result.isSuccess(result)) return result.getData();
		} catch (Exception e) { /* 跨服务不可用：由调用方记录警告 */ }
		return null;
	}

	/** 批量查询淡旺季权重+五维标签(导出用)，一次建索引；失败返回空结构 */
	public Map<String, Object> batchQueryForExport(List<String> skus) {
		try {
			Result<Map<String, Object>> result = api.batchQueryForExport(skus);
			if (Result.isSuccess(result) && result.getData() != null) return result.getData();
		} catch (Exception e) { /* 跨服务不可用：降级为空 */ }
		Map<String, Object> empty = new HashMap<String, Object>();
		empty.put("weights", new HashMap<String, Object>());
		empty.put("tags", new HashMap<String, Object>());
		return empty;
	}

	/** 批量写回经营标签；返回逐行导入结果，失败返回 null */
	public Map<String, Object> batchImportTags(List<Map<String, Object>> rows, Long operator) {
		try {
			Result<Map<String, Object>> result = api.batchImportTags(rows, operator);
			if (Result.isSuccess(result)) return result.getData();
		} catch (Exception e) { /* 跨服务不可用：由调用方记录警告 */ }
		return null;
	}
}
