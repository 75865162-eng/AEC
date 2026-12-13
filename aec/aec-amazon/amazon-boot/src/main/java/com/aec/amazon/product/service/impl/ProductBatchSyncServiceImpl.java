package com.aec.amazon.product.service.impl;

import com.amazon.spapi.SellingPartnerAPIAA.LWAException;
import com.amazon.spapi.client.ApiException;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.aec.amazon.auth.pojo.entity.AmazonAuthority;
import com.aec.amazon.auth.service.IAmazonAuthorityService;
import com.aec.amazon.auth.service.impl.ApiBuildService;
import com.aec.amazon.product.mapper.ProductInOptMapper;
import com.aec.amazon.product.pojo.entity.ProductInOpt;
import com.aec.amazon.product.pojo.entity.ProductInfo;
import com.aec.amazon.product.service.IProductBatchSyncService;
import com.aec.amazon.product.service.IProductInfoService;
import com.aec.common.pojo.entity.Picture;
import com.aec.common.result.Result;
import com.aec.common.service.IPictureService;
import com.aec.common.service.impl.PictureServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 批量同步当前在售 listing 实现。
 * 数据源：Listings Items API 批量接口 GET /listings/2021-08-01/items/{sellerId}
 * （由 {@link ApiBuildService#fetchListingsBatch} 提供，复用 SDK 签名/LWA/限流）。
 * 图片与售价均在该接口一次返回，无需再调 GetPricing（历史 sku 早已 404）。
 */
@Slf4j
@Service
public class ProductBatchSyncServiceImpl implements IProductBatchSyncService {

    @Autowired
    ApiBuildService apiBuildService;

    @Resource
    IProductInfoService iProductInfoService;

    @Resource
    IAmazonAuthorityService amazonAuthorityService;

    @Autowired
    IPictureService pictureService;

    @Resource
    ProductInOptMapper productInOptMapper;

    @Override
    public Result<?> syncByAuth(String authid, String marketplaceId, int maxPages) {
        AmazonAuthority auth = amazonAuthorityService.getById(authid);
        if (auth == null) {
            return Result.failed("未找到对应授权");
        }
        Map<String, Object> stat = syncListings(auth, marketplaceId, maxPages);
        return Result.success(stat);
    }

    @Override
    public Map<String, Object> syncListings(AmazonAuthority auth, String marketplaceId, int maxPages) {
        Map<String, Object> stat = new HashMap<String, Object>();
        int total = 0, created = 0, updated = 0, withImage = 0, withPrice = 0, failed = 0;
        String nextToken = null;
        int pages = 0;
        try {
            do {
                JsonObject page = apiBuildService.fetchListingsBatch(auth, marketplaceId, nextToken);
                if (page == null) {
                    log.warn("批量拉取 listing 返回空: auth={}, market={}, page={}", auth.getId(), marketplaceId, pages);
                    break;
                }
                JsonArray items = page.has("items") && page.get("items").isJsonArray()
                        ? page.getAsJsonArray("items") : new JsonArray();
                for (JsonElement el : items) {
                    if (el == null || !el.isJsonObject()) {
                        continue;
                    }
                    total++;
                    try {
                        boolean[] flags = syncOne(auth, marketplaceId, el.getAsJsonObject());
                        if (flags[0]) created++; else updated++;
                        if (flags[1]) withImage++;
                        if (flags[2]) withPrice++;
                    } catch (Exception e) {
                        failed++;
                        log.warn("同步单个 listing 失败: market={}, item={}, err={}",
                                marketplaceId, el.toString().substring(0, Math.min(200, el.toString().length())), e.getMessage());
                    }
                }
                JsonObject pagination = page.has("pagination") && page.get("pagination").isJsonObject()
                        ? page.getAsJsonObject("pagination") : null;
                nextToken = (pagination != null && pagination.has("nextToken") && !pagination.get("nextToken").isJsonNull())
                        ? pagination.get("nextToken").getAsString() : null;
                pages++;
                log.info("批量同步 listing 进度: market={}, page={}, pageItems={}, total={}, nextToken={}",
                        marketplaceId, pages, items.size(), total, nextToken != null);
            } while (nextToken != null && (maxPages <= 0 || pages < maxPages));
        } catch (Exception e) {
            log.error("批量同步 listing 异常: auth={}, market={}", auth.getId(), marketplaceId, e);
        }
        stat.put("total", total);
        stat.put("created", created);
        stat.put("updated", updated);
        stat.put("withImage", withImage);
        stat.put("withPrice", withPrice);
        stat.put("failed", failed);
        stat.put("pages", pages);
        return stat;
    }

    /**
     * 同步单个 listing。
     *
     * @return {是否新建, 是否有图, 是否有价}
     */
    private boolean[] syncOne(AmazonAuthority auth, String marketplaceId, JsonObject item) {
        String sku = getStr(item, "sku");
        if (sku == null || sku.trim().isEmpty()) {
            return new boolean[]{false, false, false};
        }
        // 【2026-12-14】防御：amzn.gr. 开头的希腊站虚拟物流 SKU 一律不入库（历史残留残缺商品）。
        if (sku.trim().toLowerCase().startsWith("amzn.gr.")) {
            return new boolean[]{false, false, false};
        }
        JsonArray summaries = item.has("summaries") && item.get("summaries").isJsonArray()
                ? item.getAsJsonArray("summaries") : new JsonArray();
        // 取当前站点的 summary
        JsonObject summary = null;
        for (JsonElement se : summaries) {
            if (se != null && se.isJsonObject()) {
                JsonObject s = se.getAsJsonObject();
                String mp = getStr(s, "marketplaceId");
                if (mp == null || mp.equals(marketplaceId)) {
                    summary = s;
                    if (mp != null) break;
                }
            }
        }
        String asin = summary != null ? getStr(summary, "asin") : null;
        String name = summary != null ? getStr(summary, "itemName") : null;
        String fnsku = summary != null ? getStr(summary, "fnSku") : null;

        // 图片 URL
        String imageUrl = null;
        if (summary != null && summary.has("mainImage") && summary.get("mainImage").isJsonObject()) {
            imageUrl = getStr(summary.getAsJsonObject("mainImage"), "link");
        }
        // 售价：优先 offers[].price.amount，其次 attributes.purchasable_offer[].our_price[].value_with_tax
        BigDecimal price = extractPrice(item);

        List<ProductInfo> existList = iProductInfoService.selectBySku(sku, marketplaceId, auth.getId());
        ProductInfo info = (existList != null && !existList.isEmpty()) ? existList.get(0) : null;
        boolean isNew = info == null;
        if (info == null) {
            info = new ProductInfo();
            info.setId(amazonAuthorityService.getUUID());
            info.setSku(sku);
            info.setMarketplaceid(marketplaceId);
            info.setAmazonAuthId(new BigInteger(auth.getId()));
            info.setFulfillChannel("DEFAULT");
            info.setInvalid(false);
            info.setDisable(false);
            info.setIsparent(false);
        }

        boolean needUpdate = isNew;
        if (info.getAsin() == null && asin != null) { info.setAsin(asin); needUpdate = true; }
        if (info.getName() == null && name != null) { info.setName(name); needUpdate = true; }
        if (info.getFnsku() == null && fnsku != null) { info.setFnsku(fnsku); needUpdate = true; }
        if (summary != null) {
            String status = joinStatus(summary);
            if (status != null && (info.getStatus() == null || !status.equals(info.getStatus()))) {
                info.setStatus(status); needUpdate = true;
            }
        }
        // 价格写入主表 price 字段（商品页 ifnull(op.buyprice,t.price) 取价）
        if (price != null && info.getPrice() == null) {
            info.setPrice(price); needUpdate = true;
        }

        // 图片下载落库
        boolean hasImg = false;
        if (imageUrl != null && !imageUrl.trim().isEmpty()) {
            String path = PictureServiceImpl.productImgPath + auth.getShopId() + "/"
                    + auth.getId() + "/" + marketplaceId + "/";
            try {
                Picture picture = pictureService.downloadPicture(imageUrl, path,
                        info.getImage() != null ? info.getImage().toString() : null);
                if (picture != null && picture.getId() != null) {
                    if (info.getImage() == null || !info.getImage().toString().equals(picture.getId())) {
                        info.setImage(new BigInteger(picture.getId()));
                        needUpdate = true;
                    }
                    hasImg = true;
                }
            } catch (Exception e) {
                log.warn("下载图片失败: sku={}, url={}, err={}", sku, imageUrl, e.getMessage());
            }
        }

        if (needUpdate) {
            info.setRefreshtime(java.time.LocalDateTime.now());
            if (isNew) {
                iProductInfoService.save(info);
            } else {
                iProductInfoService.updateById(info);
            }
        }

        // ProductInOpt：写 buyprice，供商品页取价； fulfillment 数量供库存显示
        ProductInOpt opt = productInOptMapper.selectById(info.getId());
        if (opt == null) {
            opt = new ProductInOpt();
            opt.setPid(new BigInteger(info.getId()));
            opt.setDisable(false);
            opt.setLastupdate(new Date());
        }
        boolean optChanged = false;
        if (price != null && opt.getBuyprice() == null) {
            opt.setBuyprice(price); optChanged = true;
        }
        Integer qty = extractFulfillment(item);
        if (qty != null && (opt.getFulfillmentAvailability() == null || !qty.equals(opt.getFulfillmentAvailability()))) {
            opt.setFulfillmentAvailability(qty); optChanged = true;
        }
        if (optChanged || opt.getLastupdate() == null) {
            opt.setLastupdate(new Date());
            if (opt.getPid() == null) {
                productInOptMapper.insert(opt);
            } else {
                productInOptMapper.updateById(opt);
            }
        }
        return new boolean[]{isNew, hasImg, price != null};
    }

    /** 从 offers[0].price.amount 或 attributes.purchasable_offer 提取售价 */
    private BigDecimal extractPrice(JsonObject item) {
        try {
            if (item.has("offers") && item.get("offers").isJsonArray()) {
                JsonArray offers = item.getAsJsonArray("offers");
                for (JsonElement oe : offers) {
                    if (oe == null || !oe.isJsonObject()) continue;
                    JsonObject offer = oe.getAsJsonObject();
                    String offerType = getStr(offer, "offerType");
                    if (offerType != null && !"B2C".equals(offerType)) continue;
                    if (offer.has("price") && offer.get("price").isJsonObject()) {
                        String amount = getStr(offer.getAsJsonObject("price"), "amount");
                        if (amount != null) return new BigDecimal(amount);
                    }
                }
            }
            if (item.has("attributes") && item.get("attributes").isJsonObject()) {
                JsonObject attrs = item.getAsJsonObject("attributes");
                if (attrs.has("purchasable_offer") && attrs.get("purchasable_offer").isJsonArray()) {
                    JsonArray pos = attrs.getAsJsonArray("purchasable_offer");
                    if (pos.size() > 0 && pos.get(0).isJsonObject()) {
                        JsonObject po = pos.get(0).getAsJsonObject();
                        if (po.has("our_price") && po.get("our_price").isJsonArray()) {
                            JsonArray ops = po.getAsJsonArray("our_price");
                            if (ops.size() > 0 && ops.get(0).isJsonObject()) {
                                JsonObject op = ops.get(0).getAsJsonObject();
                                if (op.has("schedule") && op.get("schedule").isJsonArray()) {
                                    JsonArray sch = op.getAsJsonArray("schedule");
                                    if (sch.size() > 0 && sch.get(0).isJsonObject()) {
                                        JsonElement vt = sch.get(0).getAsJsonObject().get("value_with_tax");
                                        if (vt != null && !vt.isJsonNull()) return vt.getAsBigDecimal();
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("解析价格失败: {}", e.getMessage());
        }
        return null;
    }

    /** 从 fulfillmentAvailability[] 累加可售库存 */
    private Integer extractFulfillment(JsonObject item) {
        try {
            if (item.has("fulfillmentAvailability") && item.get("fulfillmentAvailability").isJsonArray()) {
                JsonArray fa = item.getAsJsonArray("fulfillmentAvailability");
                int sum = 0;
                boolean any = false;
                for (JsonElement fe : fa) {
                    if (fe == null || !fe.isJsonObject()) continue;
                    JsonElement q = fe.getAsJsonObject().get("quantity");
                    if (q != null && !q.isJsonNull()) { sum += q.getAsInt(); any = true; }
                }
                return any ? sum : null;
            }
        } catch (Exception e) {
            log.warn("解析库存失败: {}", e.getMessage());
        }
        return null;
    }

    private String joinStatus(JsonObject summary) {
        if (!summary.has("status") || !summary.get("status").isJsonArray()) return null;
        JsonArray arr = summary.getAsJsonArray("status");
        StringBuilder sb = new StringBuilder();
        for (JsonElement se : arr) {
            if (se == null || se.isJsonNull()) continue;
            if (sb.length() > 0) sb.append(",");
            sb.append(se.getAsString());
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private String getStr(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return null;
        return obj.get(key).getAsString();
    }
}
