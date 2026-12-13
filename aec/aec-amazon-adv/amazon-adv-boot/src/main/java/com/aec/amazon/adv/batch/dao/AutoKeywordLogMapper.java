package com.aec.amazon.adv.batch.dao;

import java.math.BigInteger;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.aec.amazon.adv.batch.pojo.AutoKeywordLog;
import com.aec.amazon.base.BaseMapper;

@Mapper
public interface AutoKeywordLogMapper extends BaseMapper<AutoKeywordLog> {

    @Select("SELECT COUNT(*) FROM t_amz_adv_auto_keyword_log " +
            "WHERE profileid=#{profileid} AND adgroupid=#{adgroupid} AND queryid=#{queryid} " +
            "AND action='ADDED'")
    int countAdded(@Param("profileid") BigInteger profileid,
                   @Param("adgroupid") BigInteger adgroupid,
                   @Param("queryid") BigInteger queryid);

    @Select({"<script>",
        "SELECT * FROM t_amz_adv_auto_keyword_log WHERE 1=1",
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
