package com.eypasoft.euframe.system.entity;

import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonMapConverterTest {

    private final JsonMapConverter converter = new JsonMapConverter();

    @Test
    void serializesAndDeserializesValidMaps() {
        Map<String, Object> source = Map.of("allowComments", true, "limit", 10);

        String json = converter.convertToDatabaseColumn(source);

        assertThat(converter.convertToEntityAttribute(json))
                .containsEntry("allowComments", true)
                .containsEntry("limit", 10);
    }

    @Test
    void serializationFailureThrowsPersistenceExceptionInsteadOfWritingEmptyObject() {
        Map<String, Object> recursive = new HashMap<>();
        recursive.put("self", recursive);

        assertThatThrownBy(() -> converter.convertToDatabaseColumn(recursive))
                .isInstanceOf(PersistenceException.class)
                .hasMessage("系统配置 JSON 序列化失败")
                .hasCauseInstanceOf(Exception.class);
    }

    @Test
    void deserializationFailureThrowsPersistenceExceptionInsteadOfReturningEmptyMap() {
        assertThatThrownBy(() -> converter.convertToEntityAttribute("{not-json}"))
                .isInstanceOf(PersistenceException.class)
                .hasMessage("系统配置 JSON 反序列化失败")
                .hasCauseInstanceOf(Exception.class);
    }
}
