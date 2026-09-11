package com.eypasoft.euframe;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Loads repository-local development defaults without depending on the process working directory.
 * Operating-system environment variables, JVM properties and command-line arguments retain higher
 * Spring precedence because these values are registered only as application defaults.
 */
final class LocalEnvironmentDefaults {

    private static final Pattern KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]*");
    private static final int MAX_PARENT_DEPTH = 8;

    private LocalEnvironmentDefaults() {
    }

    static Map<String, Object> load(Class<?> anchor) {
        String explicitPath = firstNonBlank(
                System.getProperty("euframe.env-file"),
                System.getenv("EUFRAME_ENV_FILE")
        );
        if (explicitPath != null) {
            return read(Path.of(explicitPath).toAbsolutePath().normalize());
        }

        Path userDirectory = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        List<Path> startingPoints = new ArrayList<>();
        startingPoints.add(userDirectory);
        codeLocation(anchor).ifPresent(startingPoints::add);
        startingPoints.addAll(classPathLocations());
        return findWorkspaceEnvironment(startingPoints)
                .map(LocalEnvironmentDefaults::read)
                .orElseGet(Map::of);
    }

    static Optional<Path> findWorkspaceEnvironment(List<Path> startingPoints) {
        for (Path startingPoint : startingPoints) {
            Path current = Files.isDirectory(startingPoint) ? startingPoint : startingPoint.getParent();
            for (int depth = 0; current != null && depth <= MAX_PARENT_DEPTH; depth++) {
                Path environmentFile = current.resolve(".env");
                if (Files.isRegularFile(environmentFile) && isRecognizedWorkspace(current)) {
                    return Optional.of(environmentFile.toAbsolutePath().normalize());
                }
                current = current.getParent();
            }
        }
        return Optional.empty();
    }

    private static boolean isRecognizedWorkspace(Path directory) {
        // Keep the legacy marker for the repository layout used by existing tests and CI.
        if (Files.isRegularFile(directory.resolve(".env.example"))
                && Files.isRegularFile(directory.resolve("docker-compose.yml"))) {
            return true;
        }

        // The local workspace may intentionally keep only the real .env file. The paired
        // backend/frontend roots are an explicit EUFrame marker and avoid loading arbitrary
        // .env files when a packaged jar is launched from an unrelated directory.
        if (Files.isDirectory(directory.resolve("[Backend]euframe-community"))
                && Files.isDirectory(directory.resolve("[Frontend]euframe-community"))) {
            return true;
        }

        // Also recognize a self-contained backend reactor copied without the frontend.
        return Files.isDirectory(directory.resolve("euframe-server"))
                && Files.isDirectory(directory.resolve("euframe-core"));
    }

    static Map<String, Object> read(Path environmentFile) {
        if (!Files.isRegularFile(environmentFile)) {
            return Map.of();
        }
        try {
            Map<String, Object> values = new LinkedHashMap<>();
            for (String sourceLine : Files.readAllLines(environmentFile, StandardCharsets.UTF_8)) {
                String line = sourceLine.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                if (line.startsWith("export ")) {
                    line = line.substring("export ".length()).trim();
                }
                int separator = line.indexOf('=');
                if (separator <= 0) {
                    continue;
                }
                String key = line.substring(0, separator).trim();
                if (!KEY.matcher(key).matches()) {
                    continue;
                }
                values.put(key, unwrapQuotedValue(line.substring(separator + 1).trim()));
            }
            return Map.copyOf(values);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to read the configured EUFrame environment file", exception);
        }
    }

    private static Optional<Path> codeLocation(Class<?> anchor) {
        try {
            URL location = anchor.getProtectionDomain().getCodeSource().getLocation();
            if (!"file".equalsIgnoreCase(location.getProtocol())) {
                return Optional.empty();
            }
            return Optional.of(Path.of(location.toURI()).toAbsolutePath().normalize());
        } catch (NullPointerException | URISyntaxException | InvalidPathException exception) {
            return Optional.empty();
        }
    }

    private static List<Path> classPathLocations() {
        List<Path> locations = new ArrayList<>();
        String classPath = System.getProperty("java.class.path", "");
        for (String entry : classPath.split(Pattern.quote(System.getProperty("path.separator")))) {
            if (entry.isBlank()) {
                continue;
            }
            try {
                locations.add(Path.of(entry).toAbsolutePath().normalize());
            } catch (InvalidPathException ignored) {
                // A non-filesystem classpath entry cannot contain the local workspace .env file.
            }
        }
        return locations;
    }

    private static String unwrapQuotedValue(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '\'' && last == '\'') || (first == '"' && last == '"')) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        if (second != null && !second.isBlank()) {
            return second;
        }
        return null;
    }
}
