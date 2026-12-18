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

    @Select("SELECT COUNT(*) FROM t_amz_adv_auto_keyword_log " +
            "WHERE profileid=#{profileid} AND adgroupid=#{adgroupid} AND queryid=#{queryid} " +
            "AND match_type=#{matchType} AND action='ADDED'")
    int countAdded(@Param("profileid") BigInteger profileid,
                   @Param("adgroupid") BigInteger adgroupid,
                   @Param("queryid") BigInteger queryid,
                   @Param("matchType") String matchType);

    /** 幂等审计写入：唯一键已存在时不报错，由 updateAudit 更新为最终动作 */
    @Insert("INSERT IGNORE INTO t_amz_adv_auto_keyword_log " +
            "(rule_id,profileid,queryid,query_text,campaignid,adgroupid,keyword_text,match_type,bid," +
            "clicks,cost,sales,conversions,acos,action,reason,exec_time) " +
            "VALUES (#{ruleId},#{profileid},#{queryid},#{queryText},#{campaignid},#{adgroupid},#{keywordText}," +
            "#{matchType},#{bid},#{clicks},#{cost},#{sales},#{conversions},#{acos},#{action},#{reason},#{execTime})")
    int insertIgnore(AutoKeywordLog log);

    @Update("UPDATE t_amz_adv_auto_keyword_log SET action=#{action}, reason=#{reason}, exec_time=#{execTime}, " +
            "rule_id=#{ruleId}, bid=#{bid}, clicks=#{clicks}, conversions=#{conversions}, " +
            "cost=#{cost}, sales=#{sales}, acos=#{acos}, query_text=#{queryText}, keyword_text=#{keywordText}, " +
            "match_type=#{matchType} " +
            "WHERE profileid=#{profileid} AND adgroupid=#{adgroupid} AND queryid=#{queryid} AND match_type=#{matchType}")
    int updateAudit(AutoKeywordLog log);

    @Select({"<script>",
        "SELECT id, rule_id AS ruleId, profileid AS profileid, queryid AS queryid, " +
        "query_text AS queryText, campaignid AS campaignid, adgroupid AS adgroupid, " +
        "keyword_text AS keywordText, match_type AS matchType, bid, clicks, cost, sales, conversions, acos, " +
        "action, reason, exec_time AS execTime ",
        "FROM t_amz_adv_auto_keyword_log WHERE 1=1",
        "<if test='ruleId != null'> AND rule_id=#{ruleId} </if>",
        "<if test='profileid != null'> AND profileid=#{profileid} </if>",
        "<if test='action != null and action != \"\"'> AND action=#{action} </if>",
        "<if test='fromTime != null'> AND exec_time &gt;= #{fromTime} </if>",
        "ORDER BY exec_time DESC LIMIT #{limit}",
        "</script>"})
    List<Map<String, Object>> queryLogs(@Param("ruleId") Long ruleId,
                                        @Param("profileid") BigInteger profileid,
                                        @Param("action") String action,
                                        @Param("fromTime") Date fromTime,
                                        @Param("limit") int limit);
}
