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

    /** 将从 1 起算的请求页码和请求大小转换为模块间使用的分页窗口。 */
    public PageWindow fromOneBased(int page, int size) {
        return new PageWindow(Math.max(1, page) - 1, resolve(size));
    }
}
