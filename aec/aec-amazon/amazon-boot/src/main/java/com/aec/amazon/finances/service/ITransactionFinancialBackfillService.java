package com.aec.amazon.finances.service;

/**
 * 交易明细回填服务。
 *
 * 背景：Amazon SP-API 的 GET_DATE_RANGE_FINANCIAL_TRANSACTION_DATA（report type 1202）
 * 已不再允许 createReport（返回 400 InvalidInput），交易明细页数据源 t_amz_transaction_report 长期为空。
 * 本项目已通过 Finances API(listFinancialEvents) 将逐笔交易事件落在 t_amz_settlement_open（真实数据，持续更新）。
 * 本服务把该逐笔数据按 (订单+SKU+日期) 聚合成交易报告宽表结构，回填到 t_amz_transaction_report，
 * 使前端交易明细页（读 t_amz_transaction_report）无需改动即可显示真实逐笔明细。
 */
public interface ITransactionFinancialBackfillService {
	/**
	 * 按日期区间回填交易明细。
	 * @param start 开始日期 yyyy-MM-dd
	 * @param end 结束日期 yyyy-MM-dd
	 * @param authId 指定授权ID（可选，为空则处理全部授权）
	 * @return 回填结果说明（处理行数/写入行数）
	 */
	String backfill(String start, String end, String authId);
}
