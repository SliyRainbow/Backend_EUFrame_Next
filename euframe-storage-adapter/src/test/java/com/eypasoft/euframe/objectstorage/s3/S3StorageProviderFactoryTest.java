package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class S3StorageProviderFactoryTest {

    @Test
    void browsersUploadPartsToAndReadPresignedObjectsFromTheEndpoint() {
        StorageLocationDefinition location = new StorageLocationDefinition("r2-primary", "R2", "s3", true, true,
                DeliveryMode.WORKER_GATEWAY, "https://file.example.test",
                Map.of("endpoint", "https://acct.r2.cloudflarestorage.com", "bucket", "media"), Map.of(), Instant.EPOCH);

        assertThat(new S3StorageProviderFactory().browserEndpoints(location))
                .containsExactly(URI.create("https://acct.r2.cloudflarestorage.com"));
    }
}
