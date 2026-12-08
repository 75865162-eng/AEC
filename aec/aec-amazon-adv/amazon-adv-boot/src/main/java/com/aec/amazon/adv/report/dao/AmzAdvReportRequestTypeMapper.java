package com.aec.amazon.adv.report.dao;

import org.apache.ibatis.annotations.Mapper;

import com.aec.amazon.adv.report.pojo.AmzAdvReportRequestType;
import com.aec.amazon.base.BaseMapper;

@Mapper
public interface AmzAdvReportRequestTypeMapper extends BaseMapper<AmzAdvReportRequestType>{

     /**
      * 查询所有启用的报告类型（disabled=0）。
      * 用显式 XML SQL 替代 tk.mybatis selectByExample，规避 Boot3 下
      * ExampleProvider 无参构造异常（NoSuchMethodException: ExampleProvider.<init>()）。
      */
     java.util.List<AmzAdvReportRequestType> selectEnabledTypes();

     /**
      * 按报告类型查询启用的记录（disabled=0 且 reporttype 匹配），同样替代 selectByExample。
      */
     java.util.List<AmzAdvReportRequestType> selectEnabledTypesByReportType(@org.apache.ibatis.annotations.Param("reporttype") String reporttype);
}