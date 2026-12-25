package com.eypasoft.euframe.testsupport;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** Reads the immutable image references shared with the development and production Compose services. */
public final class MiddlewareImages {
    private static final Properties BASELINE = load();

    public static final String POSTGRES = image("EUFRAME_POSTGRES_IMAGE");
    public static final String REDIS = image("EUFRAME_REDIS_IMAGE");
    public static final String RABBITMQ = image("EUFRAME_RABBITMQ_IMAGE");
    public static final String MEILISEARCH = image("EUFRAME_MEILISEARCH_IMAGE");
    public static final String MINIO_RELEASE = required("EUFRAME_MINIO_RELEASE");
    public static final String MINIO_COMMIT = required("EUFRAME_MINIO_COMMIT");
    public static final String MINIO_BUILD_IMAGE = required("EUFRAME_MINIO_BUILD_IMAGE");

    private MiddlewareImages() { }

    private static Properties load() {
        try (var input = MiddlewareImages.class.getResourceAsStream("/META-INF/euframe/middleware-images.properties")) {
            if (input == null) throw new IllegalStateException("Missing shared middleware image baseline");
            var properties = new Properties();
            properties.load(new InputStreamReader(input, StandardCharsets.UTF_8));
            return properties;
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read the shared middleware image baseline", failure);
        }
    }

    private static String required(String key) {
        String value = BASELINE.getProperty(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing middleware baseline key: " + key);
        return value.strip();
    }

    private static String image(String key) {
        String reference = required(key);
        int digest = reference.indexOf('@');
        if (digest < 0) throw new IllegalStateException("Middleware image must be pinned by digest: " + key);
        int tag = reference.lastIndexOf(':', digest);
        // Testcontainers 2.0 accepts a digest or tag, but treats a combined tag as part of the repository name.
        return tag > reference.lastIndexOf('/', digest)
                ? reference.substring(0, tag) + reference.substring(digest) : reference;
    }
}
