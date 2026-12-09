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
@Table(name="t_amz_adv_batch_item_error")
public class AdvBatchItemError {

	@Column(name="id")
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Id
	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger id;

	@Column(name="task_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger taskId;

	@Column(name="item_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger itemId;

	@Column(name="error_type")
	private String errorType;

	@Column(name="error_msg")
	private String errorMsg;

	@Column(name="create_time")
	private Date createTime;

	public BigInteger getId(){ return id; }
	public void setId(BigInteger id){ this.id=id; }

	public BigInteger getTaskId(){ return taskId; }
	public void setTaskId(BigInteger taskId){ this.taskId=taskId; }

	public BigInteger getItemId(){ return itemId; }
	public void setItemId(BigInteger itemId){ this.itemId=itemId; }

	public String getErrorType(){ return errorType; }
	public void setErrorType(String errorType){ this.errorType=errorType; }

	public String getErrorMsg(){ return errorMsg; }
	public void setErrorMsg(String errorMsg){ this.errorMsg=errorMsg; }

	public Date getCreateTime(){ return createTime; }
	public void setCreateTime(Date createTime){ this.createTime=createTime; }

}