package com.eypasoft.euframe.system.entity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import jakarta.persistence.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Map;

/**
 * 系统配置与对象存储位置公共属性 JSON 列持久化转换器。
 */
@Converter
public class JsonMapConverter implements AttributeConverter<Map<String, Object>, String> {

    private static final Logger log = LoggerFactory.getLogger(JsonMapConverter.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public String convertToDatabaseColumn(Map<String, Object> attribute) {
        if (attribute == null) return null;
        try {
            return MAPPER.writeValueAsString(attribute);
        } catch (JsonProcessingException e) {
            log.error("系统配置 Map 序列化为 JSON 失败", e);
            throw new PersistenceException("系统配置 JSON 序列化失败", e);
        }
    }

    @Override
    public Map<String, Object> convertToEntityAttribute(String dbData) {
        if (dbData == null || dbData.isEmpty()) return Collections.emptyMap();
        try {
            return MAPPER.readValue(dbData, new TypeReference<Map<String, Object>>() { });
        } catch (JsonProcessingException e) {
            log.error("数据库系统配置 JSON 反序列化为 Map 失败", e);
            throw new PersistenceException("系统配置 JSON 反序列化失败", e);
        }
    }
}
