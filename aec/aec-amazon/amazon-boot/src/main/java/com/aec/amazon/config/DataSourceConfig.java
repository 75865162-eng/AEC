package com.aec.amazon.config;


import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.alibaba.druid.pool.DruidDataSource;


@Configuration
public class DataSourceConfig {

    private static final Logger log = LoggerFactory.getLogger(DataSourceConfig.class);

    /**
     * 数据源配置的前缀，必须与application.properties中配置的对应数据源的前缀一致
     */
    private static final String BUSINESS_DATASOURCE_PREFIX = "spring.datasource";

    @Bean
    @ConfigurationProperties(prefix = BUSINESS_DATASOURCE_PREFIX)
    public DataSource businessDataSource() {
        return DataSourceBuilder.create().build();
    }

    /**
     * 兜底保护：数据源 JDBC URL 必须带 allowMultiQueries=true。
     *
     * <p>本服务大量 Mapper 用单次调用执行「先删后插 / 批量汇总」等多语句 SQL（例如订单报表
     * 入库 insertIntoDownload）。该参数只写在 Nacos 配置里，一旦被配置轮换/人工修改误删，
     * 所有多语句 SQL 都会报语法错误，表现为报表下载处理"成功但没有任何数据入库"。
     * 这里在数据源初始化前检查并在缺失时自动补齐，配置漂移也不会再卡死数据补录。
     */
    @Bean
    public static BeanPostProcessor ensureMultiQueriesPostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof DruidDataSource) {
                    DruidDataSource ds = (DruidDataSource) bean;
                    String url = ds.getUrl();
                    if (url != null && url.startsWith("jdbc:mysql") && !url.contains("allowMultiQueries=")) {
                        String fixed = url + (url.contains("?") ? "&" : "?") + "allowMultiQueries=true";
                        ds.setUrl(fixed);
                        log.warn("[DataSourceConfig] JDBC URL 缺少 allowMultiQueries=true，已自动补齐（bean={}）", beanName);
                    }
                }
                return bean;
            }
        };
    }

}
