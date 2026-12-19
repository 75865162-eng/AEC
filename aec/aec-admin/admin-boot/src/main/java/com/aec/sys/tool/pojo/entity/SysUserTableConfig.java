package com.aec.sys.tool.pojo.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.annotations.ApiModel;
import lombok.Data;

import java.io.Serializable;
import java.math.BigInteger;
import java.util.Date;

/**
 * 账号级表格列配置：按 userid + table_key 保存一份列显隐、顺序和宽度 JSON。
 */
@Data
@TableName("t_sys_user_table_config")
@ApiModel(value = "SysUserTableConfig对象", description = "账号级表格列配置")
public class SysUserTableConfig implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private BigInteger userid;

    @TableField("table_key")
    private String tableKey;

    @TableField("config_json")
    private String configJson;

    private Date createtime;

    private Date updatetime;
}
