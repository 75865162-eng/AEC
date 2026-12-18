package com.aec.swagger.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Springdoc OpenAPI 配置（替代 springfox 3.0 Docket）。
 * 生产环境文档默认关闭，见 SwaggerDocsDefaultsPostProcessor。
 */
@Configuration
public class SwaggerConfig {

    @Bean
    public OpenAPI springShopOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("AEC 接口文档")
                        .description("如有疑问，请联系开发工程师")
                        .contact(new Contact()
                                .name("深圳市深码创科技")
                                .url("https://www.aecob.com")
                                .email("developer@aecob.com"))
                        .version("1.0"))
                .components(components())
                .addSecurityItem(new SecurityRequirement().addList("tokenScheme"));
    }

    private Components components() {
        return new Components()
                .addSecuritySchemes("tokenScheme", new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.HEADER)
                        .name("jsessionid"));
    }
}
