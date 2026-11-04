package com.eypasoft.euframe.system.entity;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Stores a delivery mode by its code; the column's CHECK constraint admits the same codes. */
@Converter
public class DeliveryModeConverter implements AttributeConverter<DeliveryMode, String> {

    @Override
    public String convertToDatabaseColumn(DeliveryMode mode) {
        return mode == null ? null : mode.code();
    }

    @Override
    public DeliveryMode convertToEntityAttribute(String code) {
        if (code == null) return null;
        return DeliveryMode.fromCode(code)
                .orElseThrow(() -> new IllegalStateException("Unknown storage delivery mode: " + code));
    }
}
