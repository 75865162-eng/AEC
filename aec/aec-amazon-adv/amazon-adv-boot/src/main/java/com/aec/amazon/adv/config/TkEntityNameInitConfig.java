package com.aec.amazon.adv.config;

import java.util.Set;

import jakarta.persistence.Table;

import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import tk.mybatis.mapper.entity.Config;
import tk.mybatis.mapper.mapperhelper.EntityHelper;

/**
 * 广告服务 DAO 由 org.mybatis 的 MapperScannerConfigurer 手动注册（见
 * MybatisMapperScanerConfig），未走通用 Mapper starter 的自动扫描，
 * 因此 tk.mybatis 的实体表名注册表（EntityHelper.entityTableMap）不会被
 * starter 自动填充。业务代码用 new Example(Xxx.class) 构造条件时，
 * EntityHelper.getEntityTable 找不到实体 → 抛 "无法获取实体类对应的表名"。
 *
 * 本配置在应用启动后扫描所有带 jakarta @Table 的广告实体，显式注册表名/字段映射。
 * mapper 5.0.2 的 DefaultEntityResolve 读取 jakarta.persistence 注解，
 * 故用默认 Config 即可正确解析 @Table/@Column。
 *
 * 注：旧版 4.0.2 曾在此额外 registerMapper(ExampleProvider.class) +
 * processConfiguration 以绕过无参构造异常；5.0.2 已原生支持，
 * 这些 hack 反而会因 ExampleProvider 无无参构造而启动失败，故移除。
 */
@Configuration
public class TkEntityNameInitConfig implements ApplicationRunner {

    @Override
    public void run(ApplicationArguments args) {
        Config config = new Config();
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Table.class));
        Set<BeanDefinition> defs = scanner.findCandidateComponents("com.aec.amazon.adv");
        for (BeanDefinition def : defs) {
            try {
                Class<?> clazz = Class.forName(def.getBeanClassName());
                EntityHelper.initEntityNameMap(clazz, config);
            } catch (Throwable ignore) {
                // 单个实体解析失败不影响其余实体，保持服务可用
            }
        }
    }
}
