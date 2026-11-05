package com.eypasoft.euframe.testsupport;

/** Production-major default; override explicitly for an additional compatibility run. */
public final class PostgresTestImage {
    public static final String NAME = System.getProperty("euframe.test.postgres-image", "postgres:17");

    private PostgresTestImage() { }
}
