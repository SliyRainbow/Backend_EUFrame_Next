package com.eypasoft.euframe.objectstorage;

import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.ConfigurationField;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.FieldType;

import java.util.List;

/**
 * Settings of {@link DeliveryMode#WORKER_GATEWAY}. They must match the gateway Worker's variables and secret
 * (see infrastructure/cloudflare/media-gateway), whichever adapter stores the objects.
 */
public final class WorkerGatewaySettings {

    /** Gateway host, with a non-standard port if any: the Worker's MEDIA_GATEWAY_AUDIENCE. */
    public static final String AUDIENCE = "workerGatewayAudience";
    /** Version of the signing key: the Worker's MEDIA_GATEWAY_TOKEN_KID. */
    public static final String KEY_ID = "workerGatewayKeyId";
    /** Signing key, standard Base64 of at least 32 random bytes: the Worker's secret. Saved encrypted. */
    public static final String TOKEN_SECRET = "workerGatewayTokenSecret";
    public static final String DEFAULT_KEY_ID = "k1";

    static final List<ConfigurationField> FIELDS = List.of(
            new ConfigurationField(AUDIENCE, "Worker Audience", FieldType.TEXT, true, false, false, "",
                    "网关域名（含非标准端口），与 Worker 的 MEDIA_GATEWAY_AUDIENCE 一致"),
            new ConfigurationField(KEY_ID, "Worker Key ID", FieldType.TEXT, true, false, false, DEFAULT_KEY_ID,
                    "签名密钥版本，与 Worker 的 MEDIA_GATEWAY_TOKEN_KID 一致"),
            new ConfigurationField(TOKEN_SECRET, "Worker Token Secret", FieldType.PASSWORD, true, true, false, "",
                    "与 Worker Secret 相同的 Base64 随机密钥"));

    private WorkerGatewaySettings() {
    }
}
