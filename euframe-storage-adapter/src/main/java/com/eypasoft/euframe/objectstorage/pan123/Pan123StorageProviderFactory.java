package com.eypasoft.euframe.objectstorage.pan123;

import com.eypasoft.euframe.objectstorage.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.List;

public final class Pan123StorageProviderFactory implements ObjectStorageProviderFactory {
    private final ObjectMapper objectMapper;
    public Pan123StorageProviderFactory(ObjectMapper objectMapper) { this.objectMapper = objectMapper; }

    @Override public StorageAdapterDescriptor descriptor() {
        return new StorageAdapterDescriptor("123pan", "123 云盘 OpenAPI", "由服务端托管第三方上传协议，平台凭据不会下发浏览器。", List.of(
                field("baseUrl", "API 地址", StorageAdapterDescriptor.FieldType.URL, true, false, true, "https://open-api.123pan.com"),
                field("temporaryRoot", "临时目录", StorageAdapterDescriptor.FieldType.PATH, true, false, false, System.getProperty("java.io.tmpdir") + "/euframe-pan123"),
                field("allowedUploadHostSuffixes", "上传域名白名单", StorageAdapterDescriptor.FieldType.TEXT, true, false, false, ".123242.com,.123pan.com"),
                field("clientId", "Client ID", StorageAdapterDescriptor.FieldType.PASSWORD, true, true, true, ""),
                field("clientSecret", "Client Secret", StorageAdapterDescriptor.FieldType.PASSWORD, true, true, false, "")
        ), List.of("provider-presign", "application-stream"));
    }

    @Override public ObjectStorageProvider create(StorageLocationDefinition l) {
        return new Pan123StorageProvider(l.locationCode(), new Pan123StorageProperties(
                required(l.secrets(), "clientId"), required(l.secrets(), "clientSecret"),
                value(l.settings(), "baseUrl", "https://open-api.123pan.com"),
                Path.of(value(l.settings(), "temporaryRoot", System.getProperty("java.io.tmpdir") + "/euframe-pan123")),
                120, Pan123StorageProperties.parseHostSuffixes(value(l.settings(), "allowedUploadHostSuffixes", ".123242.com,.123pan.com"))
        ), objectMapper);
    }
    private static StorageAdapterDescriptor.ConfigurationField field(
            String key, String label, StorageAdapterDescriptor.FieldType type, boolean required,
            boolean secret, boolean locationBinding, String defaultValue) {
        return new StorageAdapterDescriptor.ConfigurationField(
                key, label, type, required, secret, locationBinding, defaultValue, "");
    }
    private static String required(java.util.Map<String,String> m,String k){String v=m.get(k);if(v==null||v.isBlank())throw new IllegalArgumentException(k+" is required");return v;}
    private static String value(java.util.Map<String,String> m,String k,String d){String v=m.get(k);return v==null||v.isBlank()?d:v;}
}
