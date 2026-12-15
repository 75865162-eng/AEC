package com.aec.amazon.adv.batch.pojo;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Date;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.aec.amazon.adv.common.pojo.JsonBigIntergeSerializer;

import lombok.Data;

/**
 * 自动加词规则（搜索词转精准加投）。全自动定时执行。
 * 表建在主库 db_admin，与批量中心同库。
 */
@Data
@Entity
@Table(name = "t_amz_adv_auto_keyword_rule")
public class AutoKeywordRule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "profileid")
    @JsonSerialize(using = JsonBigIntergeSerializer.class)
    private BigInteger profileid;

    @Column(name = "companyid")
    private String companyid;

    @Column(name = "rule_name")
    private String ruleName;

    @Column(name = "campaignid")
    @JsonSerialize(using = JsonBigIntergeSerializer.class)
    private BigInteger campaignid;

    @Column(name = "adgroupid")
    @JsonSerialize(using = JsonBigIntergeSerializer.class)
    private BigInteger adgroupid;

    @Column(name = "min_clicks")
    private Integer minClicks;

    @Column(name = "min_conversions")
    private Integer minConversions;

    @Column(name = "max_acos")
    private BigDecimal maxAcos;

    @Column(name = "lookback_days")
    private Integer lookbackDays;

    @Column(name = "default_bid")
    private BigDecimal defaultBid;

    @Column(name = "max_add_per_run")
    private Integer maxAddPerRun;

    @Column(name = "cron")
    private String cron;

    /** 条件组 DSL（JSON）。为 NULL 时后端回退旧扁平阈值逻辑（兼容旧规则） */
    @Column(name = "condition_groups", columnDefinition = "TEXT")
    private String conditionGroups;

    /** 执行方式：AUTO=系统自动 / MANUAL=人工确认后 */
    @Column(name = "exec_mode")
    private String execMode;

    /** 失败告警开关：OFF / ON_FAILURE */
    @Column(name = "fail_action")
    private String failAction;

    @Column(name = "rule_state")
    private String ruleState;

    @Column(name = "last_run_time")
    private Date lastRunTime;

    @Column(name = "created_date")
    private Date createdDate;

    @Column(name = "updated_date")
    private Date updatedDate;
}
