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
    public static <E extends Enum<E>> E parseOptional(String raw, Class<E> enumType, String invalidMessage) {
        Objects.requireNonNull(enumType, "enumType");
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return parseRequiredWithMessages(raw, enumType, invalidMessage, invalidMessage);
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
     * Parses a required enum query parameter without an error code; throws HTTP 400 {@link BusinessException}
     * with {@code blankMessage} when {@code raw} is missing or blank, or {@code invalidMessage} when invalid.
     */
    public static <E extends Enum<E>> E parseRequiredWithMessages(
            String raw,
            Class<E> enumType,
            String blankMessage,
            String invalidMessage
    ) {
        Objects.requireNonNull(enumType, "enumType");
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, blankMessage);
        }
        try {
            return valueOfNormalized(raw, enumType);
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, invalidMessage);
        }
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
            return valueOfNormalized(raw, enumType);
        } catch (IllegalArgumentException ignored) {
            throw new BusinessException(400, errorCode, errorMessage);
        }
    }

    private static <E extends Enum<E>> E valueOfNormalized(String raw, Class<E> enumType) {
        return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
    }
}
