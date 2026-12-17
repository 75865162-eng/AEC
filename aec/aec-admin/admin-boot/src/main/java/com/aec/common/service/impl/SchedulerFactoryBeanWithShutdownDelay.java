package com.aec.common.service.impl;

import org.quartz.SchedulerException;
import org.springframework.scheduling.quartz.SchedulerFactoryBean;
import org.springframework.stereotype.Component;

/**
 * 自定义 Quartz SchedulerFactoryBean（含停机延迟）。
 *
 * <p>关键作用：本 @Component 一旦存在，会通过
 * {@code @ConditionalOnMissingBean(SchedulerFactoryBean.class)} 让 Spring Boot 的
 * Quartz 自动配置失效，从而强制使用本类的默认 RAMJobStore（内存调度），
 * <b>覆盖 Nacos 里遗留的 spring.quartz.job-store-type=jdbc</b>。</p>
 *
 * <p>背景：P1 曾尝试 JDBC 持久化（db_quartz 集群表），因 db_quartz 表名大小写与
 * lower_case_table_names=0 冲突导致 admin 启动即崩溃，已回退为 RAMJobStore。
 * 本类是唯一强制内存调度的开关，误删会让自动配置重新读取 jdbc 配置并再次崩溃。</p>
 */
@Component
public class SchedulerFactoryBeanWithShutdownDelay extends SchedulerFactoryBean {

    @Override
    public void destroy() throws SchedulerException {
        super.destroy();
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }
}
