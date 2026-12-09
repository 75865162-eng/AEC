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
import jakarta.persistence.Transient;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.aec.amazon.adv.common.pojo.JsonBigIntergeSerializer;

@Entity
@Table(name="t_amz_adv_batch_file")
public class AdvBatchFile {

	@Column(name="id")
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Id
	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger id;

	@Column(name="task_id")

	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger taskId;

	@Column(name="file_name")
	private String fileName;

	@Column(name="source")
	private String source;

	@Column(name="archive_name")
	private String archiveName;

	@Column(name="store_path")
	private String storePath;

	@Column(name="file_size")
	private Long fileSize;

	@Column(name="file_type")
	private String fileType;

	@Column(name="create_time")
	private Date createTime;

	/** 文件字节，仅本次请求内存传递，不落库 */
	@Transient
	@com.fasterxml.jackson.annotation.JsonIgnore
	private byte[] content;

	public byte[] getContent(){ return content; }
	public void setContent(byte[] content){ this.content=content; }

	public BigInteger getId(){ return id; }
	public void setId(BigInteger id){ this.id=id; }

	public BigInteger getTaskId(){ return taskId; }
	public void setTaskId(BigInteger taskId){ this.taskId=taskId; }

	public String getFileName(){ return fileName; }
	public void setFileName(String fileName){ this.fileName=fileName; }

	public String getSource(){ return source; }
	public void setSource(String source){ this.source=source; }

	public String getArchiveName(){ return archiveName; }
	public void setArchiveName(String archiveName){ this.archiveName=archiveName; }

	public String getStorePath(){ return storePath; }
	public void setStorePath(String storePath){ this.storePath=storePath; }

	public Long getFileSize(){ return fileSize; }
	public void setFileSize(Long fileSize){ this.fileSize=fileSize; }

	public String getFileType(){ return fileType; }
	public void setFileType(String fileType){ this.fileType=fileType; }

	public Date getCreateTime(){ return createTime; }
	public void setCreateTime(Date createTime){ this.createTime=createTime; }

}