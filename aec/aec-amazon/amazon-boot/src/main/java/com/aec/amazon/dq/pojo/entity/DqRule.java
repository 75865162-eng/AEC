package com.aec.amazon.dq.pojo.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 数据质量检测规则（版本化，对应 db_amazon.t_dq_rule）。
 */
@Data
@TableName("t_dq_rule")
public class DqRule {
    private Long id;
    private String ruleCode;
    private String ruleVersion;
    private String ruleName;
    private String domainCode;
    private String issueType;
    private String severity;
    private String checkSql;
    private String countSql;
    private String evidenceSql;
    private String repairRoute;
    private Integer enabled;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
}
