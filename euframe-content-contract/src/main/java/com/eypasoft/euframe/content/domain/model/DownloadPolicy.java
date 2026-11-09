package com.eypasoft.euframe.content.domain.model;

import java.util.Set;

/** A work's download permission, independent of playback and the site's rate limits. */
public enum DownloadPolicy {
    ALLOW, DISABLED, SIGNIN, REPLY, PASS;

    public boolean permits(Set<String> grants) {
        return switch (this) {
            case ALLOW -> true;
            case DISABLED -> false;
            case SIGNIN -> grants.contains("signin");
            case REPLY -> grants.contains("reply");
            case PASS -> grants.contains("pass");
        };
    }

    public Set<String> requirements() {
        return switch (this) {
            case SIGNIN -> Set.of("signin");
            case REPLY -> Set.of("reply");
            case PASS -> Set.of("pass");
            default -> Set.of();
        };
    }
}
