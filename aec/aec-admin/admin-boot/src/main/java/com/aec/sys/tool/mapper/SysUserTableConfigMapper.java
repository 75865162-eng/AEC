package com.aec.sys.tool.mapper;

import java.math.BigInteger;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aec.sys.tool.pojo.entity.SysUserTableConfig;

@Mapper
public interface SysUserTableConfigMapper extends BaseMapper<SysUserTableConfig> {

    @Select("SELECT config_json FROM t_sys_user_table_config "
            + "WHERE userid = #{userid} AND table_key = #{tableKey} LIMIT 1")
    String selectConfigJson(@Param("userid") BigInteger userid,
                            @Param("tableKey") String tableKey);

    @Insert("INSERT INTO t_sys_user_table_config (userid, table_key, config_json) "
            + "VALUES (#{userid}, #{tableKey}, #{configJson}) "
            + "ON DUPLICATE KEY UPDATE config_json = #{configJson}, updatetime = CURRENT_TIMESTAMP")
    int upsertConfig(@Param("userid") BigInteger userid,
                     @Param("tableKey") String tableKey,
                     @Param("configJson") String configJson);
}
