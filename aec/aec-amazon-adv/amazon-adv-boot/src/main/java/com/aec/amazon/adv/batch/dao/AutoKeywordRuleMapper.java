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
     * 扫描候选搜索词：近 N 天搜索词报表 JOIN 文本表 JOIN 归因表，按 queryid 聚合。
     * 使用完整库名前缀（同 MySQL 实例跨库），不依赖 db.other-tables 配置。
     * campaignid/adgroupid 为 null 时不加对应过滤（该 profile 全部）。
     */
    @Select({
        "<script>",
        "SELECT q.id AS queryid, q.query AS queryText,",
        "  a.campaignid AS campaignid, a.adgroupid AS adgroupid,",
        "  c.name AS campaignName, g.name AS adgroupName,",
        "  SUM(a.clicks) AS clicks, SUM(a.cost) AS cost,",
        "  SUM(IFNULL(att.attributedConversions7d,0)) AS conversions,",
        "  SUM(IFNULL(att.attributedSales7d,0)) AS sales,",
        "  SUM(a.impressions) AS impressions",
        "FROM db_amazon_adv.t_amz_adv_rpt2_sp_keywords_query a",
        "JOIN db_amazon_adv.t_amz_adv_rpt_query q ON q.id = a.queryid",
        "LEFT JOIN db_amazon_adv.t_amz_adv_rpt2_sp_keywords_query_attributed att",
        "  ON att.queryid = a.queryid AND att.bydate = a.bydate",
        "LEFT JOIN db_amazon_adv.t_amz_adv_campaigns c",
        "  ON c.campaignId = a.campaignid AND c.profileid = a.profileid",
        "LEFT JOIN db_amazon_adv.t_amz_adv_adgroups g",
        "  ON g.adGroupId = a.adgroupid AND g.campaignId = a.campaignid AND g.profileid = a.profileid",
        "WHERE a.profileid = #{profileid,jdbcType=BIGINT}",
        "  AND a.bydate >= DATE_SUB(CURDATE(), INTERVAL #{lookbackDays} DAY)",
        "  AND a.clicks IS NOT NULL",
        "<if test='campaignid != null'> AND a.campaignid = #{campaignid,jdbcType=BIGINT} </if>",
        "<if test='adgroupid != null'> AND a.adgroupid = #{adgroupid,jdbcType=BIGINT} </if>",
        "GROUP BY q.id, q.query, a.campaignid, a.adgroupid, c.name, g.name",
        "HAVING SUM(a.clicks) >= #{minClicks}",
        "   AND SUM(IFNULL(att.attributedConversions7d,0)) >= #{minConversions}",
        "ORDER BY conversions DESC, cost DESC",
        "LIMIT #{limit}",
        "</script>"
    })
    List<Map<String, Object>> scanCandidates(@Param("profileid") BigInteger profileid,
                                             @Param("campaignid") BigInteger campaignid,
                                             @Param("adgroupid") BigInteger adgroupid,
                                             @Param("lookbackDays") int lookbackDays,
                                             @Param("minClicks") int minClicks,
                                             @Param("minConversions") int minConversions,
                                             @Param("limit") int limit);

    /** 查询某广告组下是否已存在同名同匹配类型的关键词（去重） */
    @Select("SELECT COUNT(*) FROM db_amazon_adv.t_amz_adv_keywords " +
            "WHERE profileid=#{profileid} AND adgroupid=#{adgroupid} " +
            "AND keywordText=#{keywordText} AND matchType=#{matchType}")
    int countExistingKeyword(@Param("profileid") BigInteger profileid,
                             @Param("adgroupid") BigInteger adgroupid,
                             @Param("keywordText") String keywordText,
                             @Param("matchType") String matchType);
}
