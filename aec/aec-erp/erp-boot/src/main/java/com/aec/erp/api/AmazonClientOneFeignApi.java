package com.aec.erp.api;

import com.aec.common.result.Result;
import com.aec.erp.ship.pojo.dto.ShipInboundPlanDTO;
import com.aec.erp.ship.pojo.dto.ShipInboundShipmenSummarytVo;
import com.aec.erp.ship.pojo.dto.ShipInboundShipmentDTO;
import io.swagger.annotations.ApiOperation;
import io.swagger.annotations.ApiParam;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Component
@FeignClient(value = "aec-amazon")
public interface AmazonClientOneFeignApi {

	@GetMapping("/amazon/api/v1/shipForm/info/{shipmentid}")
	public Result<ShipInboundShipmenSummarytVo> infoAction(@PathVariable("shipmentid") String shipmentid);
	
	@PostMapping("/amazon/api/v1/shipForm/infos")
	public Result<ShipInboundShipmenSummarytVo> infosAction(List<String> shipments);
	
	@GetMapping("/amazon/api/v1/shipForm/getShipment/{shipmentid}")
	public Result<ShipInboundShipmentDTO> getShipmentidAction(@PathVariable("shipmentid") String shipmentid);
	
	@GetMapping("/amazon/api/v1/amzgroup/id/{id}")
	public Result<?> getAmazonGroupByIdAction(@PathVariable String id);
	
	@PostMapping("/amazon/api/v1/shipForm/create")
	public Result<String> createShipmentAction(@ApiParam("货件信息")@RequestBody ShipInboundShipmentDTO dto);
	
	@PostMapping("/amazon/api/v1/shipForm/saveInboundPlan")
	public Result<?> saveInboundPlanAction(@ApiParam("发货计划")@RequestBody ShipInboundPlanDTO inplan);

    @PostMapping("/amazon/api/v1/shipForm/update")
	public Result<String> updateShipmentAction(@ApiParam("货件信息")@RequestBody ShipInboundShipmentDTO dto) ;
 

	@ApiOperation(value = "获取未同步货件")
	@GetMapping("/amazon/api/v1/shipFormSync/getUnSyncShipment")
	public Result<ShipInboundShipmenSummarytVo> getUnSyncShipmentAction(@RequestParam("groupid") String groupid, 
			                                                            @RequestParam("marketplaceid") String marketplaceid, 
			                                           	                @RequestParam("shipmentid") String shipmentid,
			                                                            @RequestParam("warehouseid") String warehouseid);
    @GetMapping("/amazon/api/v1/amzmarketplace/getByName")
    public Result<?> getMarketplaceAction(@RequestParam("name")String name) ;
    
    @GetMapping("/amazon/api/v1/amzmarketplace/getByCountry")
    public Result<?> getMarketplaceByCountryAction(@RequestParam("country")String country);
    
	@GetMapping("/amazon/api/v1/shipFormSync/confirmSyncShipment")
	public Result<?> confirmSyncShipment(@RequestParam String shipmentid );
	
	@GetMapping("/amazon/api/v1/product/salesplan/getPlanModelItem")
	public Result<List<Map<String, Object>>> getPlanItem(@RequestParam String groupid);

	@GetMapping("/amazon/api/v1/report/product/productInOpt/updateProductOwner")
	public void updateProductOwner(@RequestParam("msku")String msku, @RequestParam("owner")String owner, @RequestParam("oldowner")String oldowner);
	
	
	@GetMapping("/amazon/api/v1/shipForm/refreshOutbound")
	public Result<Integer> refreshOutbound(@RequestParam("warehouseid") String warehouseid, 
			                                                            @RequestParam("msku") String msku);
	@PostMapping("/amazon/api/v1/shipForm/getLastShipmentQty")
	Result<Map<String, Object>> getLastShipmentQty(@RequestBody Map<String,Object> param);

	@GetMapping("/amazon/api/v1/amzgroup/list")
	public Result<List<Map<String,Object>>> getAmazonGroupAction();

	// ===== 经营标签 / 淡旺季权重（产品导入导出合并用，Map 交换跨服务）=====
	@GetMapping("/amazon/api/v1/strategy/weight")
	public Result<Map<String, Object>> getSeasonWeight(@RequestParam("sku") String sku,
			@RequestParam(value = "marketplaceid", required = false) String marketplaceid);

	@GetMapping("/amazon/api/v1/strategy/tags")
	public Result<List<Map<String, Object>>> queryStrategyTags(
			@RequestParam(value = "sku", required = false) String sku,
			@RequestParam(value = "dimension", required = false) String dimension,
			@RequestParam(value = "limit", required = false, defaultValue = "5000") Integer limit);

	@PostMapping("/amazon/api/v1/strategy/weight/batch-import")
	public Result<Map<String, Object>> batchImportWeights(@RequestBody List<Map<String, Object>> rows,
			@RequestParam(value = "operator", required = false) Long operator,
			@RequestParam(value = "skipLocked", required = false, defaultValue = "true") boolean skipLocked);

	@PostMapping("/amazon/api/v1/strategy/tag/batch-import")
	public Result<Map<String, Object>> batchImportTags(@RequestBody List<Map<String, Object>> rows,
			@RequestParam(value = "operator", required = false) Long operator);

	@PostMapping("/amazon/api/v1/strategy/batch-query")
	public Result<Map<String, Object>> batchQueryForExport(@RequestBody List<String> skus);
}
