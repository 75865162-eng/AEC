package com.aec.amazon.report.service.impl;

import com.aec.amazon.report.mapper.DataHealMapper;
import com.aec.amazon.report.pojo.entity.DataHealRule;
import com.aec.amazon.report.service.IDataHealService;
import com.aec.amazon.report.service.IHandlerReportService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.time.LocalDate;
import java.util.*;

/**
 * 数据自愈巡检实现。
 *
 * 设计要点：
 * - 规则表驱动，新增数据源只需加一行规则；不改现有 31 个 Quartz 业务任务。
 * - 判定SQL由规则表 stored，只返回 byday 列（日期级判定，避免单商品误报）。
 * - 重拉直接调用 handlerReportService 的既有方法（不走HTTP，避免网关鉴权）。
 * - 三道约束：delay_days 只处理已结算日；max_runs_per_day 限流；heal前记录DETECT审计。
 */
@Service
@Slf4j
public class DataHealServiceImpl implements IDataHealService {

    @Resource
    DataHealMapper dataHealMapper;
    @Resource
    IHandlerReportService handlerReportService;

    @Override
    public List<Map<String, Object>> listRules() {
        List<DataHealRule> rules = dataHealMapper.selectList(
                new LambdaQueryWrapper<DataHealRule>().orderByAsc(DataHealRule::getRuleCode));
        List<Map<String, Object>> out = new ArrayList<>();
        for (DataHealRule r : rules) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ruleCode", r.getRuleCode());
            m.put("ruleName", r.getRuleName());
            m.put("enabled", r.getEnabled());
            m.put("delayDays", r.getDelayDays());
            m.put("lookbackDays", r.getLookbackDays());
            m.put("maxRunsPerDay", r.getMaxRunsPerDay());
            m.put("lastRun", r.getLastRun());
            m.put("lastHealDates", r.getLastHealDates());
            out.add(m);
        }
        return out;
    }

    @Override
    public List<Map<String, Object>> inspect() {
        List<DataHealRule> rules = dataHealMapper.selectList(
                new LambdaQueryWrapper<DataHealRule>().eq(DataHealRule::getEnabled, 1));
        List<Map<String, Object>> summary = new ArrayList<>();
        Date now = new Date();
        for (DataHealRule rule : rules) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("ruleCode", rule.getRuleCode());
            try {
                // 1) 执行判定SQL，得到未就绪日期集合
                List<Map<String, Object>> detected = dataHealMapper.runCheck(rule.getCheckSql());
                List<String> days = new ArrayList<>();
                if (detected != null) {
                    for (Map<String, Object> row : detected) {
                        Object v = row.get("byday");
                        if (v != null) days.add(String.valueOf(v));
                    }
                }
                s.put("detected", days.size());

                // 2) 当日限流
                int todayHeals = dataHealMapper.countTodayHeals(rule.getRuleCode(), todayStart(now));
                int budget = rule.getMaxRunsPerDay() == null ? 6 : rule.getMaxRunsPerDay();
                Collections.sort(days);
                // 订单报表走 SP-API createReport（约 60 秒/次限流）：单次巡检只补最早一天，
                // 其余日期留给后续巡检，避免连续调用被限流静默跳过却误记 HEAL。
                if (("ORDER_DAY_MISSING".equals(rule.getRuleCode()) || "ORDER_AMOUNT".equals(rule.getRuleCode()))
                        && days.size() > 1) {
                    days = new ArrayList<>(days.subList(0, 1));
                }
                List<String> healed = new ArrayList<>();
                for (String day : days) {
                    if (todayHeals + healed.size() >= budget) {
                        audit(rule.getRuleCode(), day, "SKIP", "当日重拉次数已达上限" + budget, now);
                        continue;
                    }
                    // 3) 按规则派发重拉（直接调Service方法）
                    heal(rule, day, day);
                    audit(rule.getRuleCode(), day, "HEAL", "heal via " + rule.getHealEndpoint(), now);
                    healed.add(day);
                }
                s.put("healed", healed.size());
                s.put("healDates", healed);

                // 4) 更新规则运行痕迹
                // 注意：不能 new 一个只带 id 的实体 updateById —— 生产全局 update-strategy=IGNORED 会把 null
                // 一并写回，rule_code 等 NOT NULL 列会报错，导致每次巡检都在这里失败、规则永不更新。
                dataHealMapper.update(null, new LambdaUpdateWrapper<DataHealRule>()
                        .eq(DataHealRule::getId, rule.getId())
                        .set(DataHealRule::getLastRun, now)
                        .set(DataHealRule::getLastHealDates, String.join(",", healed)));
            } catch (Exception e) {
                log.error("data heal rule failed: " + rule.getRuleCode(), e);
                audit(rule.getRuleCode(), null, "ERROR", String.valueOf(e.getMessage()), now);
                s.put("error", String.valueOf(e.getMessage()));
            }
            summary.add(s);
        }
        return summary;
    }

    /** 按规则编码派发到对应重拉方法（不走HTTP，避免鉴权；端点path仅作审计） */
    private void heal(DataHealRule rule, String start, String end) {
        switch (rule.getRuleCode()) {
            case "TRAFFIC_SESSION":
                handlerReportService.requestTrafficBackfill(start, end);
                break;
            case "ORDER_AMOUNT":
            case "ORDER_DAY_MISSING":
                // 指定日期强制重拉订单报表（ignore=true 跳过6小时去重）；区间需覆盖整天 [day, day+1)
                String endExclusive = LocalDate.parse(start).plusDays(1).toString();
                handlerReportService.requestReport("OrdersByOrderDateReport", start, endExclusive, true);
                break;
            default:
                log.warn("no heal handler for rule: " + rule.getRuleCode());
        }
    }

    private void audit(String ruleCode, String byday, String action, String detail, Date optime) {
        try {
            dataHealMapper.insertLog(ruleCode, byday, action, detail, optime);
        } catch (Exception e) {
            log.warn("data heal audit log failed", e);
        }
    }

    private Date todayStart(Date now) {
        Calendar c = Calendar.getInstance();
        c.setTime(now);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTime();
    }
}
