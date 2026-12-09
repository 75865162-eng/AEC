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
@Table(name="t_amz_adv_batch_execution_detail")
public class AdvBatchExecutionDetail {

	@Column(name="id")
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Id
	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger id;

	@Column(name="exec_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger execId;

	@Column(name="task_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger taskId;

	@Column(name="item_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger itemId;

	@Column(name="request_json")
	private String requestJson;

	@Column(name="response_json")
	private String responseJson;

	@Column(name="exec_status")
	private String execStatus;

	@Column(name="error_msg")
	private String errorMsg;

	@Column(name="retry_count")
	private Integer retryCount;

	@Column(name="create_time")
	private Date createTime;

	public BigInteger getId(){ return id; }
	public void setId(BigInteger id){ this.id=id; }

	public BigInteger getExecId(){ return execId; }
	public void setExecId(BigInteger execId){ this.execId=execId; }

	public BigInteger getTaskId(){ return taskId; }
	public void setTaskId(BigInteger taskId){ this.taskId=taskId; }

	public BigInteger getItemId(){ return itemId; }
	public void setItemId(BigInteger itemId){ this.itemId=itemId; }

	public String getRequestJson(){ return requestJson; }
	public void setRequestJson(String requestJson){ this.requestJson=requestJson; }

	public String getResponseJson(){ return responseJson; }
	public void setResponseJson(String responseJson){ this.responseJson=responseJson; }

	public String getExecStatus(){ return execStatus; }
	public void setExecStatus(String execStatus){ this.execStatus=execStatus; }

	public String getErrorMsg(){ return errorMsg; }
	public void setErrorMsg(String errorMsg){ this.errorMsg=errorMsg; }

	public Integer getRetryCount(){ return retryCount; }
	public void setRetryCount(Integer retryCount){ this.retryCount=retryCount; }

	public Date getCreateTime(){ return createTime; }
	public void setCreateTime(Date createTime){ this.createTime=createTime; }

}