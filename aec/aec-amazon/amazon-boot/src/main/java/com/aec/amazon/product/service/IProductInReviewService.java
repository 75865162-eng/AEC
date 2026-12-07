package com.aec.amazon.product.service;

import com.amazon.spapi.model.customerfeedback.*;
import com.aec.amazon.auth.pojo.entity.AmazonAuthority;
import com.aec.amazon.product.pojo.entity.AmzProductRefreshType;
import com.aec.amazon.product.pojo.entity.ProductInReview;
import com.baomidou.mybatisplus.extension.service.IService;

/**
* @author liufei
* @description 针对表【t_product_in_review】的数据库操作Service
* @createDate 2025-07-09 17:29:52
*/
public interface IProductInReviewService extends IService<ProductInReview> {
    void capture(AmazonAuthority amazonAuthority, AmzProductRefreshType skuRefresh);
    public ItemReviewTopicsResponse       getItemReviewTopics(String  amazonauthid, String asin, String marketplaceid, String sortBy);
    public ItemReviewTrendsResponse       getItemReviewTrends(String  amazonauthid, String asin, String marketplaceid);
    public BrowseNodeResponse             getItemBrowseNode(String amazonauthid, String asin, String marketplaceid);
    public BrowseNodeReviewTopicsResponse getBrowseNodeReviewTopics(String amazonauthid, String marketplaceid, String browsenode, String sortby) ;
    public BrowseNodeReviewTrendsResponse getBrowseNodeReviewTrends(String amazonauthid, String marketplaceid, String browsenode);
    public BrowseNodeReturnTopicsResponse getBrowseNodeReturnTopics(String amazonauthid, String marketplaceid, String browsenode);
    public BrowseNodeReturnTrendsResponse getBrowseNodeReturnTrends(String amazonauthid, String marketplaceid, String browsenode);

    /**
     * 批量采集所有商品的 Customer Feedback 评论洞察话题并落库（quartz 调用）。
     * 仅处理 CF API 支持的站点，其余站点跳过。
     * @return 本次处理摘要
     */
    String refreshAllTopics();
}
