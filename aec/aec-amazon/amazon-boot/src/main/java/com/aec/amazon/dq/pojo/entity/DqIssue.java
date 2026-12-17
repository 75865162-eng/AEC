package com.aec.amazon.dq.pojo.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 数据质量问题主表（对应 db_amazon.t_dq_issue）。
 * 金额/数量字段按字符串语义处理，缺失保持 null，不补零。
 */
@Data
@TableName("t_dq_issue")
public class DqIssue {
    @TableId
    private Long id;
    private String issueKey;
    private String ruleCode;
    private String ruleVersion;
    private String tenantId;
    private String sellerAccountId;
    private String marketplace;
    private String domainCode;
    private String objectType;
    private String objectId;
    private String asin; // 商品域问题的 ASIN，便于按 ASIN 定位；源表无 ASIN 时为 null
    private String fieldCode;
    private String issueType;
    private String severity;
    private String issueStatus;
    private String issueTitle;
    private String issueDescription;
    private String currentValue;
    private String expectedValue;
    private Integer affectedCount;
    private String affectedAmount;
    private String currency;
    private Date firstDetectedAt;
    private Date lastDetectedAt;
    private Long lastSeenRunId; // 最近一次命中的扫描 run id（本轮未命中则由结算自动闭环）
    private Date lastVerifiedAt;
    private Date resolvedAt;
    private String resolvedBy;
    private String closeReason;
    private Integer recurrenceCount;
    private String assignedUserId;
    private String repairRoute;
    private Date createdAt;
    private Date updatedAt;

    @TableField(exist = false)
    private String siteLabel; // 展示用：国家-店铺名（formatSiteLabel 计算）
}
