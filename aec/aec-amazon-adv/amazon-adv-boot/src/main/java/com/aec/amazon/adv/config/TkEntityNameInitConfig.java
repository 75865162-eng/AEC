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
import tk.mybatis.mapper.entity.EntityColumn;
import tk.mybatis.mapper.entity.EntityTable;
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
                // batch 实体主键为 BIGINT AUTO_INCREMENT（@Id 无 @GeneratedValue）。
                // 5.0.2 默认 Config 解析出的 @Id identity=false，insert 后不回填主键，
                // 导致 createTask 的 task.getId() 为 null，进而 file/item 的 task_id 为空、
                // insertSelective 漏列并报 "Field 'task_id' doesn't have a default value"。
                // 对 batch.pojo 实体显式标记 identity=true，恢复自增主键回填。
                if (clazz.getName().startsWith("com.aec.amazon.adv.batch.pojo.")) {
                    EntityTable et = EntityHelper.getEntityTable(clazz);
                    if (et != null && et.getEntityClassPKColumns() != null) {
                        for (EntityColumn col : et.getEntityClassPKColumns()) {
                            col.setIdentity(true);
                        }
                    }
                }
            } catch (Throwable ignore) {
                // 单个实体解析失败不影响其余实体，保持服务可用
            }
        }
    }
}
