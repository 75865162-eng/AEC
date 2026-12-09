package com.aec.amazon.adv.batch.pojo;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Date;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Table;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.aec.amazon.adv.common.pojo.JsonBigIntergeSerializer;

@Entity
@Table(name="t_amz_adv_batch_audit_log")
public class AdvBatchAuditLog {

	@Column(name="id")
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Id
	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger id;

	@Column(name="task_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger taskId;

	@Column(name="action")
	private String action;

	@Column(name="operator")
	private String operator;

	@Column(name="detail")
	private String detail;

	@Column(name="ip")
	private String ip;

	@Column(name="create_time")
	private Date createTime;

	public BigInteger getId(){ return id; }
	public void setId(BigInteger id){ this.id=id; }

	public BigInteger getTaskId(){ return taskId; }
	public void setTaskId(BigInteger taskId){ this.taskId=taskId; }

	public String getAction(){ return action; }
	public void setAction(String action){ this.action=action; }

	public String getOperator(){ return operator; }
	public void setOperator(String operator){ this.operator=operator; }

	public String getDetail(){ return detail; }
	public void setDetail(String detail){ this.detail=detail; }

	public String getIp(){ return ip; }
	public void setIp(String ip){ this.ip=ip; }

	public Date getCreateTime(){ return createTime; }
	public void setCreateTime(Date createTime){ this.createTime=createTime; }

}