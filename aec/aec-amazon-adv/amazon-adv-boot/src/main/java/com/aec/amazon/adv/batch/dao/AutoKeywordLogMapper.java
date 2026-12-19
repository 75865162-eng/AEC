package com.aec.amazon.adv.batch.dao;

import java.math.BigInteger;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.aec.amazon.adv.batch.pojo.AutoKeywordLog;
import com.aec.amazon.base.BaseMapper;

@Mapper
public interface AutoKeywordLogMapper extends BaseMapper<AutoKeywordLog> {

    /** 已处理过的词：成功添加或已确认广告组内已存在（SKIP_DUP）都不再重复作为候选 */
    @Select("SELECT COUNT(*) FROM t_amz_adv_auto_keyword_log " +
            "WHERE profileid=#{profileid} AND adgroupid=#{adgroupid} AND queryid=#{queryid} " +
            "AND match_type=#{matchType} AND action IN ('ADDED','SKIP_DUP')")
    int countAdded(@Param("profileid") BigInteger profileid,
                   @Param("adgroupid") BigInteger adgroupid,
                   @Param("queryid") BigInteger queryid,
                   @Param("matchType") String matchType);

    /** 幂等审计写入：唯一键已存在时不报错，由 updateAudit 更新为最终动作 */
    @Insert("INSERT IGNORE INTO t_amz_adv_auto_keyword_log " +
            "(rule_id,profileid,queryid,query_text,campaignid,adgroupid,keyword_text,match_type,bid," +
            "clicks,cost,sales,conversions,acos,action,reason,keyword_id,exec_time) " +
            "VALUES (#{ruleId},#{profileid},#{queryid},#{queryText},#{campaignid},#{adgroupid},#{keywordText}," +
            "#{matchType},#{bid},#{clicks},#{cost},#{sales},#{conversions},#{acos},#{action},#{reason},#{keywordId},#{execTime})")
    int insertIgnore(AutoKeywordLog log);

    @Update("UPDATE t_amz_adv_auto_keyword_log SET action=#{action}, reason=#{reason}, exec_time=#{execTime}, " +
            "rule_id=#{ruleId}, bid=#{bid}, clicks=#{clicks}, conversions=#{conversions}, " +
            "cost=#{cost}, sales=#{sales}, acos=#{acos}, query_text=#{queryText}, keyword_text=#{keywordText}, " +
            "match_type=#{matchType}, keyword_id=IFNULL(#{keywordId}, keyword_id) " +
            "WHERE profileid=#{profileid} AND adgroupid=#{adgroupid} AND queryid=#{queryid} AND match_type=#{matchType}")
    int updateAudit(AutoKeywordLog log);

    @Select({"<script>",
        "SELECT l.id AS id, l.rule_id AS ruleId, l.profileid AS profileid, l.queryid AS queryid, " +
        "l.query_text AS queryText, l.campaignid AS campaignid, l.adgroupid AS adgroupid, " +
        "l.keyword_text AS keywordText, l.match_type AS matchType, l.bid, l.clicks, l.cost, l.sales, " +
        "l.conversions, l.acos, l.action, l.reason, l.keyword_id AS keywordId, l.exec_time AS execTime, " +
        "c.name AS campaignName, g.name AS adgroupName ",
        "FROM t_amz_adv_auto_keyword_log l ",
        "LEFT JOIN db_amazon_adv.t_amz_adv_campaigns c ON c.campaignId = l.campaignid AND c.profileid = l.profileid ",
        "LEFT JOIN db_amazon_adv.t_amz_adv_adgroups g ON g.adGroupId = l.adgroupid " +
        "AND g.campaignId = l.campaignid AND g.profileid = l.profileid ",
        "WHERE 1=1",
        "<if test='ruleId != null'> AND l.rule_id=#{ruleId} </if>",
        "<if test='profileid != null'> AND l.profileid=#{profileid} </if>",
        "<if test='action != null and action != \"\"'> AND l.action=#{action} </if>",
        "<if test='fromTime != null'> AND l.exec_time &gt;= #{fromTime} </if>",
        "ORDER BY l.exec_time DESC LIMIT #{limit}",
        "</script>"})
    List<Map<String, Object>> queryLogs(@Param("ruleId") Long ruleId,
                                        @Param("profileid") BigInteger profileid,
                                        @Param("action") String action,
                                        @Param("fromTime") Date fromTime,
                                        @Param("limit") int limit);
}
