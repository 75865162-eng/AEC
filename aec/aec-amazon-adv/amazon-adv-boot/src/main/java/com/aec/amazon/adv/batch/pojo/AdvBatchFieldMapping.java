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
@Table(name="t_amz_adv_batch_field_mapping")
public class AdvBatchFieldMapping {

	@Column(name="id")
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Id
	@JsonSerialize(using = JsonBigIntergeSerializer.class)
	private BigInteger id;

	@Column(name="map_name")
	private String mapName;

	@Column(name="owner")
	private String owner;

	@Column(name="header_map")
	private String headerMap;

	@Column(name="use_count")
	private Integer useCount;

	@Column(name="create_time")
	private Date createTime;

	@Column(name="update_time")
	private Date updateTime;

	public BigInteger getId(){ return id; }
	public void setId(BigInteger id){ this.id=id; }

	public String getMapName(){ return mapName; }
	public void setMapName(String mapName){ this.mapName=mapName; }

	public String getOwner(){ return owner; }
	public void setOwner(String owner){ this.owner=owner; }

	public String getHeaderMap(){ return headerMap; }
	public void setHeaderMap(String headerMap){ this.headerMap=headerMap; }

	public Integer getUseCount(){ return useCount; }
	public void setUseCount(Integer useCount){ this.useCount=useCount; }

	public Date getCreateTime(){ return createTime; }
	public void setCreateTime(Date createTime){ this.createTime=createTime; }

	public Date getUpdateTime(){ return updateTime; }
	public void setUpdateTime(Date updateTime){ this.updateTime=updateTime; }

}