package com.eypasoft.euframe.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * OpenAPI / Swagger 元数据配置。
 *
 * 默认配置足以让 springdoc 启动后扫描所有 @RestController 生成 /v3/api-docs，
 * 但加上 OpenAPI bean 可以补充：
 *   - 项目名 / 版本 / 联系方式（在 Swagger UI 顶部显示）
 *   - 全局鉴权方案：声明 cookie + bearer 两种，Swagger UI 上可一键填 token 调试
 *   - 服务器列表：方便在 dev / staging / prod 间切换
 *
 * 生产部署时把 springdoc.api-docs.enabled / swagger-ui.enabled 设 false 即可关掉端点。
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI euframeOpenApi() {
        SecurityScheme cookieAuth = new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .in(SecurityScheme.In.COOKIE)
                .name("euframe_token");

        SecurityScheme bearerAuth = new SecurityScheme()
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .bearerFormat("JWT");

        return new OpenAPI()
                .info(new Info()
                        .title("EUFrame Community API")
                        .version("v1")
                        .description("EUFrame 社区后端接口文档（自动生成）。")
                        .contact(new Contact().name("EUFrame Team")))
                .servers(List.of(
                        new Server().url("/").description("Current host (Nitro proxy)"),
                        new Server().url("http://localhost:8080").description("Local backend")
                ))
                .components(new Components()
                        .addSecuritySchemes("cookieAuth", cookieAuth)
                        .addSecuritySchemes("bearerAuth", bearerAuth))
                // 全局默认要求二选一：浏览器走 cookie、移动端 / 第三方走 Bearer
                .addSecurityItem(new SecurityRequirement().addList("cookieAuth"))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
    }
}
