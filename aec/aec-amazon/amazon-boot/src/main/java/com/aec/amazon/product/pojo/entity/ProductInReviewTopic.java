package com.aec.amazon.product.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/**
 * Customer Feedback 评论洞察话题落库（t_product_in_review_topic）。
 * 数据源：SP-API Customer Feedback API v2024-06-01 getItemReviewTopics。
 * starRatingImpact 为话题对星级影响分（非商品星级），numberOfMentions 为话题提及人数（非评论总数）。
 */
@TableName(value = "t_product_in_review_topic")
@Data
public class ProductInReviewTopic {
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private String asin;

    private String marketplaceid;

    /** 话题(英文topic) */
    private String topic;

    /** 0=正面positive 1=负面negative */
    private Integer sentiment;

    /** 话题提及人数 */
    private Integer numberOfMentions;

    /** 话题发生率(%) */
    private BigDecimal occurrencePercentage;

    /** 话题对星级影响分(非商品星级) */
    private BigDecimal starRatingImpact;

    /** 采集时间 */
    private Date refreshtime;
}
