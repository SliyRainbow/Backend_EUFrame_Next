package com.eypasoft.euframe.common.model;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Framework-neutral page contract used across Maven module boundaries. */
public record PageResult<T>(
        List<T> content,
        long totalElements,
        int totalPages,
        int number,
        int size,
        boolean first,
        boolean last,
        boolean empty,
        int numberOfElements
) {
    public PageResult {
        content = List.copyOf(Objects.requireNonNull(content, "content"));
        if (totalElements < 0 || totalPages < 0 || number < 0 || size < 0 || numberOfElements < 0) {
            throw new IllegalArgumentException("Page metadata must not be negative");
        }
        if (numberOfElements != content.size()) {
            throw new IllegalArgumentException("numberOfElements must match content size");
        }
    }

    public static <T> PageResult<T> empty(int number, int size) {
        int index = Math.max(0, number);
        return new PageResult<>(List.of(), 0, 0, index, Math.max(0, size), index == 0, true, true, 0);
    }

    public static <T> PageResult<T> of(List<T> content, PageWindow page, long total) {
        long pages = total / page.size() + (total % page.size() == 0 ? 0 : 1);
        int totalPages = (int) Math.min(Integer.MAX_VALUE, pages);
        return new PageResult<>(content, total, totalPages, page.number(), page.size(),
                page.number() == 0, page.number() >= totalPages - 1, content.isEmpty(), content.size());
    }

    public <R> PageResult<R> map(Function<? super T, R> mapper) {
        List<R> mapped = content.stream().map(mapper).toList();
        return new PageResult<>(mapped, totalElements, totalPages, number, size, first, last, mapped.isEmpty(), mapped.size());
    }
}
