package com.eypasoft.euframe.config;

import com.eypasoft.euframe.ApplicationHttpTestSupport;
import com.eypasoft.euframe.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.util.ClassUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Pins every business method/path and independently checks the downloadable external specification. */
class ApiContractInventoryTest extends ApplicationHttpTestSupport {
    private final RequestMappingHandlerMapping mappings;

    @Autowired
    ApiContractInventoryTest(@Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings) {
        this.mappings = mappings;
    }

    @Test
    void businessRoutesMatchTheReviewedInventory() throws Exception {
        var rows = new TreeSet<String>();
        Set<String> publicPaths = new TreeSet<>();
        for (var entry : mappings.getHandlerMethods().entrySet()) {
            var info = entry.getKey();
            var method = entry.getValue().getMethod();
            var type = ClassUtils.getUserClass(entry.getValue().getBeanType());
            if (!type.getPackageName().startsWith("com.eypasoft.euframe.")) continue;
            assertThat(info.getPatternValues()).as("one canonical path per handler").hasSize(1);
            for (String path : info.getPatternValues()) {
                if (!path.startsWith("/api/") && !path.equals("/oauth/qq/callback")) continue;
                for (String segment : path.split("/")) {
                    if (!segment.isEmpty() && !segment.startsWith("{") && !segment.equals("openapi.json")) {
                        assertThat(segment).as("canonical resource segment in %s", path).matches("[a-z][a-z0-9]*");
                    }
                }
                for (var verb : info.getMethodsCondition().getMethods()) {
                    var http = HttpMethod.valueOf(verb.name());
                    if (!path.startsWith("/api/v1/")) {
                        assertThat(http.name() + " " + path).as("unversioned protocol entry").isIn(
                                "GET /oauth/qq/callback",
                                "GET /api/commerce/payments/epay/notify", "POST /api/commerce/payments/epay/notify",
                                "POST /api/oauth/token", "POST /api/oauth/revoke");
                    }
                    String audience = ApiDocumentationGroups.audience(path);
                    String access = ApiDocumentationGroups.urlAccess(path, http);
                    var guard = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
                    if (guard == null) guard = AnnotatedElementUtils.findMergedAnnotation(type, PreAuthorize.class);
                    rows.add(String.join("\t", path, http.name(), audience, access, guard == null ? "-" : guard.value(),
                            type.getName() + "#" + method.getName(), successContract(path, http, method)));
                    var probe = new MockHttpServletRequest(http.name(), path.replaceAll("\\{[^}]+}", "1"));
                    assertThat(CatalogAccessFilter.isResource(probe)).as("%s %s", http, path).isEqualTo("catalog".equals(audience));
                    if ("catalog".equals(audience)) publicPaths.add(http.name() + " " + path);
                }
            }
        }
        Path baseline = Path.of("..", "doc", "api", "operations.tsv");
        String contents = "path\tmethod\taudience\turl_policy\tmethod_guard\thandler\tsuccess_status\tsuccess_body\n" + String.join("\n", rows) + "\n";
        if (Boolean.getBoolean("euframe.api.update-contract")) {
            Files.createDirectories(baseline.getParent());
            Files.writeString(baseline, contents, StandardCharsets.UTF_8);
        }
        assertThat(Files.readAllLines(baseline)).containsExactlyElementsOf(contents.lines().toList());
        var mapper = new ObjectMapper();
        JsonNode document;
        try (var stream = new ClassPathResource("api/public-v1.openapi.json").getInputStream()) { document = mapper.readTree(stream); }
        Set<String> paths = new TreeSet<>();
        Set<String> ids = new HashSet<>();
        document.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
            paths.add(operation.getKey().toUpperCase(java.util.Locale.ROOT) + " /api/v1" + entry.getKey());
            assertThat(ids.add(operation.getValue().path("operationId").asText())).isTrue();
            assertThat(operation.getValue().path("responses").has("200")).isTrue();
        }));
        assertThat(paths).isEqualTo(publicPaths);
        assertThat(publicPaths).hasSize(3);
        assertThat(document.at("/components/securitySchemes/application/flows/clientCredentials/scopes").properties())
                .extracting(java.util.Map.Entry::getKey).containsExactlyElementsOf(List.of("catalog:read"));
    }

    private static String successContract(String path, HttpMethod verb, Method handler) {
        if (path.equals("/api/v1/media/{assetId}/content")) return "200,204,206,304,307\tmedia";
        if (path.equals("/api/v1/content/articles/{articleId}/export")) return "200\tfile";
        if (path.equals("/api/commerce/payments/epay/notify")) return "200\ttext";
        if (path.equals("/api/oauth/token")) return "200\toauth-token";
        if (path.equals("/api/v1/openapi.json")) return "200\topenapi";
        if (path.equals("/api/v1/articles")) return "200\tdata-page";

        var annotation = AnnotatedElementUtils.findMergedAnnotation(handler, ResponseStatus.class);
        String status = annotation == null ? "200" : Integer.toString(annotation.code().value());
        var body = handler.getGenericReturnType();
        if (body instanceof ParameterizedType entity && entity.getRawType() == ResponseEntity.class) {
            body = entity.getActualTypeArguments()[0];
        }
        if (body == void.class || body == Void.class) {
            if (status.equals("302")) return "302\tredirect";
            if (!path.equals("/api/oauth/revoke")) assertThat(status).as("bodyless command %s", path).isEqualTo("204");
            return status + "\tempty";
        }
        assertThat(body).as("resource representation %s", path).isInstanceOf(ParameterizedType.class);
        var resource = (ParameterizedType) body;
        assertThat(resource.getRawType()).isEqualTo(ApiData.class);
        assertThat(resource.getActualTypeArguments()[0]).as("empty commands use 204").isNotEqualTo(Void.class);
        if (verb == HttpMethod.POST && (path.equals("/api/v1/content/articles") || path.equals("/api/v1/media/uploads"))) {
            status = "200,201";
        }
        return status + "\tdata";
    }
}
