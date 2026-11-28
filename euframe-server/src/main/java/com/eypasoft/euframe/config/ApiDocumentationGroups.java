package com.eypasoft.euframe.config;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import com.eypasoft.euframe.common.exception.ApiProblem;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.ArrayList;
import java.util.List;

/** First-party documentation follows the registered operations and the ordered Spring Security URL policy. */
@Configuration
public class ApiDocumentationGroups {
    @Bean
    GroupedOpenApi siteApi() {
        return GroupedOpenApi.builder().group("site").pathsToMatch("/api/**")
                .pathsToExclude("/api/v1/admin/**", "/api/oauth/**", "/api/commerce/payments/epay/notify", "/oauth/qq/callback").build();
    }

    @Bean
    GroupedOpenApi operationsApi() {
        return GroupedOpenApi.builder().group("operations").pathsToMatch("/api/v1/admin/**").build();
    }

    @Bean
    GroupedOpenApi protocolApi() {
        return GroupedOpenApi.builder().group("protocols").pathsToMatch("/api/oauth/**",
                "/api/commerce/payments/epay/notify", "/oauth/qq/callback").build();
    }

    @Bean
    GlobalOperationCustomizer operationIdentity() {
        return (operation, handler) -> {
            String owner = handler.getBeanType().getSimpleName().replaceFirst("Controller$", "");
            operation.setOperationId(owner + "_" + handler.getMethod().getName());
            var guard = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), PreAuthorize.class);
            if (guard == null) guard = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), PreAuthorize.class);
            if (guard != null) operation.addExtension("x-method-authorization", guard.value());
            return operation;
        };
    }

    @Bean
    GlobalOpenApiCustomizer operationAccess() {
        return api -> {
            if (api.getPaths() == null) return;
            ModelConverters.getInstance().read(ApiProblem.class).forEach(api.getComponents()::addSchemas);
            api.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
                describe(path, HttpMethod.valueOf(method.name()), operation);
                describeResourceResponses(path, method.name(), operation);
                if (path.startsWith("/api/v1/") && operation.getResponses() != null && !path.equals("/api/v1/openapi.json")) {
                    operation.getResponses().putIfAbsent("default", new ApiResponse().description("Unsuccessful request")
                            .content(new Content().addMediaType("application/problem+json",
                                    new MediaType().schema(new Schema<>().$ref("#/components/schemas/ApiProblem")))));
                }
            }));
        };
    }

    private static void describeResourceResponses(String path, String method, Operation operation) {
        var responses = operation.getResponses();
        if (responses == null) return;
        if (path.equals("/api/v1/media/{assetId}/content")) {
            var file = new Content().addMediaType("*/*", new MediaType().schema(new StringSchema().format("binary")));
            responses.addApiResponse("200", new ApiResponse().description("Complete file").content(file));
            responses.addApiResponse("206", new ApiResponse().description("Requested byte range").content(file)
                    .addHeaderObject("Content-Range", new Header().schema(new StringSchema())));
            responses.addApiResponse("204", new ApiResponse().description("Empty file"));
            responses.addApiResponse("304", new ApiResponse().description("Cached file is current"));
            responses.addApiResponse("307", new ApiResponse().description("Authorized storage destination")
                    .addHeaderObject("Location", new Header().schema(new StringSchema().format("uri-reference"))));
        }
        var empty = responses.get("204");
        if (empty != null) empty.setContent(null);
        if (method.equals("POST") && (path.equals("/api/v1/content/articles") || path.equals("/api/v1/media/uploads"))) {
            var replay = responses.get("200");
            if (replay != null) {
                replay.setDescription("Existing result for the same idempotency key");
                responses.addApiResponse("201", new ApiResponse().description("Resource created").content(replay.getContent())
                        .addHeaderObject("Location", new Header()
                                .schema(new StringSchema().format("uri-reference"))));
            }
        }
    }

    static String audience(String path) {
        if (path.equals("/api/v1/articles") || path.equals("/api/v1/articles/{articleId}") || path.equals("/api/v1/taxonomy")) return "catalog";
        if (path.equals("/api/commerce/payments/epay/notify") || path.equals("/oauth/qq/callback")) return "provider-callback";
        if (path.startsWith("/api/v1/admin/")) return "operations";
        if (path.startsWith("/api/v1/commerce/merchant/") || path.startsWith("/api/v1/commerce/merchants/applications")) return "merchant";
        if (path.startsWith("/api/v1/me/applications")) return "developer-console";
        if (path.startsWith("/api/oauth/") || path.startsWith("/api/v1/auth/")) return "authorization";
        if (path.equals("/api/v1/openapi.json")) return "specification";
        return "first-party";
    }

    static String urlAccess(String path, HttpMethod method) {
        if ("catalog".equals(audience(path))) return "USER_OR_CATALOG_TOKEN";
        if (path.startsWith("/api/v1/me/applications")) return "WEB_USER";
        if (path.startsWith("/api/v1/me/") || path.equals("/api/v1/checkouts")) return "USER";
        if (path.startsWith("/api/oauth/") || path.startsWith("/api/v1/auth/native/sessions") || path.equals("/api/v1/openapi.json")) return "PROTOCOL_ENTRY";
        var access = BusinessApiAccess.forOperation(method, path);
        return access == null ? "DENY" : access.name();
    }

    private static void describe(String path, HttpMethod method, Operation operation) {
        operation.addExtension("x-audience", audience(path));
        operation.addExtension("x-url-access", urlAccess(path, method));
        operation.addExtension("x-api-contract", path.startsWith("/api/v1/") ? "v1" : "protocol");
        if (path.equals("/api/oauth/token") || path.equals("/api/oauth/revoke")) {
            operation.setSecurity(List.of(new SecurityRequirement().addList("clientBasic")));
            operation.setDescription("Registered confidential applications authenticate with HTTP Basic.");
            return;
        }
        if (path.equals("/api/commerce/payments/epay/notify")) {
            operation.setSecurity(List.of());
            operation.addExtension("x-channel-authentication", "epay-signature");
            return;
        }
        boolean catalog = "catalog".equals(audience(path));
        var gate = BusinessApiAccess.forOperation(method, path);
        boolean methodGuard = operation.getExtensions().containsKey("x-method-authorization");
        boolean publicEntry = path.equals("/api/v1/openapi.json") || path.startsWith("/api/v1/auth/native/sessions")
                || gate == BusinessApiAccess.Access.PUBLIC && !methodGuard;
        if (publicEntry) {
            operation.setSecurity(List.of());
        } else {
            var options = new ArrayList<SecurityRequirement>();
            options.add(new SecurityRequirement().addList("cookieAuth"));
            if (!path.startsWith("/api/v1/admin/") && !path.startsWith("/api/v1/me/applications")) {
                options.add(new SecurityRequirement().addList("bearerAuth"));
            }
            if (catalog) options.add(new SecurityRequirement().addList("catalogOAuth", "catalog:read"));
            operation.setSecurity(options);
        }
    }
}
