package com.eypasoft.euframe.server.exception;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract test ensuring every BusinessException and FailureReason key across all modules
 * has both Chinese and English translations, with zero missing or duplicate keys.
 */
class BusinessExceptionMessageContractTest {
    private static final Pattern MESSAGE_KEY_LITERAL = Pattern.compile("\"([a-z][a-z0-9_]*\\.[a-z0-9_.]+)\"");
    private static final Pattern BUSINESS_EXCEPTION_CALL = Pattern.compile("new\\s+BusinessException\\s*\\(");
    private static final Pattern FAILURE_REASON_CALL = Pattern.compile("new\\s+FailureReason\\s*\\(");
    private static final Pattern INVALID_HELPER_CALL = Pattern.compile("\\binvalid\\s*\\(");
    private static final Pattern NAMED_HELPER_CALL = Pattern.compile(
            "(?:CommerceTextRules|EnumQueryParams|DeveloperNameRules|ThemeValues|AuthenticatedPrincipals)\\.\\w+\\s*\\(");
    private static final Pattern CJK_CHARACTER = Pattern.compile("[\\u4E00-\\u9FFF\\u3000-\\u303F\\uFF00-\\uFFEF]");
    private static final Set<String> DOMAIN_HELPER_FILES = Set.of(
            "UnavailableReason.java",
            "ProductImageAccessAdapter.java",
            "ProductMediaAssetService.java",
            "ProductMedia.java",
            "SkuPricing.java",
            "ShippingPolicy.java",
            "SpendDiscount.java",
            "SensitiveWordMatcher.java");
    private static final List<String> IGNORED_KEY_PREFIXES = List.of(
            "com.", "org.", "java.", "jakarta.", "spring.", "euframe.");

    @AfterEach
    void clearLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void messageBundlesHaveNoDuplicateKeysAndStayInParity() throws IOException {
        Path root = resolveRepoRoot();
        Bundle zh = loadBundle(root.resolve("euframe-server/src/main/resources/i18n/messages.properties"));
        Bundle en = loadBundle(root.resolve("euframe-server/src/main/resources/i18n/messages_en.properties"));

        assertThat(zh.duplicates()).as("Duplicate keys in messages.properties").isEmpty();
        assertThat(en.duplicates()).as("Duplicate keys in messages_en.properties").isEmpty();
        assertThat(en.entries().keySet())
                .as("messages_en.properties and messages.properties must define the exact same keys")
                .containsExactlyInAnyOrderElementsOf(zh.entries().keySet());

        List<String> blankZh = zh.entries().entrySet().stream()
                .filter(entry -> entry.getValue().isBlank())
                .map(Map.Entry::getKey)
                .toList();
        List<String> blankEn = en.entries().entrySet().stream()
                .filter(entry -> entry.getValue().isBlank())
                .map(Map.Entry::getKey)
                .toList();
        List<String> cjkInEn = en.entries().entrySet().stream()
                .filter(entry -> CJK_CHARACTER.matcher(entry.getValue()).find())
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .toList();

        assertThat(blankZh).as("Blank values in messages.properties").isEmpty();
        assertThat(blankEn).as("Blank values in messages_en.properties").isEmpty();
        assertThat(cjkInEn).as("CJK characters found in messages_en.properties").isEmpty();
    }

    @Test
    void everyBusinessExceptionKeyExistsInChineseAndEnglishMessageBundles() throws IOException {
        Path root = resolveRepoRoot();
        Bundle zh = loadBundle(root.resolve("euframe-server/src/main/resources/i18n/messages.properties"));
        Bundle en = loadBundle(root.resolve("euframe-server/src/main/resources/i18n/messages_en.properties"));

        Set<String> codeKeys = scanBusinessExceptionKeys(root);
        assertThat(codeKeys.size())
                .as("Expected scanner to discover all BusinessException keys across euframe-*/src/main/java")
                .isGreaterThanOrEqualTo(350);

        List<String> missingInZh = codeKeys.stream()
                .filter(key -> !zh.entries().containsKey(key))
                .toList();
        List<String> missingInEn = codeKeys.stream()
                .filter(key -> !en.entries().containsKey(key))
                .toList();

        assertThat(missingInZh).as("BusinessException keys missing from messages.properties").isEmpty();
        assertThat(missingInEn).as("BusinessException keys missing from messages_en.properties").isEmpty();

        LocaleContextHolder.setLocale(Locale.US);
        List<String> unresolvedInEnglish = new ArrayList<>();
        for (String key : codeKeys) {
            String resolved = ApiMessages.resolve(key, new Object[0], "__MISSING__");
            if ("__MISSING__".equals(resolved) || CJK_CHARACTER.matcher(resolved).find()) {
                unresolvedInEnglish.add(key + " -> " + resolved);
            }
        }
        assertThat(unresolvedInEnglish)
                .as("All BusinessException keys must resolve to English under Locale.US")
                .isEmpty();
    }

