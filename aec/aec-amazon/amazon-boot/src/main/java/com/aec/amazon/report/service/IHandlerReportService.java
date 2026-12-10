package com.aec.amazon.report.service;

import java.io.BufferedReader;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

import com.amazon.spapi.model.reports.GetReportsResponse;
import com.aec.amazon.auth.pojo.entity.AmazonAuthority;

public interface IHandlerReportService {
	public void refreshProcessReportList(String reporttype) ;
	public int  hasNeedTreatOrderReportList(String sellerid);
	public int  hasNeedTreatPageViewReportList(String sellerid) ;
	public void refreshProcessReportById(String id);
	public void refreshGetReportList(String reporttype);
	public void refreshSingleGetReportList(String reporttype);
	public void requestAuthReport(String authfeild,String id,String reportType,Boolean ignore) ;
	public void requestReport(List<AmazonAuthority> amazonAuthorityList, String reportType, Date start, Date end,Boolean ignore) ;
	public void requestReport( String reportType,String start,String end, Boolean ignore) ;
	public void requestReport(String reportType, Boolean ignore);
	/** 流量报表回看：重拉已结算的历史日期(T-3/T-7)，用真实流量覆盖T+1未结算的0占位值 */
	public void requestTrafficLookback();
	/** 流量报表历史回填：按指定日期区间逐日重拉（含周末补拉），用于一次性修复历史0占位 */
	public void requestTrafficBackfill(String start, String end);
	public void requestReport(String authid,String reportType,Calendar cstart,Calendar cend, Boolean ignore) ;
	GetReportsResponse listReportList(AmazonAuthority amazonAuthority, String reporttype, Calendar cstart, Calendar cend,
			String nextToken);
	String treatReportFile(String requesttype,AmazonAuthority amazonAuthority, BufferedReader br) ;
}
