package com.eypasoft.euframe.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.OAuthFlow;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.Scopes;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/** Security schemes and server metadata shared by the internal Springdoc groups and public OpenAPI export. */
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
                .bearerFormat("JWT or PAT (efp_*)")
                .description("OAuth 2.0 access token or user-minted Personal Access Token (efp_*).");

        SecurityScheme oauth2 = new SecurityScheme()
                .type(SecurityScheme.Type.OAUTH2)
                .description("OAuth 2.0 Authorization Code flow with mandatory PKCE (S256).")
                .flows(new OAuthFlows().authorizationCode(new OAuthFlow()
                        .authorizationUrl("/oauth/authorize")
                        .tokenUrl("/api/oauth/token")
                        .refreshUrl("/api/oauth/token")
                        .scopes(new Scopes().addString("site:user", "Access non-administrator user and public endpoints"))));

        return new OpenAPI()
                .info(new Info()
                        .title("EUFrame Community API")
                        .version("1.1.0")
                        .description("EUFrame 社区后端接口文档（自动生成）。")
                        .contact(new Contact().name("EUFrame Team")))
                .servers(List.of(
                        new Server().url("/").description("Current host (Nitro proxy)"),
                        new Server().url("http://localhost:8080").description("Local backend")
                ))
                .components(new Components()
                        .addSecuritySchemes("cookieAuth", cookieAuth)
                        .addSecuritySchemes("bearerAuth", bearerAuth)
                        .addSecuritySchemes("clientBasic", new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("basic"))
                        .addSecuritySchemes("oauth2", oauth2));
    }
}
