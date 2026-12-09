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
@Table(name="t_amz_adv_batch_execution")
public class AdvBatchExecution {

	@Column(name="id")
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Id
	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger id;

	@Column(name="task_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger taskId;

	@Column(name="batch_no")
	private String batchNo;

	@Column(name="executor")
	private String executor;

	@Column(name="exec_time")
	private Date execTime;

	@Column(name="auth_checked")
	private Integer authChecked;

	@Column(name="total")
	private Integer total;

	@Column(name="success")
	private Integer success;

	@Column(name="failed")
	private Integer failed;

	@Column(name="exec_status")
	private String execStatus;

	@Column(name="create_time")
	private Date createTime;

	public BigInteger getId(){ return id; }
	public void setId(BigInteger id){ this.id=id; }

	public BigInteger getTaskId(){ return taskId; }
	public void setTaskId(BigInteger taskId){ this.taskId=taskId; }

	public String getBatchNo(){ return batchNo; }
	public void setBatchNo(String batchNo){ this.batchNo=batchNo; }

	public String getExecutor(){ return executor; }
	public void setExecutor(String executor){ this.executor=executor; }

	public Date getExecTime(){ return execTime; }
	public void setExecTime(Date execTime){ this.execTime=execTime; }

	public Integer getAuthChecked(){ return authChecked; }
	public void setAuthChecked(Integer authChecked){ this.authChecked=authChecked; }

	public Integer getTotal(){ return total; }
	public void setTotal(Integer total){ this.total=total; }

	public Integer getSuccess(){ return success; }
	public void setSuccess(Integer success){ this.success=success; }

	public Integer getFailed(){ return failed; }
	public void setFailed(Integer failed){ this.failed=failed; }

	public String getExecStatus(){ return execStatus; }
	public void setExecStatus(String execStatus){ this.execStatus=execStatus; }

	public Date getCreateTime(){ return createTime; }
	public void setCreateTime(Date createTime){ this.createTime=createTime; }

}