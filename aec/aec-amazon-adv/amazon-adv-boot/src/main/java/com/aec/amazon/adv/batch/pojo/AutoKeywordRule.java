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

    /** 加词匹配方式：EXACT=精准匹配 / PHRASE=词组匹配 / BROAD=广泛匹配 */
    @Column(name = "match_type")
    private String matchType;

    @Column(name = "default_bid")
    private BigDecimal defaultBid;

    /** 竞价方式：FIXED=页面固定竞价 / ADGROUP_DEFAULT=用各广告组默认竞价 */
    @Column(name = "bid_mode")
    private String bidMode;

    /** 大白话定时：DAYS_TIMES=每隔 N 天执行 M 次 / INTERVAL_HOURS=每隔 N 小时执行一次 */
    @Column(name = "schedule_type")
    private String scheduleType;

    @Column(name = "interval_hours")
    private Integer intervalHours;

    @Column(name = "every_days")
    private Integer everyDays;

    @Column(name = "times_per_day")
    private Integer timesPerDay;

    /** 每天执行时间点 HH:mm（配合 times_per_day 推算当天各时刻） */
    @Column(name = "start_time")
    private String startTime;

    @Column(name = "max_add_per_run")
    private Integer maxAddPerRun;

    @Column(name = "cron")
    private String cron;

    /** 条件组 DSL（JSON）：执行筛选的唯一条件来源 */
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
