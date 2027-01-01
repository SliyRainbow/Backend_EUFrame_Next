package com.eypasoft.euframe.content.domain.model;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.function.ToIntFunction;

final class ContentModelAssertions {

    private ContentModelAssertions() {
    }

    static String requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }

    static <T> void requireUniquePositions(Collection<T> items, ToIntFunction<T> positionExtractor, String duplicateMessage) {
        Set<Integer> seen = HashSet.newHashSet(items.size());
        for (T item : items) {
            if (!seen.add(positionExtractor.applyAsInt(item))) {
                throw new IllegalArgumentException(duplicateMessage);
            }
        }
    }
}
