package com.aec.amazon.finances.service;

import java.util.Map;

/**
 * 历史结算流水回补（Finances API v0）：
 * 按财务事件组（settlement group）分页拉取 listFinancialEventsByGroupId，落原始事件到
 * t_amz_settlement_history_event（staging），供后续按映射表转换成 t_amz_settlement_report。
 *
 * 背景：SettlementReport(flat file) 在 Reports API 仅保留 90 天，无法回拉近一年；
 * Finances API 的财务事件组保留两年，是唯一可回补历史实际结算费用的来源。
 */
public interface ISettlementHistoryBackfillService {

    /** 异步启动回补任务：拉取 [begin, end]（yyyy-MM-dd，含端点）的财务事件组及明细到 staging。 */
    Map<String, Object> startJob(String begin, String end, String authId);

    /** 查询任务进度；id 为空时返回最近一次任务。 */
    Map<String, Object> jobStatus(Long id);

    /** 按映射表把 staging 事件转换为 t_amz_settlement_report 行（幂等；cutoff 为 yyyy-MM-dd，仅写入 posted_date < cutoff）。 */
    Map<String, Object> convert(String authId, String cutoff);
}
