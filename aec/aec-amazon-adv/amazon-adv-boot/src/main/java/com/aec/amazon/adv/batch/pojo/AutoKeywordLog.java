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

/** 自动加词执行日志；uk(profileid,adgroupid,queryid) 兼顾去重 */
@Data
@Entity
@Table(name = "t_amz_adv_auto_keyword_log")
public class AutoKeywordLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "rule_id")
    private Long ruleId;

    @Column(name = "profileid")
    @JsonSerialize(using = JsonBigIntergeSerializer.class)
    private BigInteger profileid;

    @Column(name = "queryid")
    @JsonSerialize(using = JsonBigIntergeSerializer.class)
    private BigInteger queryid;

    @Column(name = "query_text")
    private String queryText;

    @Column(name = "campaignid")
    @JsonSerialize(using = JsonBigIntergeSerializer.class)
    private BigInteger campaignid;

    @Column(name = "adgroupid")
    @JsonSerialize(using = JsonBigIntergeSerializer.class)
    private BigInteger adgroupid;

    @Column(name = "keyword_text")
    private String keywordText;

    @Column(name = "match_type")
    private String matchType;

    @Column(name = "bid")
    private BigDecimal bid;

    @Column(name = "clicks")
    private Integer clicks;

    @Column(name = "cost")
    private BigDecimal cost;

    @Column(name = "sales")
    private BigDecimal sales;

    @Column(name = "conversions")
    private Integer conversions;

    @Column(name = "acos")
    private BigDecimal acos;

    @Column(name = "action")
    private String action;

    @Column(name = "reason")
    private String reason;

    @Column(name = "keyword_id")
    @JsonSerialize(using = JsonBigIntergeSerializer.class)
    private BigInteger keywordId;

    @Column(name = "exec_time")
    private Date execTime;
}
