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
@Table(name="t_amz_adv_batch_task")
public class AdvBatchTask {

	@Column(name="id")
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Id
	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger id;

	@Column(name="task_name")
	private String taskName;

	@Column(name="profileid")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger profileid;

	@Column(name="marketplace")
	private String marketplace;

	@Column(name="campaign_type")
	private String campaignType;

	@Column(name="uploader")
	private String uploader;

	@Column(name="upload_time")
	private Date uploadTime;

	@Column(name="file_count")
	private Integer fileCount;

	@Column(name="sheet_count")
	private Integer sheetCount;

	@Column(name="total_rows")
	private Integer totalRows;

	@Column(name="valid_rows")
	private Integer validRows;

	@Column(name="error_rows")
	private Integer errorRows;

	@Column(name="success_rows")
	private Integer successRows;

	@Column(name="failed_rows")
	private Integer failedRows;

	@Column(name="verify_status")
	private String verifyStatus;

	@Column(name="task_status")
	private String taskStatus;

	@Column(name="confirmer")
	private String confirmer;

	@Column(name="confirm_time")
	private Date confirmTime;

	@Column(name="create_time")
	private Date createTime;

	@Column(name="update_time")
	private Date updateTime;

	public BigInteger getId(){ return id; }
	public void setId(BigInteger id){ this.id=id; }

	public String getTaskName(){ return taskName; }
	public void setTaskName(String taskName){ this.taskName=taskName; }

	public BigInteger getProfileid(){ return profileid; }
	public void setProfileid(BigInteger profileid){ this.profileid=profileid; }

	public String getMarketplace(){ return marketplace; }
	public void setMarketplace(String marketplace){ this.marketplace=marketplace; }

	public String getCampaignType(){ return campaignType; }
	public void setCampaignType(String campaignType){ this.campaignType=campaignType; }

	public String getUploader(){ return uploader; }
	public void setUploader(String uploader){ this.uploader=uploader; }

	public Date getUploadTime(){ return uploadTime; }
	public void setUploadTime(Date uploadTime){ this.uploadTime=uploadTime; }

	public Integer getFileCount(){ return fileCount; }
	public void setFileCount(Integer fileCount){ this.fileCount=fileCount; }

	public Integer getSheetCount(){ return sheetCount; }
	public void setSheetCount(Integer sheetCount){ this.sheetCount=sheetCount; }

	public Integer getTotalRows(){ return totalRows; }
	public void setTotalRows(Integer totalRows){ this.totalRows=totalRows; }

	public Integer getValidRows(){ return validRows; }
	public void setValidRows(Integer validRows){ this.validRows=validRows; }

	public Integer getErrorRows(){ return errorRows; }
	public void setErrorRows(Integer errorRows){ this.errorRows=errorRows; }

	public Integer getSuccessRows(){ return successRows; }
	public void setSuccessRows(Integer successRows){ this.successRows=successRows; }

	public Integer getFailedRows(){ return failedRows; }
	public void setFailedRows(Integer failedRows){ this.failedRows=failedRows; }

	public String getVerifyStatus(){ return verifyStatus; }
	public void setVerifyStatus(String verifyStatus){ this.verifyStatus=verifyStatus; }

	public String getTaskStatus(){ return taskStatus; }
	public void setTaskStatus(String taskStatus){ this.taskStatus=taskStatus; }

	public String getConfirmer(){ return confirmer; }
	public void setConfirmer(String confirmer){ this.confirmer=confirmer; }

	public Date getConfirmTime(){ return confirmTime; }
	public void setConfirmTime(Date confirmTime){ this.confirmTime=confirmTime; }

	public Date getCreateTime(){ return createTime; }
	public void setCreateTime(Date createTime){ this.createTime=createTime; }

	public Date getUpdateTime(){ return updateTime; }
	public void setUpdateTime(Date updateTime){ this.updateTime=updateTime; }

}