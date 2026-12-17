package com.aec.common.service.impl;

import com.aec.common.mapper.QuartzTaskMapper;
import com.aec.common.pojo.entity.QuartzTask;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.quartz.Scheduler;


import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * insertTask 注册行为单测：验证 target='#' 的全局编排任务会被真正注册。
 * 用 mock 隔离 Quartz/DB，纯验证筛选与注册调用，无需生产环境。
 */
class SchedulerInsertTaskTest {

    private void setName(SystemSchedulerServiceImpl svc, String v) throws Exception {
        java.lang.reflect.Field f = SystemSchedulerServiceImpl.class.getDeclaredField("name");
        f.setAccessible(true);
        f.set(svc, v);
    }

    private QuartzTask task(long id, String name, String target) {
        QuartzTask t = new QuartzTask();
        t.setId(String.valueOf(id));
        t.setName(name);
        t.setFgroup("aec-sync");
        t.setTarget(target);
        t.setCron("0 10 8 * * ?");
        t.setPriority(5);
        t.setPath("http://127.0.0.1:8080/amazon/api/v1/replenish/calculateByShop");
        return t;
    }

    @Test
    void hashTargetTasksAreRegisteredWhenServiceNameIsConcrete() throws Exception {
        SystemSchedulerServiceImpl svc = new SystemSchedulerServiceImpl();
        setName(svc, "admin"); // 模拟 service.name=admin（历史 bug 下会过滤掉所有 '#' 任务）

        QuartzTaskMapper mapper = mock(QuartzTaskMapper.class);
        when(mapper.selectList(any(QueryWrapper.class))).thenReturn(Arrays.asList(
                task(1, "AEC-SYNC-ORDER", "#"),
                task(2, "AEC-SYNC-REPLENISH-CALC", "#"),
                task(3, "AEC-SYNC-FORECAST-RECALC", "#")));
        svc.quartzTaskMapper = mapper;

        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.checkExists(any(org.quartz.JobKey.class))).thenReturn(false); // 全部视为未注册
        SchedulerFactoryBeanWithShutdownDelay factory = mock(SchedulerFactoryBeanWithShutdownDelay.class);
        when(factory.getScheduler()).thenReturn(scheduler);
        svc.schedulerFactory = factory;

        svc.insertTask();

        // 核心断言：3 个 '#' 全局任务都被提交给 Quartz 注册
        verify(scheduler, times(3)).scheduleJob(any(org.quartz.JobDetail.class), any(org.quartz.Trigger.class));
    }

    @Test
    void foreignSpecificTargetIsSkipped() throws Exception {
        SystemSchedulerServiceImpl svc = new SystemSchedulerServiceImpl();
        setName(svc, "admin");

        QuartzTaskMapper mapper = mock(QuartzTaskMapper.class);
        when(mapper.selectList(any(QueryWrapper.class))).thenReturn(Arrays.asList(
                task(1, "AEC-SYNC-ORDER", "#"),         // 全局 → 注册
                task(2, "ERP-ONLY-TASK", "aec-erp")));   // 专属别的服务 → 跳过
        svc.quartzTaskMapper = mapper;

        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.checkExists(any(org.quartz.JobKey.class))).thenReturn(false);
        SchedulerFactoryBeanWithShutdownDelay factory = mock(SchedulerFactoryBeanWithShutdownDelay.class);
        when(factory.getScheduler()).thenReturn(scheduler);
        svc.schedulerFactory = factory;

        svc.insertTask();

        // 只注册 1 个全局任务，专属 aec-erp 的任务被正确跳过
        verify(scheduler, times(1)).scheduleJob(any(org.quartz.JobDetail.class), any(org.quartz.Trigger.class));
    }
}
