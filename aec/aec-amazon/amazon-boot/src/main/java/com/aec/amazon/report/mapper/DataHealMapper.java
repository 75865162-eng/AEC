package com.aec.amazon.report.mapper;

import com.aec.amazon.report.pojo.entity.DataHealRule;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 数据自愈巡检 Mapper
 */
@Mapper
public interface DataHealMapper extends BaseMapper<DataHealRule> {

    /** 执行规则表中的动态判定SQL（规则表仅管理员可写，防注入由写入权限约束） */
    @Select("${checkSql}")
    List<Map<String, Object>> runCheck(@Param("checkSql") String checkSql);

    /** 写审计日志 */
    @Insert("INSERT INTO db_amazon.t_sys_data_heal_log (rule_code,byday,action,detail,optime) "
          + "VALUES (#{ruleCode},#{byday},#{action},#{detail},#{optime})")
    int insertLog(@Param("ruleCode") String ruleCode, @Param("byday") String byday,
                  @Param("action") String action, @Param("detail") String detail, @Param("optime") Date optime);

    /** 统计当日该规则 HEAL 次数（限流） */
    @Select("SELECT COUNT(*) FROM db_amazon.t_sys_data_heal_log "
          + "WHERE rule_code=#{ruleCode} AND action='HEAL' AND optime>=#{today}")
    int countTodayHeals(@Param("ruleCode") String ruleCode, @Param("today") Date today);
}
