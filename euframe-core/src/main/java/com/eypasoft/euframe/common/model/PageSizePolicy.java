package com.eypasoft.euframe.common.model;

/** Shared default and bounds. Different endpoint workloads retain different maxima. */
public enum PageSizePolicy {
    PUBLIC(50), BACKOFFICE(100);
    public static final int DEFAULT_SIZE = 20;
    private final int maximum;

    PageSizePolicy(int maximum) { this.maximum = maximum; }

    public int resolve(int requested) {
        return requested < 1 ? DEFAULT_SIZE : Math.min(requested, maximum);
    }
}
