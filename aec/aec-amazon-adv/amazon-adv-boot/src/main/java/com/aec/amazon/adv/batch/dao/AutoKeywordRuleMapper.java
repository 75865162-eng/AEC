package com.aec.amazon.adv.batch.dao;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.aec.amazon.adv.batch.pojo.AutoKeywordRule;
import com.aec.amazon.base.BaseMapper;

@Mapper
public interface AutoKeywordRuleMapper extends BaseMapper<AutoKeywordRule> {

    /**
     * 扫描候选搜索词的「按天明细」：近 N 天搜索词报表 JOIN 文本表 JOIN 归因表，按 queryid+广告活动+广告组+日期 聚合。
     * 不做 LIMIT 截断，也不在 SQL 里做窗口聚合——各条件组的时间窗口不同，
     * 由服务层按条件窗口在内存中汇总后再精筛，避免只扫了排序靠前的一小部分词。
     * 归因表按 keywordId 关联，避免同词多关键词行 JOIN 放大转化/销售额。
     * campaignid/adgroupid 为 null 时不加对应过滤（该 profile 全部）。
     */
    @Select({
        "<script>",
        "SELECT q.id AS queryid, q.query AS queryText,",
        "  a.campaignId AS campaignid, a.adGroupId AS adgroupid,",
        "  c.name AS campaignName, g.name AS adgroupName,",
        "  MAX(c.targetingType) AS campaignTargetingType,",
        "  MAX(g.defaultBid) AS adgroupDefaultBid,",
        "  a.bydate AS bydate,",
        "  SUM(a.clicks) AS clicks, SUM(a.cost) AS cost,",
        "  SUM(IFNULL(att.attributedConversions7d,0)) AS conversions,",
        "  SUM(IFNULL(att.attributedSales7d,0)) AS sales,",
        "  SUM(a.impressions) AS impressions",
        "FROM db_amazon_adv.t_amz_adv_rpt2_sp_keywords_query a",
        "JOIN db_amazon_adv.t_amz_adv_rpt_query q ON q.id = a.queryid",
        "LEFT JOIN db_amazon_adv.t_amz_adv_rpt2_sp_keywords_query_attributed att",
        "  ON att.queryid = a.queryid AND att.bydate = a.bydate AND att.keywordId = a.keywordId",
        "LEFT JOIN db_amazon_adv.t_amz_adv_campaigns c",
        "  ON c.campaignId = a.campaignId AND c.profileid = a.profileid",
        "LEFT JOIN db_amazon_adv.t_amz_adv_adgroups g",
        "  ON g.adGroupId = a.adGroupId AND g.campaignId = a.campaignId AND g.profileid = a.profileid",
        "WHERE a.profileid = #{profileid,jdbcType=BIGINT}",
        "  AND a.bydate BETWEEN #{startDate} AND #{endDate}",
        "  AND a.clicks IS NOT NULL",
        "  AND (c.targetingType IS NULL OR UPPER(c.targetingType) != 'AUTO')",
        "<if test='campaignid != null'> AND a.campaignId = #{campaignid,jdbcType=BIGINT} </if>",
        "<if test='adgroupid != null'> AND a.adGroupId = #{adgroupid,jdbcType=BIGINT} </if>",
        "GROUP BY q.id, q.query, a.campaignId, a.adGroupId, c.name, g.name, a.bydate",
        "</script>"
    })
    List<Map<String, Object>> scanDailyRows(@Param("profileid") BigInteger profileid,
                                            @Param("campaignid") BigInteger campaignid,
                                            @Param("adgroupid") BigInteger adgroupid,
                                            @Param("startDate") String startDate,
                                            @Param("endDate") String endDate);

    /** 查询某广告组下是否已存在同名同匹配类型的关键词（去重） */
    @Select("SELECT COUNT(*) FROM db_amazon_adv.t_amz_adv_keywords " +
            "WHERE profileid=#{profileid} AND adgroupid=#{adgroupid} " +
            "AND keywordText=#{keywordText} AND matchType=#{matchType}")
    int countExistingKeyword(@Param("profileid") BigInteger profileid,
                             @Param("adgroupid") BigInteger adgroupid,
                             @Param("keywordText") String keywordText,
                             @Param("matchType") String matchType);

    /** 某广告组本地关键词总数（用于识别亚马逊 SP 每广告组 1000 条关键词上限，已归档不计） */
    @Select("SELECT COUNT(*) FROM db_amazon_adv.t_amz_adv_keywords " +
            "WHERE profileid=#{profileid} AND adgroupid=#{adgroupid} " +
            "AND (state IS NULL OR LOWER(state) <> 'archived')")
    int countKeywordsInAdgroup(@Param("profileid") BigInteger profileid,
                               @Param("adgroupid") BigInteger adgroupid);

    /** 广告活动投放类型（AUTO 自动投放活动不允许手动添加关键词） */
    @Select("SELECT targetingType FROM db_amazon_adv.t_amz_adv_campaigns " +
            "WHERE profileid=#{profileid} AND campaignId=#{campaignid} LIMIT 1")
    String selectCampaignTargetingType(@Param("profileid") BigInteger profileid,
                                       @Param("campaignid") BigInteger campaignid);
}
