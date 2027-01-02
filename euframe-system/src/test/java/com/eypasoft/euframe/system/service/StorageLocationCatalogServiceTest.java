package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import com.eypasoft.euframe.system.repository.StorageLocationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StorageLocationCatalogServiceTest {

    private final StorageLocationRepository repository = mock(StorageLocationRepository.class);
    private final ConfigurationSecretCipher cipher = new ConfigurationSecretCipher(
            "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=", new MockEnvironment(), JsonMapper.builder().build());
    private final StorageLocationCatalogService service = new StorageLocationCatalogService(repository, cipher);

    @Test
    void normalizeCodeHandlesNullWhitespaceAndCase() {
        assertThat(StorageLocationCatalogService.normalizeCode(null)).isEmpty();
        assertThat(StorageLocationCatalogService.normalizeCode("   ")).isEmpty();
        assertThat(StorageLocationCatalogService.normalizeCode("  R2-Primary  ")).isEqualTo("r2-primary");
    }

    @Test
    void findAndFindAnyNormalizeLookupCode() {
        StorageLocationEntity entity = new StorageLocationEntity();
        entity.setLocationCode("r2-primary");
        entity.setDisplayName("R2 Primary");
        entity.setProviderKind("s3");
        entity.setEnabled(false);
        entity.setDeliveryMode(DeliveryMode.PROVIDER_PRESIGN);
        entity.setSettings(Map.of("bucket", "media"));
        entity.setEncryptedSecrets(cipher.encrypt("r2-primary", Map.of("accessKey", "AKIA")));
        entity.setUpdatedAt(Instant.EPOCH);
        when(repository.findByLocationCode("r2-primary")).thenReturn(Optional.of(entity));

        assertThat(service.find("  R2-Primary  ")).isEmpty();
        assertThat(service.findAny("  R2-Primary  "))
                .isPresent()
                .get()
                .satisfies(definition -> {
                    assertThat(definition.locationCode()).isEqualTo("r2-primary");
                    assertThat(definition.secrets()).containsEntry("accessKey", "AKIA");
                });
        verify(repository, times(2)).findByLocationCode("r2-primary");
    }
}
