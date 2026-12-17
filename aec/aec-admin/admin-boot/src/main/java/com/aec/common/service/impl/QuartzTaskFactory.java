package com.aec.common.service.impl;

import java.util.Collections;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.quartz.QuartzJobBean;

import com.aec.common.mapper.QuartzTaskLogMapper;
import com.aec.common.pojo.entity.QuartzTaskLog;
import com.aec.common.result.Result;
import com.aec.util.SpringUtil;

import lombok.extern.slf4j.Slf4j;

/**
 * 定时任务执行入口（带分布式互斥）。
 *
 * <p>历史问题：本类无任何并发互斥/分布式锁。admin 单实例时，若任务执行超过 cron 周期，
 * Quartz 会并发触发同一 JobDetail；admin 扩为双实例时，两套内存调度器各自加载全部任务，
 * 必然重复执行——订单/库存/财务等同步任务重复拉取、状态覆盖风险最高。
 *
 * <p>整改（最小改动，复用项目已有的 spring-boot-starter-data-redis + StringRedisTemplate，
 * 不引入 Redisson/新基础设施）：
 * <ol>
 *   <li>{@link DisallowConcurrentExecution}：Quartz 原生注解，保证单实例内同一 JobKey 不并发（兜底）；</li>
 *   <li>Redis 原子锁 {@code SET key value NX EX}：跨实例互斥，key 以任务唯一标识 jobPath 命名；</li>
 *   <li>看门狗续期：后台线程按间隔续期，防止长任务 TTL 到期后被另一实例抢锁；</li>
 *   <li>Lua 校验 value 释放：只释放自己持有的锁，绝不误删他人锁；</li>
 *   <li>异常/超时由 TTL 自动过期兜底，避免永久死锁；</li>
 *   <li>Redis 不可用时默认"安全降级=跳过本次"（宁可漏跑一个周期，不可双实例重复执行），
 *       单实例场景可通过 {@code scheduler.lock.failopen=true} 改为放行。</li>
 * </ol>
 *
 * <p>可配置项（经 Spring Environment 读取，无需改注册代码）：
 * <ul>
 *   <li>scheduler.lock.ttl-seconds 默认 1800（覆盖最长同步任务，秒）；</li>
 *   <li>scheduler.lock.renew-seconds 默认 300（续期间隔，秒，须小于 TTL）；</li>
 *   <li>scheduler.lock.failopen 默认 false（Redis 不可用时是否放行）。</li>
 * </ul>
 */
@Slf4j
@DisallowConcurrentExecution
public class QuartzTaskFactory extends QuartzJobBean {

    private static final String LOCK_PREFIX = "aec:scheduler:lock:";

