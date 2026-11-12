package com.eypasoft.euframe.user.growth.application.query;

/** Read-only account summary used by profile and administration queries. */
public record GrowthAccountSnapshot(int level, long experience) {
    public static GrowthAccountSnapshot empty() { return new GrowthAccountSnapshot(1, 0L); }
}
