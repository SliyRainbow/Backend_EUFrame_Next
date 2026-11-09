package com.eypasoft.euframe.content.application.query;

import java.time.Instant;

/** Framework-neutral projections for official documentation and its catalog. */
public final class DocumentationView {
    private DocumentationView() { }

    public enum Status { DRAFT, PUBLISHED, ARCHIVED }

    public record Category(String id, String slug, String title, String description, int position, long version) { }

    public record Summary(String id, String categoryId, String categoryTitle, String slug, String title,
                          String summary, Status status, int position, long version, Instant updatedAt) { }

    public record Detail(String id, String categoryId, String categoryTitle, String slug, String title,
                         String summary, String bodyHtml, Status status, int position, long version,
                         Instant updatedAt, Instant publishedAt) { }

    public record Write(long categoryId, String slug, String title, String summary, String bodyHtml,
                        Status status, int position, long version) { }

    public record CategoryWrite(String slug, String title, String description, int position, long version) { }
}
