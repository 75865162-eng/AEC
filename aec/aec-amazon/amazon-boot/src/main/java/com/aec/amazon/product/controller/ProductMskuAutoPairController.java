package com.aec.amazon.product.controller;

import java.util.Map;

import com.aec.amazon.product.service.IProductInOptService;
import com.aec.common.result.Result;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.annotation.Resource;

/**
 * ASIN 自动配对调度端点。供 Quartz 每天定时调用 / 页面立即执行。
 * 逻辑：按 ASIN=物料SKU 自动写 msku 配对（仅补空、幂等）。
 * 图片、尺寸不在本端点处理，由用户在产品管理页面手动点「同步图片/尺寸」按钮。
 * 纯新增端点，不改任何核心链路。
 */
@Api(tags = "ASIN自动配对")
@RestController
@RequestMapping("/api/v1/report/product/productMskuAutoPair")
public class ProductMskuAutoPairController {
    private static final Logger log = LoggerFactory.getLogger(ProductMskuAutoPairController.class);

    @Resource
    private IProductInOptService productInOptService;

    @ApiOperation("按ASIN自动配对写msku（幂等，仅补空；图片/尺寸手动同步）")
    @GetMapping("/run")
    public Result<?> run() {
        try {
            Map<String, Object> stat = productInOptService.autoPairByAsin();
            return Result.success(stat);
        } catch (Exception e) {
            log.error("[msku-autopair] run error", e);
            return Result.failed("自动配对执行失败: " + e.getMessage());
        }
    }
}
