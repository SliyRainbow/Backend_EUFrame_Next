package com.eypasoft.euframe.testsupport;

/** Shared Compose baseline; override explicitly for an additional compatibility run. */
public final class PostgresTestImage {
    public static final String NAME = System.getProperty("euframe.test.postgres-image", MiddlewareImages.POSTGRES);

    private PostgresTestImage() { }
}
