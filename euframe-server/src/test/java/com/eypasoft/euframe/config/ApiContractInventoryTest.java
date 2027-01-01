package com.eypasoft.euframe.config;

import com.eypasoft.euframe.ApplicationHttpTestSupport;
import com.eypasoft.euframe.common.response.ApiData;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Pins every business method/path and independently checks the downloadable external OpenAPI specification. */
class ApiContractInventoryTest extends ApplicationHttpTestSupport {
    private static final String SCHEMA_REF_PREFIX = "#/components/schemas/";

    private final RequestMappingHandlerMapping mappings;
    private final HttpClient http = HttpClient.newHttpClient();
    @LocalServerPort private int serverPort;

    @Autowired
    ApiContractInventoryTest(@Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings) {
        this.mappings = mappings;
    }

    @Test
    void businessRoutesMatchTheReviewedInventory() throws Exception {
        var rows = new TreeSet<String>();
        Set<String> expectedOpenOperations = new TreeSet<>();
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
                    var httpVerb = HttpMethod.valueOf(verb.name());
                    if (!path.startsWith("/api/v1/")) {
                        assertThat(httpVerb.name() + " " + path).as("unversioned protocol entry").isIn(
                                "GET /oauth/qq/callback",
                                "GET /api/commerce/payments/epay/notify", "POST /api/commerce/payments/epay/notify",
                                "POST /api/oauth/token", "POST /api/oauth/revoke");
                    }
                    String audience = ApiDocumentationGroups.audience(path);
                    String access = ApiDocumentationGroups.urlAccess(path, httpVerb);
                    var guard = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
                    if (guard == null) guard = AnnotatedElementUtils.findMergedAnnotation(type, PreAuthorize.class);
                    rows.add(String.join("\t", path, httpVerb.name(), audience, access, guard == null ? "-" : guard.value(),
                            type.getName() + "#" + method.getName(), successContract(path, httpVerb, method)));
                    if (ApiDocumentationGroups.isDocumentedInPublicSpec(path)) {
                        expectedOpenOperations.add(httpVerb.name() + " " + path);
                    }
                }
            }
        }

        Path baseline = Path.of("..", "doc", "api", "operations.tsv");
        Path publicSpecFile = Path.of("..", "doc", "api", "public-v1.openapi.json");
        String contents = "path\tmethod\taudience\turl_policy\tmethod_guard\thandler\tsuccess_status\tsuccess_body\n"
                + String.join("\n", rows) + "\n";

        var mapper = JsonMapper.builder().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
        if (Boolean.getBoolean("euframe.api.update-contract")) {
            Files.createDirectories(baseline.getParent());
            Files.writeString(baseline, contents, StandardCharsets.UTF_8);
            ObjectNode generatedSpec = buildPublicOpenApiDocument(mapper);
            String formattedJson = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(generatedSpec)
                    .replace("\r\n", "\n") + "\n";
            Files.writeString(publicSpecFile, formattedJson, StandardCharsets.UTF_8);
            Path targetSpec = Path.of("target", "classes", "api", "public-v1.openapi.json");
            if (Files.exists(targetSpec.getParent())) {
                Files.writeString(targetSpec, formattedJson, StandardCharsets.UTF_8);
            }
        }

        assertThat(Files.readAllLines(baseline)).containsExactlyElementsOf(contents.lines().toList());

        JsonNode document;
        try (var stream = new ClassPathResource("api/public-v1.openapi.json").getInputStream()) {
            document = mapper.readTree(stream);
        }
        Set<String> documentedOperations = new TreeSet<>();
        Set<String> operationIds = new HashSet<>();
        Set<String> declaredTags = new HashSet<>();
        document.path("tags").forEach(tag -> declaredTags.add(tag.path("name").asText()));
        assertThat(declaredTags).as("canonical business domain tags").hasSize(OpenApiReferenceMetadata.DOMAINS.size());
        document.path("paths").properties().forEach(route -> route.getValue().properties().forEach(operation -> {
            String key = operation.getKey().toUpperCase(Locale.ROOT) + " " + route.getKey();
            documentedOperations.add(key);
            assertThat(operationIds.add(operation.getValue().path("operationId").asText()))
                    .as("unique operationId for %s", key).isTrue();
            String summary = operation.getValue().path("summary").asText();
            assertThat(summary).as("curated summary for %s", key).isNotBlank().doesNotContain(" [");
            String tagName = operation.getValue().path("tags").path(0).asText();
            assertThat(declaredTags).as("declared tag for %s", key).contains(tagName);
            assertThat(operation.getValue().toString()).doesNotContain("cookieAuth");
        }));
        assertThat(documentedOperations).isEqualTo(expectedOpenOperations);
        assertThat(documentedOperations).doesNotContain(
                "GET /api/v1/admin/users",
                "GET /api/v1/me/applications",
                "GET /api/v1/me/tokens",
                "PUT /api/v1/me/password",
                "POST /api/v1/auth/login");
        assertThat(documentedOperations).contains(
                "POST /api/oauth/token",
                "POST /api/oauth/revoke",
                "GET /api/v1/me/profile",
                "GET /api/v1/content/feed",
                "GET /api/v1/content/taxonomy",
                "GET /api/v1/recommendations");
        assertThat(document.at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        assertThat(document.at("/components/securitySchemes/oauth2/flows/authorizationCode/scopes").properties())
                .extracting(Map.Entry::getKey).containsExactlyElementsOf(List.of("site:user"));
    }

    private ObjectNode buildPublicOpenApiDocument(ObjectMapper mapper) throws Exception {
        JsonNode site = fetchGroupSpec(mapper, "/v3/api-docs/site");
        JsonNode protocols = fetchGroupSpec(mapper, "/v3/api-docs/protocols");

        ObjectNode root = mapper.createObjectNode();
        root.put("openapi", site.path("openapi").asText("3.0.1"));
        ObjectNode info = root.putObject("info");
        info.put("title", "EUFrame Community Open API");
        info.put("version", "1.1.0");
        info.put("description", "EUFrame NEXT 开放业务接口与 OAuth 2.0 认证协议规范。"
                + "覆盖全站非管理后台业务能力，支持个人访问令牌（PAT）与 OAuth 2.0 授权码 + PKCE（S256）接入。所有响应均携带 X-Request-ID。");

        ArrayNode servers = root.putArray("servers");
        servers.addObject().put("url", "/");

        ArrayNode tagsNode = root.putArray("tags");
        for (OpenApiReferenceMetadata.DomainGroup domain : OpenApiReferenceMetadata.DOMAINS) {
            ObjectNode tagObject = tagsNode.addObject();
            tagObject.put("name", domain.title());
            tagObject.put("description", domain.description());
            tagObject.put("x-domain", domain.key());
        }

        Map<String, ObjectNode> sortedPaths = new TreeMap<>();
        Map<String, JsonNode> allSchemas = new TreeMap<>();
        collectSchemas(site, allSchemas);
        collectSchemas(protocols, allSchemas);

        collectPublicPaths(mapper, site, sortedPaths);
        collectPublicPaths(mapper, protocols, sortedPaths);

        ObjectNode pathsNode = root.putObject("paths");
        sortedPaths.forEach(pathsNode::set);

        Set<String> reachableSchemas = findReachableSchemas(pathsNode, allSchemas);
        ObjectNode components = root.putObject("components");
        ObjectNode securitySchemes = components.putObject("securitySchemes");
        JsonNode sourceSchemes = site.at("/components/securitySchemes");
        for (String schemeName : List.of("bearerAuth", "clientBasic", "oauth2")) {
            if (sourceSchemes.has(schemeName)) {
                securitySchemes.set(schemeName, sourceSchemes.get(schemeName).deepCopy());
            }
        }
        ObjectNode schemasNode = components.putObject("schemas");
        for (String schemaName : new TreeSet<>(reachableSchemas)) {
            JsonNode schema = allSchemas.get(schemaName);
            if (schema != null) schemasNode.set(schemaName, schema.deepCopy());
        }
        return root;
    }

    private JsonNode fetchGroupSpec(ObjectMapper mapper, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + path)).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return mapper.readTree(response.body());
    }

    private static void collectSchemas(JsonNode source, Map<String, JsonNode> target) {
        source.at("/components/schemas").properties().forEach(entry -> target.putIfAbsent(entry.getKey(), entry.getValue()));
    }

    private static void collectPublicPaths(ObjectMapper mapper, JsonNode source, Map<String, ObjectNode> target) {
        source.path("paths").properties().forEach(route -> {
            String path = route.getKey();
            if (!ApiDocumentationGroups.isDocumentedInPublicSpec(path)) return;
            ObjectNode item = target.computeIfAbsent(path, ignored -> mapper.createObjectNode());
            Map<String, JsonNode> operations = new TreeMap<>();
            route.getValue().properties().forEach(op -> operations.put(op.getKey(), sanitizePublicOperation(mapper, op.getValue())));
            operations.forEach(item::set);
        });
    }

    private static JsonNode sanitizePublicOperation(ObjectMapper mapper, JsonNode rawOperation) {
        ObjectNode copy = (ObjectNode) rawOperation.deepCopy();
        JsonNode security = copy.get("security");
        if (security != null && security.isArray()) {
            ArrayNode filtered = mapper.createArrayNode();
            for (JsonNode requirement : security) {
                if (!requirement.has("cookieAuth")) {
                    filtered.add(requirement);
                }
            }
            copy.set("security", filtered);
        }
        return copy;
    }

    private static Set<String> findReachableSchemas(JsonNode pathsNode, Map<String, JsonNode> allSchemas) {
        Set<String> visited = new HashSet<>();
        Deque<JsonNode> queue = new ArrayDeque<>();
        queue.add(pathsNode);
        while (!queue.isEmpty()) {
            JsonNode current = queue.poll();
            if (current == null) continue;
            if (current.isObject()) {
                JsonNode ref = current.get("$ref");
                if (ref != null && ref.isTextual() && ref.asText().startsWith(SCHEMA_REF_PREFIX)) {
                    String schemaName = ref.asText().substring(SCHEMA_REF_PREFIX.length());
                    if (visited.add(schemaName) && allSchemas.containsKey(schemaName)) {
                        queue.add(allSchemas.get(schemaName));
                    }
                }
                current.properties().forEach(entry -> queue.add(entry.getValue()));
            } else if (current.isArray()) {
                current.forEach(queue::add);
            }
        }
        return visited;
    }

    private static String successContract(String path, HttpMethod verb, Method handler) {
        if (path.equals("/api/v1/media/{assetId}/content")) return "200,204,206,304,307\tmedia";
        if (path.equals("/api/v1/content/articles/{articleId}/export")) return "200\tfile";
        if (path.equals("/api/commerce/payments/epay/notify")) return "200\ttext";
        if (path.equals("/api/v1/commerce/payments/launch/{ticket}")) return "200\thtml";
        if (path.equals("/api/oauth/token")) return "200\toauth-token";
        if (path.equals("/api/v1/openapi.json")) return "200\topenapi";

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
