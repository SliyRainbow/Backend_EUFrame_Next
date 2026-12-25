package com.eypasoft.euframe.architecture;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The reviewed module contract is independent of the POMs it constrains. */
class MavenModuleBoundariesTest {
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final Set<String> KINDS =
            Set.of("shared", "infrastructure", "contract", "test-support", "business", "composition");

    @Test void reactorAndProductionDependenciesStayInsideTheReviewedContract() throws Exception {
        JsonNode manifest = readManifest();
        assertThat(manifest.path("schemaVersion").asInt()).isEqualTo(1);
        JsonNode modules = manifest.path("modules");
        Set<String> approved = new HashSet<>();
        modules.fieldNames().forEachRemaining(approved::add);
        assertThat(strings(xml(ROOT.resolve("pom.xml")), "/project/modules/module"))
                .containsExactlyInAnyOrderElementsOf(approved);
        try (var directories = Files.list(ROOT)) {
            assertThat(directories.filter(Files::isDirectory)
                    .map(path -> path.getFileName().toString()).filter(name -> name.startsWith("euframe-")).toList())
                    .as("No unregistered or abandoned Maven module directories")
                    .containsExactlyInAnyOrderElementsOf(approved);
        }

        for (String name : approved) {
            assertThat(name).matches("euframe-[a-z]+(?:-[a-z]+)*");
            JsonNode specification = modules.path(name);
            assertThat(KINDS).contains(specification.path("kind").asText());
            Document pom = xml(ROOT.resolve(name).resolve("pom.xml"));
            assertThat(strings(pom, "/project/artifactId")).containsExactly(name);
            Set<String> allowed = new HashSet<>();
            specification.path("allowedProductionDependencies").forEach(value -> allowed.add(value.asText()));
            assertThat(allowed).isSubsetOf(approved).doesNotContain(name);
            NodeList dependencies = nodes(pom, "/project/dependencies/dependency");
            for (int i = 0; i < dependencies.getLength(); i++) {
                var dependency = dependencies.item(i);
                String group = XPathFactory.newInstance().newXPath().evaluate("groupId", dependency);
                String artifact = XPathFactory.newInstance().newXPath().evaluate("artifactId", dependency);
                String scope = XPathFactory.newInstance().newXPath().evaluate("scope", dependency);
                if ("test".equals(scope)) continue;
                if ("com.eypasoft".equals(group)) {
                    assertThat(allowed).as("%s production dependency on %s requires boundary review", name, artifact)
                            .contains(artifact);
                }
                if (!"test-support".equals(specification.path("kind").asText())) {
                    assertThat(isTestInfrastructure(group, artifact))
                            .as("%s must not package test infrastructure %s:%s", name, group, artifact).isFalse();
                }
            }
        }
    }

    @Test void contractArtifactsDoNotAcquireImplementationDependencies() throws Exception {
        JsonNode modules = readManifest().path("modules");
        var entries = modules.fields();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (!"contract".equals(entry.getValue().path("kind").asText())) continue;
            for (JsonNode dependency : entry.getValue().path("allowedProductionDependencies")) {
                assertThat(modules.path(dependency.asText()).path("kind").asText())
                        .as("%s contract dependency", entry.getKey()).isIn("contract", "shared");
            }
        }
    }

    @Test void productionModulesDoNotSplitJavaPackages() throws Exception {
        JsonNode modules = readManifest().path("modules");
        var packageOwners = new java.util.TreeMap<String, Set<String>>();
        modules.fieldNames().forEachRemaining(moduleName -> {
            Path mainJava = ROOT.resolve(moduleName).resolve("src/main/java");
            if (!Files.isDirectory(mainJava)) return;
            try (var stream = Files.walk(mainJava)) {
                stream.filter(path -> Files.isRegularFile(path) && path.toString().endsWith(".java"))
                        .forEach(file -> {
                            String pkg = mainJava.relativize(file.getParent()).toString().replace('\\', '.').replace('/', '.');
                            packageOwners.computeIfAbsent(pkg, ignored -> new java.util.TreeSet<>()).add(moduleName);
                        });
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        var splitPackages = packageOwners.entrySet().stream()
                .filter(entry -> entry.getValue().size() > 1)
                .toList();
        assertThat(splitPackages)
                .as("Each Java package in src/main/java must belong to a single Maven module")
                .isEmpty();
    }

    private static boolean isTestInfrastructure(String group, String artifact) {
        return group.startsWith("org.junit") || group.startsWith("org.mockito")
                || group.equals("org.testcontainers") || group.equals("com.tngtech.archunit")
                || artifact.equals("spring-boot-starter-test") || artifact.equals("euframe-testkit");
    }

    private static JsonNode readManifest() throws Exception {
        try (var input = MavenModuleBoundariesTest.class.getResourceAsStream("/architecture/module-boundaries.json")) {
            if (input == null) throw new IllegalStateException("Missing reviewed module boundary manifest");
            return new ObjectMapper().readTree(input);
        }
    }

    private static Document xml(Path path) throws Exception {
        assertThat(Files.isRegularFile(path)).as("Required module POM %s", path).isTrue();
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(path.toFile());
    }

    private static NodeList nodes(Document document, String expression) throws Exception {
        return (NodeList) XPathFactory.newInstance().newXPath().evaluate(expression, document, XPathConstants.NODESET);
    }

    private static List<String> strings(Document document, String expression) throws Exception {
        NodeList nodes = nodes(document, expression);
        var result = new java.util.ArrayList<String>();
        for (int i = 0; i < nodes.getLength(); i++) result.add(nodes.item(i).getTextContent().trim());
        return result;
    }
}