    private static Path resolveRepoRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        if (Files.isDirectory(current.resolve("euframe-server"))) {
            return current;
        }
        Path parent = current.getParent();
        if (parent != null && Files.isDirectory(parent.resolve("euframe-server"))) {
            return parent;
        }
        throw new IllegalStateException("Could not locate repository root from " + current);
    }

    private static Bundle loadBundle(Path path) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        List<String> duplicates = new ArrayList<>();
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        for (int index = 0; index < lines.size(); index++) {
            String trimmed = lines.get(index).trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
                continue;
            }
            int separator = trimmed.indexOf('=');
            if (separator <= 0) {
                continue;
            }
            String key = trimmed.substring(0, separator).trim();
            String value = trimmed.substring(separator + 1).trim();
            if (entries.containsKey(key)) {
                duplicates.add(key + " (line " + (index + 1) + ")");
            } else {
                entries.put(key, value);
            }
        }
        return new Bundle(entries, duplicates);
    }

    private static Set<String> scanBusinessExceptionKeys(Path root) throws IOException {
        Set<String> keys = new TreeSet<>();
        try (var modules = Files.list(root)) {
            List<Path> moduleDirs = modules
                    .filter(Files::isDirectory)
                    .filter(path -> path.getFileName().toString().startsWith("euframe-"))
                    .toList();
            for (Path moduleDir : moduleDirs) {
                Path javaRoot = moduleDir.resolve("src/main/java");
                if (!Files.isDirectory(javaRoot)) {
                    continue;
                }
                try (var walk = Files.walk(javaRoot)) {
                    List<Path> javaFiles = walk
                            .filter(Files::isRegularFile)
                            .filter(path -> path.getFileName().toString().endsWith(".java"))
                            .toList();
                    for (Path javaFile : javaFiles) {
                        extractKeysFromFile(javaFile, keys);
                    }
                }
            }
        }
        return keys;
    }

    private static void extractKeysFromFile(Path javaFile, Set<String> keys) throws IOException {
        String content = Files.readString(javaFile, StandardCharsets.UTF_8);

        for (String callArgs : extractCallArguments(content, BUSINESS_EXCEPTION_CALL)) {
            List<String> args = splitTopLevelArguments(callArgs);
            if (args.size() >= 3) {
                addLiteralKey(args.get(1), keys);
            }
        }
        for (String callArgs : extractCallArguments(content, FAILURE_REASON_CALL)) {
            List<String> args = splitTopLevelArguments(callArgs);
            if (args.size() == 2) {
                addLiteralKey(args.get(1), keys);
            }
        }
        for (String callArgs : extractCallArguments(content, INVALID_HELPER_CALL)) {
            List<String> args = splitTopLevelArguments(callArgs);
            if (args.size() == 2) {
                addLiteralKey(args.get(0), keys);
            }
        }
        for (String callArgs : extractCallArguments(content, NAMED_HELPER_CALL)) {
            for (String arg : splitTopLevelArguments(callArgs)) {
                addLiteralKey(arg, keys);
            }
        }
        if (DOMAIN_HELPER_FILES.contains(javaFile.getFileName().toString())) {
            Matcher matcher = MESSAGE_KEY_LITERAL.matcher(content);
            while (matcher.find()) {
                String candidate = matcher.group(1);
                if (IGNORED_KEY_PREFIXES.stream().noneMatch(candidate::startsWith)) {
                    keys.add(candidate);
                }
            }
        }
    }

    private static void addLiteralKey(String expression, Set<String> keys) {
        Matcher matcher = MESSAGE_KEY_LITERAL.matcher(expression.trim());
        if (matcher.matches()) {
            keys.add(matcher.group(1));
        }
    }

    private static List<String> extractCallArguments(String content, Pattern pattern) {
        List<String> results = new ArrayList<>();
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            int start = matcher.end();
            int depth = 1;
            boolean inString = false;
            boolean inChar = false;
            boolean escaped = false;
            int i = start;
            while (i < content.length() && depth > 0) {
                char c = content.charAt(i);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (inString) {
                    if (c == '"') inString = false;
                } else if (inChar) {
                    if (c == '\'') inChar = false;
                } else if (c == '"') {
                    inString = true;
                } else if (c == '\'') {
                    inChar = true;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                }
                i++;
            }
            if (depth == 0) {
                results.add(content.substring(start, i - 1));
            }
        }
        return results;
    }

    private static List<String> splitTopLevelArguments(String raw) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        boolean inString = false;
        boolean inChar = false;
        boolean escaped = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (escaped) {
                current.append(c);
                escaped = false;
            } else if (c == '\\') {
                current.append(c);
                escaped = true;
            } else if (inString) {
                current.append(c);
                if (c == '"') inString = false;
            } else if (inChar) {
                current.append(c);
                if (c == '\'') inChar = false;
            } else if (c == '"') {
                inString = true;
                current.append(c);
            } else if (c == '\'') {
                inChar = true;
                current.append(c);
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
                current.append(c);
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
                current.append(c);
            } else if (c == ',' && depth == 0) {
                args.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            args.add(current.toString().trim());
        }
        return args;
    }

    private record Bundle(Map<String, String> entries, List<String> duplicates) { }
}
