package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import com.eypasoft.euframe.system.repository.StorageLocationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StorageLocationCatalogServiceTest {

    private static final Instant START = Instant.parse("2026-08-06T00:00:00Z");

    private final StorageLocationRepository repository = mock(StorageLocationRepository.class);
    private final ConfigurationSecretCipher cipher = spy(new ConfigurationSecretCipher(
            "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=", new MockEnvironment(), JsonMapper.builder().build()));
    private final MutableClock clock = new MutableClock(START);
    private final StorageLocationCatalogService service = new StorageLocationCatalogService(repository, cipher, clock);

    @Test
    void normalizeCodeHandlesNullWhitespaceAndCase() {
        assertThat(StorageLocationCatalogService.normalizeCode(null)).isEmpty();
        assertThat(StorageLocationCatalogService.normalizeCode("   ")).isEmpty();
        assertThat(StorageLocationCatalogService.normalizeCode("  R2-Primary  ")).isEqualTo("r2-primary");
    }

    @Test
    void findAndFindAnyNormalizeLookupCodeAndShareCache() {
        StorageLocationEntity entity = entity("r2-primary", false, false, null);
        when(repository.findByLocationCode("r2-primary")).thenReturn(Optional.of(entity));

        assertThat(service.find("  R2-Primary  ")).isEmpty();
        assertThat(service.findAny("  R2-Primary  "))
                .isPresent()
                .get()
                .satisfies(definition -> {
                    assertThat(definition.locationCode()).isEqualTo("r2-primary");
                    assertThat(definition.secrets()).containsEntry("accessKey", "AKIA");
                });
        verify(repository, times(1)).findByLocationCode("r2-primary");
        verify(cipher, times(1)).decrypt(anyString(), anyString());
    }

    @Test
    void cacheHitsAvoidRepositoryQueriesAndDecryptionsUntilTtlExpires() {
        StorageLocationEntity entity = entity("r2-primary", true, false, null);
        when(repository.findByLocationCode("r2-primary")).thenReturn(Optional.of(entity));

        assertThat(service.find("r2-primary")).isPresent();
        clock.now = START.plusSeconds(29);
        assertThat(service.find("R2-PRIMARY")).isPresent();
        assertThat(service.findAny(" r2-primary ")).isPresent();
        verify(repository, times(1)).findByLocationCode("r2-primary");
        verify(cipher, times(1)).decrypt(anyString(), anyString());

        clock.now = START.plus(StorageLocationCatalogService.CACHE_TTL);
        assertThat(service.find("r2-primary")).isPresent();
        verify(repository, times(2)).findByLocationCode("r2-primary");
        verify(cipher, times(2)).decrypt(anyString(), anyString());
    }

    @Test
    void evictAllClearsCachedLocationsAndDefaultUploadLocation() {
        StorageLocationEntity entity = entity("r2-primary", true, true, START.minusSeconds(60));
        when(repository.findByLocationCode("r2-primary")).thenReturn(Optional.of(entity));
        when(repository.findFirstByEnabledTrueAndDefaultUploadTrue()).thenReturn(Optional.of(entity));

        assertThat(service.find("r2-primary")).isPresent();
        assertThat(service.defaultUploadLocation()).isPresent();
        verify(repository, times(1)).findByLocationCode("r2-primary");
        verify(repository, never()).lockConfiguration();

        service.evictAll();

        assertThat(service.find("r2-primary")).isPresent();
        verify(repository, times(2)).findByLocationCode("r2-primary");
    }

    @Test
    void defaultUploadLocationSkipsAdvisoryLockOnceCachedWithBindingLocked() {
        StorageLocationEntity entity = entity("r2-default", true, true, null);
        when(repository.findFirstByEnabledTrueAndDefaultUploadTrue()).thenReturn(Optional.of(entity));

        assertThat(service.defaultUploadLocation()).isPresent();
        assertThat(entity.getBindingLockedAt()).isEqualTo(START);
        verify(repository, times(1)).lockConfiguration();
        verify(repository, times(1)).findFirstByEnabledTrueAndDefaultUploadTrue();
        verify(cipher, times(1)).decrypt(anyString(), anyString());

        clock.now = START.plusSeconds(10);
        assertThat(service.defaultUploadLocation()).isPresent();
        assertThat(service.defaultUploadLocation()).isPresent();
        verify(repository, times(1)).lockConfiguration();
        verify(repository, times(1)).findFirstByEnabledTrueAndDefaultUploadTrue();
        verify(cipher, times(1)).decrypt(anyString(), anyString());

        service.evictAll();
        assertThat(service.defaultUploadLocation()).isPresent();
        verify(repository, times(2)).lockConfiguration();
        verify(repository, times(2)).findFirstByEnabledTrueAndDefaultUploadTrue();
    }

    private StorageLocationEntity entity(String code, boolean enabled, boolean defaultUpload, Instant bindingLockedAt) {
        StorageLocationEntity entity = new StorageLocationEntity();
        entity.setLocationCode(code);
        entity.setDisplayName("R2 Primary");
        entity.setProviderKind("s3");
        entity.setEnabled(enabled);
        entity.setDefaultUpload(defaultUpload);
        entity.setDeliveryMode(DeliveryMode.PROVIDER_PRESIGN);
        entity.setSettings(Map.of("bucket", "media"));
        entity.setEncryptedSecrets(cipher.encrypt(code, Map.of("accessKey", "AKIA")));
        entity.setUpdatedAt(Instant.EPOCH);
        if (bindingLockedAt != null) {
            entity.lockBinding(bindingLockedAt);
        }
        return entity;
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
