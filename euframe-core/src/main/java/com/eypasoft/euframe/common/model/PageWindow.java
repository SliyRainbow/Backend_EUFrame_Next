package com.eypasoft.euframe.common.model;

/** Framework-neutral, zero-based page request. Ordering belongs to the use case. */
public record PageWindow(int number, int size) {
    public PageWindow {
        if (number < 0 || size < 1) throw new IllegalArgumentException("Invalid page window");
    }

    public long offset() { return OffsetPaginationPolicy.requireBounded((long) number * size); }
}
