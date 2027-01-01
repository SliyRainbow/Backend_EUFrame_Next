package com.eypasoft.euframe.common.utils;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Locale;
import java.util.Objects;

/**
 * Shared enum query parameter parsing helpers for web controllers.
 */
public final class EnumQueryParams {

    private EnumQueryParams() {
    }

    /**
     * Parses an optional enum query parameter; returns {@code null} when {@code raw} is {@code null} or blank.
     */
    public static <E extends Enum<E>> E parseOptional(String raw, Class<E> enumType, String errorCode, String errorMessage) {
        Objects.requireNonNull(enumType, "enumType");
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return parseRequired(raw, enumType, errorCode, errorMessage);
    }

    /**
     * Parses a required enum query parameter; throws HTTP 400 {@link BusinessException} when {@code raw} is missing or invalid.
     */
    public static <E extends Enum<E>> E parseRequired(String raw, Class<E> enumType, String errorCode, String errorMessage) {
        Objects.requireNonNull(enumType, "enumType");
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, errorCode, errorMessage);
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, errorCode, errorMessage);
        }
    }
}
