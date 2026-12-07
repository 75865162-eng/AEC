package com.aec.amazon.product.service.impl;

import com.amazon.spapi.SellingPartnerAPIAA.LWAException;
import com.amazon.spapi.api.CustomerFeedbackApi;
import com.amazon.spapi.client.ApiException;
import com.amazon.spapi.model.customerfeedback.*;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.aec.amazon.auth.pojo.entity.AmazonAuthority;
import com.aec.amazon.auth.service.IAmazonAuthorityService;
import com.aec.amazon.auth.service.impl.ApiBuildService;
import com.aec.amazon.product.pojo.entity.AmzProductRefreshType;
import com.aec.amazon.product.pojo.entity.ProductInReview;
import com.aec.amazon.product.pojo.entity.ProductInReviewTopic;
import com.aec.amazon.product.pojo.entity.ProductInfo;
import com.aec.amazon.product.service.IProductInReviewService;
import com.aec.amazon.product.mapper.ProductInReviewMapper;
import com.aec.amazon.product.mapper.ProductInReviewTopicMapper;
import com.aec.amazon.product.service.IProductInfoService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
* @author liufei
* @description 针对表【t_product_in_review】的数据库操作Service实现
* @createDate 2025-07-09 17:29:52
*/
@Slf4j
@Service
public class ProductInReviewServiceImpl extends ServiceImpl<ProductInReviewMapper, ProductInReview>
    implements IProductInReviewService {

    /**
     * Customer Feedback API (2024-06-01) 服务端仅接受 7 个 marketplaceId 枚举，
     * 不含加拿大/墨西哥/巴西。北美为联合商城(US/CA/MX/BR)，评论洞察统一从 US 站点可取，
     * 故将 CA/MX/BR(及 NULL/未知值) 归一到 US 入口 ATVPDKIKX0DER 再发起请求，
     * 避免原样透传 CA(A2EUQ1WTGCTBG2) 触发 400 InvalidInput enum constraint。
     * 商品自身的站点归属不受影响，仅映射“评论接口请求参数”。
     */
    private static final String CF_US_MARKETPLACE = "ATVPDKIKX0DER";
    private static final Set<String> CF_SUPPORTED_MARKETPLACES = new HashSet<>(Arrays.asList(
        "ATVPDKIKX0DER", // US
        "A1F83G8C2ARO7P", // UK
        "A1PA6795UKMFR9", // DE
        "A1RKKUPIHCS9HS", // ES
        "A1VC38T7YXB528", // JP
        "A13V1IB3VIYZZH", // FR
        "APJ6JRA9NG5V4"  // IT
    ));

    /**
     * 把商品 marketplaceId 映射为 Customer Feedback API 可接受的值。
     * 7 个原生支持站点原样透传；其余（CA/MX/BR/NULL/未知）归一到 US 入口。
     */
    private String mapFeedbackMarketplaceId(String marketplaceid) {
        if (marketplaceid != null && CF_SUPPORTED_MARKETPLACES.contains(marketplaceid)) {
            return marketplaceid;
        }
        return CF_US_MARKETPLACE;
    }

    @Autowired
    @Lazy
    IAmazonAuthorityService amazonAuthorityService;

    @Autowired
    @Lazy
    IProductInfoService iProductInfoService;

    @Autowired
    ApiBuildService apiBuildService;

    @Autowired
    ProductInReviewTopicMapper topicMapper;

    @Override
    public void capture(AmazonAuthority amazonAuthority, AmzProductRefreshType skuRefresh) {
        CustomerFeedbackApi api = apiBuildService.getCustomerFeedbackApi(amazonAuthority);
        try {
            // 需要通过pid获取产品信息来获取asin和marketplaceid
            // 这里暂时使用空值，实际使用时需要从产品信息表获取
            ItemReviewTopicsResponse response = api.getItemReviewTopics(skuRefresh.getAsin(), mapFeedbackMarketplaceId(skuRefresh.getMarketplaceid()), "STAR_RATING_IMPACT");
            System.out.println(response.toString());

        } catch (ApiException e) {
            throw new RuntimeException(e);
        } catch (LWAException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public ItemReviewTopicsResponse getItemReviewTopics(String  amazonauthid, String asin, String marketplaceid,String sortBy) {
        AmazonAuthority amazonAuthority = this.amazonAuthorityService.getById(amazonauthid);
        CustomerFeedbackApi api = apiBuildService.getCustomerFeedbackApi(amazonAuthority);
        try {
            ItemReviewTopicsResponse response = api.getItemReviewTopics(asin, mapFeedbackMarketplaceId(marketplaceid), sortBy);
            return response;

        } catch (ApiException e) {
            throw new RuntimeException(e);
        } catch (LWAException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public ItemReviewTrendsResponse getItemReviewTrends(String  amazonauthid, String asin, String marketplaceid) {
        AmazonAuthority amazonAuthority = this.amazonAuthorityService.getById(amazonauthid);
        CustomerFeedbackApi api = apiBuildService.getCustomerFeedbackApi(amazonAuthority);
        try {
            ItemReviewTrendsResponse response = api.getItemReviewTrends(asin, mapFeedbackMarketplaceId(marketplaceid));
            return response;

        } catch (ApiException e) {
            throw new RuntimeException(e);
        } catch (LWAException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public BrowseNodeResponse getItemBrowseNode(String amazonauthid, String asin, String marketplaceid) {
        AmazonAuthority amazonAuthority = this.amazonAuthorityService.getById(amazonauthid);
        CustomerFeedbackApi api = apiBuildService.getCustomerFeedbackApi(amazonAuthority);
        try {
            BrowseNodeResponse response = api.getItemBrowseNode(asin, mapFeedbackMarketplaceId(marketplaceid));
            return response;
        } catch (ApiException e) {
            throw new RuntimeException(e);
        } catch (LWAException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public BrowseNodeReviewTopicsResponse getBrowseNodeReviewTopics(String amazonauthid, String marketplaceid, String browsenode, String sortby) {
        AmazonAuthority amazonAuthority = this.amazonAuthorityService.getById(amazonauthid);
        CustomerFeedbackApi api = apiBuildService.getCustomerFeedbackApi(amazonAuthority);
        try {
            BrowseNodeReviewTopicsResponse response = api.getBrowseNodeReviewTopics(browsenode, mapFeedbackMarketplaceId(marketplaceid), sortby);
            return response;
        } catch (ApiException e) {
            throw new RuntimeException(e);
        } catch (LWAException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public BrowseNodeReviewTrendsResponse getBrowseNodeReviewTrends(String amazonauthid, String marketplaceid, String browsenode) {
        AmazonAuthority amazonAuthority = this.amazonAuthorityService.getById(amazonauthid);
        CustomerFeedbackApi api = apiBuildService.getCustomerFeedbackApi(amazonAuthority);
        try {
            BrowseNodeReviewTrendsResponse response = api.getBrowseNodeReviewTrends(browsenode, mapFeedbackMarketplaceId(marketplaceid));
            return response;
        } catch (ApiException e) {
            throw new RuntimeException(e);
        } catch (LWAException e) {
            throw new RuntimeException(e);
        }

    }

    @Override
    public BrowseNodeReturnTopicsResponse getBrowseNodeReturnTopics(String amazonauthid, String marketplaceid, String browsenode) {
        AmazonAuthority amazonAuthority = this.amazonAuthorityService.getById(amazonauthid);
        CustomerFeedbackApi api = apiBuildService.getCustomerFeedbackApi(amazonAuthority);
        try {
            BrowseNodeReturnTopicsResponse response = api.getBrowseNodeReturnTopics(browsenode, mapFeedbackMarketplaceId(marketplaceid));
            return response;
        } catch (ApiException e) {
            throw new RuntimeException(e);
        } catch (LWAException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public BrowseNodeReturnTrendsResponse getBrowseNodeReturnTrends(String amazonauthid, String marketplaceid, String browsenode) {
        AmazonAuthority amazonAuthority = this.amazonAuthorityService.getById(amazonauthid);
        CustomerFeedbackApi api = apiBuildService.getCustomerFeedbackApi(amazonAuthority);
        try {
            BrowseNodeReturnTrendsResponse response = api.getBrowseNodeReturnTrends(browsenode, mapFeedbackMarketplaceId(marketplaceid));
            return response;
        } catch (ApiException e) {
            throw new RuntimeException(e);
        } catch (LWAException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 批量采集所有商品的 Customer Feedback 评论洞察话题并落库（quartz 每日低频调用）。
     * 复用 refreshAllProductFees 的分页骨架：按 auth 缓存 API、单商品异常容错、批量 upsert。
     * 仅处理 CF API 原生支持的 7 站点，其余站点跳过（前端显示 '-'）。
     */
    @Override
    public String refreshAllTopics() {
        int pageSize = 100;
        int currentPage = 1;
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProductInfo> qw =
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProductInfo>()
                        .isNotNull(ProductInfo::getSku)
                        .isNotNull(ProductInfo::getAsin)
                        .isNotNull(ProductInfo::getAmazonAuthId)
                        .isNotNull(ProductInfo::getMarketplaceid);
        Map<String, CustomerFeedbackApi> apiCache = new HashMap<>();
        Set<String> failedAuthIds = new HashSet<>();
        int scanned = 0, saved = 0, failed = 0;
        Date now = new Date();

        IPage<ProductInfo> page = iProductInfoService.page(new Page<>(currentPage, pageSize), qw);
        while (page.getRecords() != null && !page.getRecords().isEmpty()) {
            List<ProductInReviewTopic> toSave = new ArrayList<>();
            for (ProductInfo product : page.getRecords()) {
                scanned++;
                // 仅 CF API 原生支持的 7 站点；其余站点跳过
                if (!CF_SUPPORTED_MARKETPLACES.contains(product.getMarketplaceid())) {
                    continue;
                }
                String authIdStr = String.valueOf(product.getAmazonAuthId());
                if (failedAuthIds.contains(authIdStr)) {
                    continue;
                }
                try {
                    CustomerFeedbackApi api = apiCache.get(authIdStr);
                    if (api == null) {
                        AmazonAuthority auth = amazonAuthorityService.getById(product.getAmazonAuthId());
                        if (auth == null || auth.getRefreshToken() == null) {
                            log.warn("CF话题采集：auth无效，跳过该auth下所有商品, authId={}", authIdStr);
                            failedAuthIds.add(authIdStr);
                            continue;
                        }
                        api = apiBuildService.getCustomerFeedbackApi(auth);
                        apiCache.put(authIdStr, api);
                    }
                    ItemReviewTopicsResponse resp = api.getItemReviewTopics(
                            product.getAsin(), product.getMarketplaceid(), "STAR_RATING_IMPACT");
                    if (resp == null || resp.getTopics() == null) {
                        continue;
                    }
                    // 正面话题 sentiment=0
                    collectTopics(resp.getTopics().getPositiveTopics(), product, 0, now, toSave);
                    // 负面话题 sentiment=1
                    collectTopics(resp.getTopics().getNegativeTopics(), product, 1, now, toSave);
                } catch (Exception e) {
                    failed++;
                    log.warn("CF话题采集：商品 {} asin={} 失败: {}", product.getId(), product.getAsin(), e.getMessage());
                }
            }
            if (!toSave.isEmpty()) {
                topicMapper.upsertBatch(toSave);
                saved += toSave.size();
            }
            if (page.getCurrent() * page.getSize() >= page.getTotal()) {
                break;
            }
            currentPage++;
            page = iProductInfoService.page(new Page<>(currentPage, pageSize), qw);
        }
        String summary = "CF话题采集完成: scanned=" + scanned + ", saved=" + saved + ", failed=" + failed;
        log.info(summary);
        return summary;
    }

    /** 把话题列表转换为落库实体（asinMetrics 口径：话题级提及数/占比/星级影响）。 */
    private void collectTopics(List<ItemReviewTopic> topics, ProductInfo product, int sentiment,
                               Date now, List<ProductInReviewTopic> out) {
        if (topics == null) {
            return;
        }
        for (ItemReviewTopic t : topics) {
            if (t == null || t.getTopic() == null) {
                continue;
            }
            ItemReviewTopicMetrics m = t.getAsinMetrics();
            ProductInReviewTopic row = new ProductInReviewTopic();
            row.setAsin(product.getAsin());
            row.setMarketplaceid(product.getMarketplaceid());
            row.setTopic(t.getTopic());
            row.setSentiment(sentiment);
            if (m != null) {
                if (m.getNumberOfMentions() != null) row.setNumberOfMentions(m.getNumberOfMentions());
                if (m.getOccurrencePercentage() != null) row.setOccurrencePercentage(BigDecimal.valueOf(m.getOccurrencePercentage().doubleValue()));
                if (m.getStarRatingImpact() != null) row.setStarRatingImpact(BigDecimal.valueOf(m.getStarRatingImpact().doubleValue()));
            }
            row.setRefreshtime(now);
            out.add(row);
        }
    }
}




