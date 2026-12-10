package com.aec.amazon.report.pojo.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableField;
import java.io.Serializable;
import java.util.Date;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 数据自愈规则
 */
@Data
@EqualsAndHashCode(callSuper = false)
@TableName("t_sys_data_heal_rule")
@ApiModel(value="DataHealRule对象", description="数据自愈规则表")
public class DataHealRule implements Serializable {

    private static final long serialVersionUID=1L;

    private Long id;
    private String ruleCode;
    private String ruleName;
    private String sourceType;
    private String checkSql;
    private String healEndpoint;
    private String healMethod;
    private String healParamTpl;
    private Integer delayDays;
    private Integer lookbackDays;
    private Integer maxRunsPerDay;
    private Integer enabled;
    private Date lastRun;
    private String lastHealDates;
    private String remark;
}
