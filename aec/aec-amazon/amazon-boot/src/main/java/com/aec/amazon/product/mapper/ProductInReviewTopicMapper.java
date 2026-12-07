package com.aec.amazon.product.mapper;

import com.aec.amazon.product.pojo.entity.ProductInReviewTopic;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * Customer Feedback 评论洞察话题 Mapper。
 */
@Mapper
public interface ProductInReviewTopicMapper extends BaseMapper<ProductInReviewTopic> {

    /** 批量 upsert 话题（唯一键 asin+marketplaceid+topic+sentiment）。 */
    int upsertBatch(@Param("list") List<ProductInReviewTopic> list);
}