    /** 仅当 value 匹配才删除，防止误删已过期后被其他实例重新持有的锁 */
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    /** 仅当 value 匹配才续期 */
    private static final DefaultRedisScript<Long> RENEW_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('expire', KEYS[1], ARGV[2]) else return 0 end",
            Long.class);

    @Override
    protected void executeInternal(JobExecutionContext context) throws JobExecutionException {
        JobDetail detail = context.getJobDetail();
        final JobDataMap data = detail.getJobDataMap();
        final long started = System.currentTimeMillis();
        final Date startDate = new Date(started);
        Object jobPathObj = data.get("jobPath");
        Object description = data.get("description");
        if (jobPathObj == null) {
            log.warn("[scheduler-lock] jobPath 为空，跳过: {}", description);
            recordLog(detail, startDate, "SKIPPED", null, "jobPath is empty");
            return;
        }
        final String jobPath = jobPathObj.toString();
        final String lockKey = LOCK_PREFIX + jobPath;
        final String lockValue = UUID.randomUUID().toString();
        String status = "UNKNOWN";
        String resultCode = null;
        String errorMsg = null;

        Environment env = SpringUtil.getBean(Environment.class);
        long ttl = env.getProperty("scheduler.lock.ttl-seconds", Long.class, 1800L);
        long renew = env.getProperty("scheduler.lock.renew-seconds", Long.class, 300L);
        boolean failOpen = env.getProperty("scheduler.lock.failopen", Boolean.class, Boolean.FALSE);
        if (renew >= ttl) {
            renew = ttl / 3; // 防御性：续期间隔必须小于 TTL
        }

        StringRedisTemplate redis = null;
        boolean locked = false;
        ScheduledExecutorService renewer = null;
        try {
            try {
                redis = SpringUtil.getBean(StringRedisTemplate.class);
            } catch (Exception e) {
                log.error("[scheduler-lock] 无法获取 StringRedisTemplate，{}: {}",
                        (failOpen ? "fail-open 放行" : "安全降级跳过"), jobPath, e);
                if (!failOpen) {
                    status = "SKIPPED";
                    errorMsg = "StringRedisTemplate unavailable";
                    return;
                }
            }

            if (redis != null) {
                // 原子加锁：SET key value NX EX ttl
                Boolean acquired = redis.opsForValue()
                        .setIfAbsent(lockKey, lockValue, ttl, TimeUnit.SECONDS);
                if (!Boolean.TRUE.equals(acquired)) {
                    log.warn("[scheduler-lock] 任务已在其他实例执行，跳过本次触发: {} (lock={})", jobPath, lockKey);
                    status = "SKIPPED";
                    errorMsg = "lock held by another instance";
                    return;
                }
                locked = true;

                // 看门狗续期：守护线程，任务结束即关闭
                final StringRedisTemplate r = redis;
                final long ttlFinal = ttl;
                renewer = Executors.newSingleThreadScheduledExecutor(run -> {
                    Thread t = new Thread(run, "quartz-lock-renew-" + jobPath.hashCode());
                    t.setDaemon(true);
                    return t;
                });
                renewer.scheduleAtFixedRate(() -> {
                    try {
                        Long ok = r.execute(RENEW_SCRIPT,
                                Collections.singletonList(lockKey), lockValue, String.valueOf(ttlFinal));
                        if (!Long.valueOf(1L).equals(ok)) {
                            log.warn("[scheduler-lock] 续期失败(锁可能已释放/过期): {}", lockKey);
                        }
                    } catch (Exception ex) {
                        log.warn("[scheduler-lock] 续期异常: {}", ex.getMessage());
                    }
                }, renew, renew, TimeUnit.SECONDS);
                log.info("[scheduler-lock] 加锁成功: {} (ttl={}s, renew={}s)", lockKey, ttl, renew);
            }

            log.info("\n\n\n{}:rundate======>{}===>{}", description, new Date(),
                    detail.getJobDataMap().get("parameter"));
            SchedulerApiUtil api = SpringUtil.getBean(SchedulerApiUtil.class);
            Result<?> result = api.get(jobPath);
            if (result != null) {
                resultCode = String.valueOf(result.getCode());
                if (result.getCode() == 200) {
                    status = "SUCCESS";
                } else {
                    status = "FAILED";
                    errorMsg = result.getMsg();
                }
                log.info("{} result-code:{}", description, result.getCode());
            } else {
                status = "SUCCESS";
            }
            log.info("{}:enddate================={}", description, new Date());
        } catch (Exception e) {
            status = "ERROR";
            errorMsg = e.getMessage();
            log.error("[scheduler-lock] 任务执行异常: {} - {}", jobPath, e.getMessage(), e);
        } finally {
            if (renewer != null) {
                renewer.shutdownNow();
            }
            if (locked && redis != null) {
                try {
                    Long ok = redis.execute(UNLOCK_SCRIPT, Collections.singletonList(lockKey), lockValue);
                    log.info("[scheduler-lock] 锁释放: {} result={}", lockKey, ok);
                } catch (Exception e) {
                    log.warn("[scheduler-lock] 锁释放异常(将由 TTL 自动过期兜底): {} - {}", lockKey, e.getMessage());
                }
            }
            recordLog(detail, startDate, status, resultCode, errorMsg);
        }
    }

    /**
     * 任务执行记录落表（db_admin.t_sys_quartz_task_log）。
     * 任何记录异常都被吞掉，绝不影响调度任务本身。
     */
    private void recordLog(JobDetail detail, Date startDate, String status, String resultCode, String errorMsg) {
        try {
            QuartzTaskLogMapper mapper = SpringUtil.getBean(QuartzTaskLogMapper.class);
            if (mapper == null) {
                return;
            }
            JobDataMap data = detail.getJobDataMap();
            QuartzTaskLog row = new QuartzTaskLog();
            row.setTaskId(data.get("id") == null ? null : String.valueOf(data.get("id")));
            row.setTaskName(data.get("name") == null ? detail.getKey().getName() : String.valueOf(data.get("name")));
            row.setFgroup(data.get("fgroup") == null ? detail.getKey().getGroup() : String.valueOf(data.get("fgroup")));
            row.setJobPath(data.get("jobPath") == null ? null : String.valueOf(data.get("jobPath")));
            row.setInstance(System.getProperty("aec.instance", "unknown"));
            row.setStartTime(startDate);
            Date end = new Date();
            row.setEndTime(end);
            row.setDurationMs(Math.max(0L, end.getTime() - startDate.getTime()));
            row.setStatus(status);
            row.setResultCode(resultCode);
            if (errorMsg != null && errorMsg.length() > 900) {
                errorMsg = errorMsg.substring(0, 900);
            }
            row.setErrorMsg(errorMsg);
            mapper.insert(row);
        } catch (Exception e) {
            log.warn("[scheduler-log] 任务执行记录落库失败(忽略): {} - {}", detail.getKey(), e.getMessage());
        }
    }
}
