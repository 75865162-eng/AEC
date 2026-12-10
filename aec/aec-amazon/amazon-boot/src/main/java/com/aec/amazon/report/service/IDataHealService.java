package com.aec.amazon.report.service;

import java.util.List;
import java.util.Map;

/**
 * 数据自愈巡检服务
 */
public interface IDataHealService {

    /** 执行一次全量巡检：遍历启用规则→判定→重拉→审计，返回摘要 */
    List<Map<String, Object>> inspect();

    /** 规则列表（运维查看） */
    List<Map<String, Object>> listRules();
}
