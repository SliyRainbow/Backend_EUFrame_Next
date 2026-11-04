package com.eypasoft.euframe.common.model;

import com.eypasoft.euframe.common.exception.BusinessException;

/** Protect interactive queries from arbitrarily deep scans; bulk export requires a separate cursor contract. */
public final class OffsetPaginationPolicy {
    public static final long MAX_OFFSET = 10_000;
    private OffsetPaginationPolicy() { }

    public static long requireBounded(long offset) {
        if (offset < 0 || offset > MAX_OFFSET) {
            throw new BusinessException(400, "pagination.too_deep", "分页超过允许范围，请增加筛选条件");
        }
        return offset;
    }
}
