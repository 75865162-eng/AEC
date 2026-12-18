package com.aec.swagger.config;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * 生产默认关闭 Springdoc 文档端点（与历史 springfox.documentation.auto-startup=false 对齐），
 * 需要开启时在 Nacos/启动参数显式设置 springdoc.api-docs.enabled=true 即可覆盖。
 * 以最低优先级属性源注入，不覆盖任何显式配置。
 */
public class SwaggerDocsDefaultsPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!environment.getPropertySources().contains("aecSwaggerDocsDefaults")) {
            Map<String, Object> defaults = new LinkedHashMap<>();
            defaults.put("springdoc.api-docs.enabled", "false");
            defaults.put("springdoc.swagger-ui.enabled", "false");
            environment.getPropertySources().addLast(new MapPropertySource("aecSwaggerDocsDefaults", defaults));
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
