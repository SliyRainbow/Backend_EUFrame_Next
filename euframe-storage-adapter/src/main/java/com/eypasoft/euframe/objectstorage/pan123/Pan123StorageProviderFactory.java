package com.eypasoft.euframe.objectstorage.pan123;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.ConfigurationField;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.FieldType;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Built-in plugin for 123 云盘 OpenAPI: the backend speaks the platform's upload protocol for the browser. */
public final class Pan123StorageProviderFactory implements ObjectStorageProviderFactory {

    private static final String DEFAULT_BASE_URL = "https://open-api.123pan.com";
    private static final String DEFAULT_TEMPORARY_ROOT = System.getProperty("java.io.tmpdir") + "/euframe-pan123";
    private static final String DEFAULT_UPLOAD_HOST_SUFFIXES = ".123242.com,.123pan.com";
    private static final int TOKEN_REFRESH_MARGIN_SECONDS = 120;

    private final ObjectMapper objectMapper;

    public Pan123StorageProviderFactory(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public StorageAdapterDescriptor descriptor() {
        return new StorageAdapterDescriptor("123pan", "123 云盘 OpenAPI", "由服务端托管第三方上传协议，平台凭据不会下发浏览器。",
                List.of(
                        field("baseUrl", "API 地址", FieldType.URL, false, true, DEFAULT_BASE_URL),
                        field("temporaryRoot", "临时目录", FieldType.PATH, false, false, DEFAULT_TEMPORARY_ROOT),
                        field("allowedUploadHostSuffixes", "上传域名白名单", FieldType.TEXT, false, false,
                                DEFAULT_UPLOAD_HOST_SUFFIXES),
                        field("clientId", "Client ID", FieldType.PASSWORD, true, true, ""),
                        field("clientSecret", "Client Secret", FieldType.PASSWORD, true, false, "")),
                List.of(DeliveryMode.PROVIDER_PRESIGN, DeliveryMode.APPLICATION_STREAM));
    }

    @Override
    public ObjectStorageProvider create(StorageLocationDefinition location) {
        Map<String, String> settings = location.settings();
        return new Pan123StorageProvider(location.locationCode(), new Pan123StorageProperties(
                required(location.secrets(), "clientId"),
                required(location.secrets(), "clientSecret"),
                value(settings, "baseUrl", DEFAULT_BASE_URL),
                Path.of(value(settings, "temporaryRoot", DEFAULT_TEMPORARY_ROOT)),
                TOKEN_REFRESH_MARGIN_SECONDS,
                Pan123StorageProperties.parseHostSuffixes(
                        value(settings, "allowedUploadHostSuffixes", DEFAULT_UPLOAD_HOST_SUFFIXES))),
                objectMapper);
    }

    /** Every field is required; those with a default are filled in when left blank. */
    private static ConfigurationField field(String key, String label, FieldType type, boolean secret,
                                            boolean locationBinding, String defaultValue) {
        return new ConfigurationField(key, label, type, true, secret, locationBinding, defaultValue, "");
    }

    private static String required(Map<String, String> values, String key) {
        String value = values.get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(key + " is required");
        return value;
    }

    private static String value(Map<String, String> values, String key, String fallback) {
        String value = values.get(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
