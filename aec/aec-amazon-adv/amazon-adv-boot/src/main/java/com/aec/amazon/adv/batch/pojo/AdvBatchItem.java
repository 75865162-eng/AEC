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
@Table(name="t_amz_adv_batch_item")
public class AdvBatchItem {

	@Column(name="id")
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Id
	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger id;

	@Column(name="task_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger taskId;

	@Column(name="file_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger fileId;

	@Column(name="sheet_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger sheetId;

	@Column(name="file_name")
	private String fileName;

	@Column(name="sheet_name")
	private String sheetName;

	@Column(name="row_no")
	private Integer rowNo;

	@Column(name="profileid")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger profileid;

	@Column(name="marketplace")
	private String marketplace;

	@Column(name="entity_type")
	private String entityType;

	@Column(name="campaign_id")
	private String campaignId;

	@Column(name="adgroup_id")
	private String adgroupId;

	@Column(name="keyword_id")
	private String keywordId;

	@Column(name="campaign_name")
	private String campaignName;

	@Column(name="adgroup_name")
	private String adgroupName;

	@Column(name="keyword_text")
	private String keywordText;

	@Column(name="match_type")
	private String matchType;

	@Column(name="target_id")
	private String targetId;

	@Column(name="operation")
	private String operation;

	@Column(name="state_before")
	private String stateBefore;

	@Column(name="state_target")
	private String stateTarget;

	@Column(name="bid_before")
	private BigDecimal bidBefore;

	@Column(name="bid_target")
	private BigDecimal bidTarget;

	@Column(name="budget_before")
	private BigDecimal budgetBefore;

	@Column(name="budget_target")
	private BigDecimal budgetTarget;

	@Column(name="defaultbid_before")
	private BigDecimal defaultbidBefore;

	@Column(name="defaultbid_target")
	private BigDecimal defaultbidTarget;

	@Column(name="target_fields")
	private String targetFields;

	@Column(name="target_field")
	private String targetField;

	@Column(name="target_value")
	private String targetValue;

	@Column(name="match_status")
	private String matchStatus;

	@Column(name="valid_status")
	private String validStatus;

	@Column(name="selected")
	private Integer selected;

	@Column(name="exec_status")
	private String execStatus;

	@Column(name="exec_msg")
	private String execMsg;

	@Column(name="verify_status")
	private String verifyStatus;

	@Column(name="create_time")
	private Date createTime;

	public BigInteger getId(){ return id; }
	public void setId(BigInteger id){ this.id=id; }

	public BigInteger getTaskId(){ return taskId; }
	public void setTaskId(BigInteger taskId){ this.taskId=taskId; }

	public BigInteger getFileId(){ return fileId; }
	public void setFileId(BigInteger fileId){ this.fileId=fileId; }

	public BigInteger getSheetId(){ return sheetId; }
	public void setSheetId(BigInteger sheetId){ this.sheetId=sheetId; }

	public String getFileName(){ return fileName; }
	public void setFileName(String fileName){ this.fileName=fileName; }

	public String getSheetName(){ return sheetName; }
	public void setSheetName(String sheetName){ this.sheetName=sheetName; }

	public Integer getRowNo(){ return rowNo; }
	public void setRowNo(Integer rowNo){ this.rowNo=rowNo; }

	public BigInteger getProfileid(){ return profileid; }
	public void setProfileid(BigInteger profileid){ this.profileid=profileid; }

	public String getMarketplace(){ return marketplace; }
	public void setMarketplace(String marketplace){ this.marketplace=marketplace; }

	public String getEntityType(){ return entityType; }
	public void setEntityType(String entityType){ this.entityType=entityType; }

	public String getCampaignId(){ return campaignId; }
	public void setCampaignId(String campaignId){ this.campaignId=campaignId; }

	public String getAdgroupId(){ return adgroupId; }
	public void setAdgroupId(String adgroupId){ this.adgroupId=adgroupId; }

	public String getKeywordId(){ return keywordId; }
	public void setKeywordId(String keywordId){ this.keywordId=keywordId; }

	public String getCampaignName(){ return campaignName; }
	public void setCampaignName(String campaignName){ this.campaignName=campaignName; }

	public String getAdgroupName(){ return adgroupName; }
	public void setAdgroupName(String adgroupName){ this.adgroupName=adgroupName; }

	public String getKeywordText(){ return keywordText; }
	public void setKeywordText(String keywordText){ this.keywordText=keywordText; }

	public String getMatchType(){ return matchType; }
	public void setMatchType(String matchType){ this.matchType=matchType; }

	public String getTargetId(){ return targetId; }
	public void setTargetId(String targetId){ this.targetId=targetId; }

	public String getOperation(){ return operation; }
	public void setOperation(String operation){ this.operation=operation; }

	public String getStateBefore(){ return stateBefore; }
	public void setStateBefore(String stateBefore){ this.stateBefore=stateBefore; }

	public String getStateTarget(){ return stateTarget; }
	public void setStateTarget(String stateTarget){ this.stateTarget=stateTarget; }

	public BigDecimal getBidBefore(){ return bidBefore; }
	public void setBidBefore(BigDecimal bidBefore){ this.bidBefore=bidBefore; }

	public BigDecimal getBidTarget(){ return bidTarget; }
	public void setBidTarget(BigDecimal bidTarget){ this.bidTarget=bidTarget; }

	public BigDecimal getBudgetBefore(){ return budgetBefore; }
	public void setBudgetBefore(BigDecimal budgetBefore){ this.budgetBefore=budgetBefore; }

	public BigDecimal getBudgetTarget(){ return budgetTarget; }
	public void setBudgetTarget(BigDecimal budgetTarget){ this.budgetTarget=budgetTarget; }

	public BigDecimal getDefaultbidBefore(){ return defaultbidBefore; }
	public void setDefaultbidBefore(BigDecimal defaultbidBefore){ this.defaultbidBefore=defaultbidBefore; }

	public BigDecimal getDefaultbidTarget(){ return defaultbidTarget; }
	public void setDefaultbidTarget(BigDecimal defaultbidTarget){ this.defaultbidTarget=defaultbidTarget; }

	public String getTargetFields(){ return targetFields; }
	public void setTargetFields(String targetFields){ this.targetFields=targetFields; }

	public String getTargetField(){ return targetField; }
	public void setTargetField(String targetField){ this.targetField=targetField; }

	public String getTargetValue(){ return targetValue; }
	public void setTargetValue(String targetValue){ this.targetValue=targetValue; }

	public String getMatchStatus(){ return matchStatus; }
	public void setMatchStatus(String matchStatus){ this.matchStatus=matchStatus; }

	public String getValidStatus(){ return validStatus; }
	public void setValidStatus(String validStatus){ this.validStatus=validStatus; }

	public Integer getSelected(){ return selected; }
	public void setSelected(Integer selected){ this.selected=selected; }

	public String getExecStatus(){ return execStatus; }
	public void setExecStatus(String execStatus){ this.execStatus=execStatus; }

	public String getExecMsg(){ return execMsg; }
	public void setExecMsg(String execMsg){ this.execMsg=execMsg; }

	public String getVerifyStatus(){ return verifyStatus; }
	public void setVerifyStatus(String verifyStatus){ this.verifyStatus=verifyStatus; }

	public Date getCreateTime(){ return createTime; }
	public void setCreateTime(Date createTime){ this.createTime=createTime; }

}