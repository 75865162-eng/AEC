package com.aec;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.aec.common.mvc.FileUpload;
import com.aec.common.service.impl.StorageLargeService;
import com.aec.common.service.impl.StorageService;
import com.aec.util.SpringUtil;

import org.mybatis.spring.annotation.MapperScan;


@SpringBootApplication(scanBasePackages ={"com.aec.amazon.adv.*"})
@EnableFeignClients
@EnableCaching
@EnableDiscoveryClient
@EnableScheduling
// 【Boot3 迁移修复 2026-12-04】方案B 全量迁移：双包扫描纳入 common 的 4 个 mapper
// (PictureMapper/OperationLogMapper/QuartzTaskMapper/SerialNumMapper)，
// 解决 PictureServiceImpl 依赖 PictureMapper 缺失。adv 自身的 OperationLogMapper 死代码
// 已删除（全库零引用/无XML），故 common 版与 adv 的 *Mapper 不再同名冲突。
// 注意不能用 "com.aec.**.mapper" 通配——adv 自有 dao 在 .dao 包会被漏扫导致服务崩溃。
@MapperScan({"com.aec.amazon.adv.*.dao", "com.aec.common.mapper"})
// 【Boot3 迁移修复 2026-12-04】WebMvcConfig 注入 com.aec.common.mvc.FileUpload(@Component)，
// 其依赖 StorageService/StorageLargeService 在 com.aec.common.service.impl(@Component)。
// 原扫描范围只含 com.aec.common.service.util，导致 FileUpload bean 缺失启动失败。
// 补入 com.aec.common.service.impl 提供两个 Storage bean；注意不能整包扫描 com.aec.common.mvc
// ——其 PublicAPIConfiguration/WebMvcConfig 会与 amazon-adv 自有同名 bean 冲突
// (ConflictingBeanDefinitionException: publicAPIConfiguration)，故 FileUpload 由下方 @Bean 精确注册。
@ComponentScan(value = {"com.aec.amazon.adv.*", "com.aec.common.service.util", "com.aec.common.service.impl"})
public class AmazonAdvApplication {

    /**
     * 【Boot3 迁移修复 2026-12-04】精确注册 WebMvcConfig 所需的 FileUpload bean。
     * 不整包扫描 com.aec.common.mvc（会与自有 PublicAPIConfiguration 等同名冲突），
     * 用构造器注入两个 Storage bean，并手工注入 FileUpload 的两个 @Value 字段
     * （@Bean 手动 new 的对象不经 Spring 字段注入，故必须显式 set）。
     */
    @Bean
    public FileUpload fileUpload(StorageService storageService, StorageLargeService storageLargeService,
                                 @Value("${config.photo-server:}") String photoServer,
                                 @Value("${config.photo-server-url:}") String photoServerUrl) {
        FileUpload upload = new FileUpload(storageService, storageLargeService);
        upload.photoServer = photoServer;
        upload.photoServerUrl = photoServerUrl;
        return upload;
    }

    public static void main(String[] args) {
    	ConfigurableApplicationContext context = SpringApplication.run(AmazonAdvApplication.class, args);
        SpringUtil.set(context);
    }

}
