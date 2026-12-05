package com.aec;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import com.baomidou.dynamic.datasource.spring.boot.autoconfigure.DynamicDataSourceAutoConfiguration;

// 【Boot3 迁移修复 2026-12-04】dynamic-datasource-spring-boot-starter 4.3.1 是 Boot2 版本，
// 其自动配置 DynamicDataSourceAutoConfiguration 通过 legacy spring.factories 注册，
// Spring Boot 3.3 不再加载 → spring.datasource.dynamic.* 无人解析 → 原生
// DataSourceAutoConfiguration 报 "Failed to determine suitable jdbc url" 无限重启。
// 手动 @Import 加载该自动配置类（matchIfMissing=true 无需额外开关），恢复多数据源能力。
@Import(DynamicDataSourceAutoConfiguration.class)
@EnableFeignClients
@EnableCaching
@EnableDiscoveryClient
@MapperScan("com.aec.**.mapper")
@EnableTransactionManagement
@SpringBootApplication
@ConditionalOnProperty(name = "swagger.enabled", havingValue = "false", matchIfMissing = true)
public class AecFinanceApplication {
    public static void main(String[] args) {
        SpringApplication.run(AecFinanceApplication.class, args);
        System.out.println("(♥◠‿◠)ﾉﾞ  财务模块启动成功   ლ(´ڡ`ლ)ﾞ  \n" +
                "          _                            \n" +
                "         (_)                           \n" +
                "__      ___ _ __ ___   ___   ___  _ __ \n" +
                "\\ \\ /\\ / / | '_ ` _ \\ / _ \\ / _ \\| '__|\n" +
                " \\ V  V /| | | | | | | (_) | (_) | |   \n" +
                "  \\_/\\_/ |_|_| |_| |_|\\___/ \\___/|_|   \n");
    }
}