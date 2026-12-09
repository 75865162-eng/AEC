package com.aec.amazon.adv.config;

import java.util.Set;

import jakarta.persistence.Table;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import com.aec.amazon.base.BaseMapper;

import tk.mybatis.mapper.common.Mapper;
import tk.mybatis.mapper.common.MySqlMapper;
import tk.mybatis.mapper.entity.Config;
import tk.mybatis.mapper.mapperhelper.EntityHelper;
import tk.mybatis.mapper.mapperhelper.MapperHelper;
import tk.mybatis.mapper.provider.ExampleProvider;

/**
 * 广告服务混用两套 ORM：DAO 由 org.mybatis 手动注册（见 MybatisMapperScanerConfig），
 * 未走通用 Mapper starter 自动扫描，因此 tk.mybatis 的实体表名注册表与通用 Mapper
 * 的 SqlProvider 都不会被自动处理。本配置在启动后：
 *  1) 显式注册所有带 jakarta @Table 的广告实体表名/字段映射；
 *  2) 对 batch 实体 @Id 标记 identity=true（BIGINT AUTO_INCREMENT，insert 后回填主键）；
 *  3) 用 MapperHelper 处理已注册 MappedStatement，把通用 Mapper 的 SqlProvider 替换为
 *     携带 MapperHelper 实例的版本，修复 ExampleProvider 无无参构造的
 *     'NoSuchMethodException: tk.mybatis.mapper.provider.ExampleProvider.<init>()'。
 *
 * 注：5.0.2 的 ExampleProvider 构造为 (Class, MapperHelper)，没有无参构造；
 *     仅靠 new Config() 的自动注册无法处理手动 MapperScan 场景，必须保留此 hack。
 */
@Configuration
public class TkEntityNameInitConfig implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TkEntityNameInitConfig.class);

    @Autowired
    private org.apache.ibatis.session.SqlSessionFactory sqlSessionFactory;

    @Override
    public void run(ApplicationArguments args) {
        Config config = new Config();

        // 1) 注册 JPA @Table 实体表名/字段映射
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Table.class));
        Set<BeanDefinition> defs = scanner.findCandidateComponents("com.aec.amazon.adv");
        for (BeanDefinition def : defs) {
            try {
                Class<?> clazz = Class.forName(def.getBeanClassName());
                EntityHelper.initEntityNameMap(clazz, config);
                // batch 实体主键为 BIGINT AUTO_INCREMENT，标记 identity 让 insert 回填主键
                if (clazz.getName().startsWith("com.aec.amazon.adv.batch.pojo.")) {
                    tk.mybatis.mapper.entity.EntityTable et = EntityHelper.getEntityTable(clazz);
                    if (et != null && et.getEntityClassPKColumns() != null) {
                        for (tk.mybatis.mapper.entity.EntityColumn col : et.getEntityClassPKColumns()) {
                            col.setIdentity(true);
                        }
                    }
                }
            } catch (Throwable ignore) {
                // 单个实体解析失败不影响其余实体，保持服务可用
            }
        }

        // 2) 用 MapperHelper 处理通用 Mapper 的 SqlProvider（修复 ExampleProvider 无参构造异常）
        //    此处理失败不能影响服务启动：5.0.2 在手动 MapperScan 场景下处理 MappedStatement
        //    时可能抛异常，若任其抛出会触发 ApplicationFailedEvent 导致服务启动即退出。
        //    这里降级为 ERROR + 堆栈，保留服务可用并暴露真实异常。
        try {
            MapperHelper mapperHelper = new MapperHelper();
            mapperHelper.setConfig(config);
            // 注意(5.0.2)：不要 registerMapper(ExampleProvider.class)！
            // ExampleProvider 是 provider 实现而非 Mapper 接口，5.0.2 下
            // registerMapper()→fromMapperClasses() 会抛
            //   "EmptyProvider中缺少selectByExample方法"，导致 runner 失败、服务启动即退出。
            // 通用方法模板由 registerMapper(Mapper.class)/BaseMapper.class 解析其
            // @SelectProvider(type=ExampleProvider.class) 注解自动生成，无需单独注册 provider。
            mapperHelper.registerMapper(Mapper.class);
            mapperHelper.registerMapper(MySqlMapper.class);
            mapperHelper.registerMapper(BaseMapper.class);

            // 2a) 注册所有实际的 DAO 接口。isMapperMethod() 通过 MsUtil.getMapperClass(msId)
            //     取到 DAO 接口后要求 hasRegisterMapper(DAO) 为 true 才会替换其 SqlSource；
            //     仅注册通用父接口(Mapper/BaseMapper)不会覆盖子接口，导致这些手动扫描的 DAO
            //     仍走原生 ProviderSqlSource → ExampleProvider.<init>() 无参构造异常。
            ClassPathScanningCandidateComponentProvider daoScanner =
                    new ClassPathScanningCandidateComponentProvider(false) {
                        @Override
                        protected boolean isCandidateComponent(
                                org.springframework.beans.factory.annotation.AnnotatedBeanDefinition bd) {
                            return bd.getMetadata().isInterface() && bd.getMetadata().isIndependent();
                        }
                    };
            daoScanner.addIncludeFilter(new AnnotationTypeFilter(
                    org.apache.ibatis.annotations.Mapper.class));
            int daoCount = 0;
            for (BeanDefinition def : daoScanner.findCandidateComponents("com.aec.amazon.adv")) {
                try {
                    Class<?> dao = Class.forName(def.getBeanClassName());
                    mapperHelper.registerMapper(dao);
                    daoCount++;
                } catch (Throwable ignore) {
                    // 单个 DAO 注册失败不影响其余
                }
            }
            log.info("[adv-batch] MapperHelper 已注册 DAO 接口数={}", daoCount);

            mapperHelper.processConfiguration(sqlSessionFactory.getConfiguration());
            log.info("[adv-batch] MapperHelper.SqlProvider 处理完成，Example 查询已使用携带 MapperHelper 的实例");
        } catch (Throwable t) {
            log.error("[adv-batch] MapperHelper.SqlProvider 处理失败，降级为原生行为；Example 查询可能受影响", t);
        }
    }
}
