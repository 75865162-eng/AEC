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
@Table(name="t_amz_adv_batch_sheet")
public class AdvBatchSheet {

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

	@Column(name="sheet_name")
	private String sheetName;

	@Column(name="row_count")
	private Integer rowCount;

	@Column(name="header_map")
	private String headerMap;

	@Column(name="create_time")
	private Date createTime;

	public BigInteger getId(){ return id; }
	public void setId(BigInteger id){ this.id=id; }

	public BigInteger getTaskId(){ return taskId; }
	public void setTaskId(BigInteger taskId){ this.taskId=taskId; }

	public BigInteger getFileId(){ return fileId; }
	public void setFileId(BigInteger fileId){ this.fileId=fileId; }

	public String getSheetName(){ return sheetName; }
	public void setSheetName(String sheetName){ this.sheetName=sheetName; }

	public Integer getRowCount(){ return rowCount; }
	public void setRowCount(Integer rowCount){ this.rowCount=rowCount; }

	public String getHeaderMap(){ return headerMap; }
	public void setHeaderMap(String headerMap){ this.headerMap=headerMap; }

	public Date getCreateTime(){ return createTime; }
	public void setCreateTime(Date createTime){ this.createTime=createTime; }

}