package com.eypasoft.euframe.common.model;

/** Public author card shared by content, forum and comments; excludes private account data and credentials. */
public record AuthorSummary(long id, String displayName, String avatarUrl, Integer level) {
    public AuthorSummary(long id, String displayName, String avatarUrl) {
        this(id, displayName, avatarUrl, null);
    }
}
