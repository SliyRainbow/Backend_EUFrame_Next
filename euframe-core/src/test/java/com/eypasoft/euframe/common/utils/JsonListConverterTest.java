package com.eypasoft.euframe.common.utils;

import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonListConverterTest {

    private final JsonListConverter converter = new JsonListConverter();

    @Test
    void serializesAndDeserializesValidLists() {
        String json = converter.convertToDatabaseColumn(List.of("video", "music"));

        assertThat(converter.convertToEntityAttribute(json)).containsExactly("video", "music");
    }

    @Test
    void serializationFailureDoesNotSilentlyEraseTheValue() {
        List<Object> recursive = new ArrayList<>();
        recursive.add(recursive);
        @SuppressWarnings({"rawtypes", "unchecked"})
        List<String> invalid = (List) recursive;

        assertThatThrownBy(() -> converter.convertToDatabaseColumn(invalid))
                .isInstanceOf(PersistenceException.class)
                .hasMessage("字符串列表 JSON 序列化失败");
        assertThat(recursive).hasSize(1);
    }

    @Test
    void deserializationFailureDoesNotSilentlyReturnAnEmptyList() {
        assertThatThrownBy(() -> converter.convertToEntityAttribute("{not-json}"))
                .isInstanceOf(PersistenceException.class)
                .hasMessage("字符串列表 JSON 反序列化失败");
    }
}
