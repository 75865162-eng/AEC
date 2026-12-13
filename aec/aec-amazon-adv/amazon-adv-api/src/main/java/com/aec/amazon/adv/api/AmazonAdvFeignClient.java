package com.aec.amazon.adv.api;

import com.aec.common.result.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

/**
 * @author haoxr
 * @description TODO
 * @createTime 2021/3/13 11:59
 */
@Component
@FeignClient(value = "aec-amazon-adv")
public interface AmazonAdvFeignClient {
    @PostMapping("/amazonadv/api/v1/ads/invoices/getInvoicesSummary")
    public Result<Map<String,Object>> getInvoicesSummaryAction(@RequestBody Map<String,Object> param);

    @PostMapping("/amazonadv/api/v1/advReport/getCostGroupByMonth")
    public Result<List<Map<String, Object>>> getCostGroupByMonth(@RequestBody Map<String, Object> param);

    /** DHC 补录闭环：触发广告报表按日期重新拉取（复用 adv 服务既有实现）。 */
    @GetMapping("/amazonadv/api/v1/advschedule/requestReportByDate")
    public Result<?> requestReportByDate(@RequestParam("authid") String authid,
                                          @RequestParam(value = "start", required = false) String start,
                                          @RequestParam(value = "end", required = false) String end);
}
