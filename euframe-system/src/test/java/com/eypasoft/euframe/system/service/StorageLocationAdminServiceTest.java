package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.StorageLocationCatalog;
import com.eypasoft.euframe.objectstorage.WorkerGatewaySettings;
import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import com.eypasoft.euframe.system.repository.StorageLocationRepository;
import com.eypasoft.euframe.system.application.port.in.ManageStorageLocationsUseCase.DeliveryModeView;
import com.eypasoft.euframe.system.application.port.in.ManageStorageLocationsUseCase.SaveLocation;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StorageLocationAdminServiceTest {

    private final StorageLocationRepository repository = mock(StorageLocationRepository.class);
    private final ConfigurationSecretCipher cipher = new ConfigurationSecretCipher(
            "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=", new MockEnvironment(), JsonMapper.builder().build());
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private final StorageLocationCatalog catalog = mock(StorageLocationCatalog.class);
    private final StorageLocationAdminService service = new StorageLocationAdminService(repository, cipher,
            TestStorageAdapters.registry(), catalog, List.of(), settings);

    StorageLocationAdminServiceTest() {
        when(settings.siteUrl()).thenReturn("https://example.test");
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void aReadOnlyLocationCannotBecomeTheDefaultUploadLocation() {
        assertThatThrownBy(() -> service.save(gateway(true, "https://file.example.test")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只读的存储位置不能作为默认上传位置");
        verify(repository, never()).clearDefaultUpload();
        verify(repository, never()).save(any());
    }

    @Test
    void aServerTransitPluginCannotBecomeTheDefaultUploadLocation() {
        var factory = mock(com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory.class);
        when(factory.descriptor()).thenReturn(new com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor(
                "relay", "Relay upload", "Test plugin", List.of(), List.of(DeliveryMode.PROVIDER_PRESIGN), false, true));
        var relayService = new StorageLocationAdminService(repository, cipher,
                new com.eypasoft.euframe.objectstorage.StorageAdapterRegistry(List.of(factory)),
                mock(StorageLocationCatalog.class), List.of(), settings);
        assertThat(relayService.adapters()).singleElement().satisfies(adapter -> assertThat(adapter.serverUploadTransit()).isTrue());
        assertThatThrownBy(() -> relayService.save(new SaveLocation(
                "cloud-relay", "Cloud relay", "relay", true, true, "provider-presign", "", Map.of(), Map.of())))
                .isInstanceOf(BusinessException.class).hasMessageContaining("上传需要服务器转传");
        verify(repository, never()).clearDefaultUpload();
        verify(repository, never()).save(any());
    }

    @Test
    void aGatewayLocationIsSavedWithItsSecretSealed() {
        var view = service.save(gateway(false, "https://file.example.test"));

        assertThat(view.deliveryMode()).isEqualTo("worker-gateway");
        assertThat(view.configuredSecretKeys()).containsExactly(WorkerGatewaySettings.TOKEN_SECRET);
        // 密钥编号没填就用默认的 k1
        assertThat(view.settings())
                .containsEntry(WorkerGatewaySettings.AUDIENCE, "file.example.test")
                .containsEntry(WorkerGatewaySettings.KEY_ID, "k1")
                .doesNotContainKey(WorkerGatewaySettings.TOKEN_SECRET);
        assertThat(service.adapters()).filteredOn(adapter -> adapter.providerKind().equals("gateway-only"))
                .singleElement()
                .satisfies(adapter -> {
                    assertThat(adapter.readOnly()).isTrue();
                    assertThat(adapter.deliveryModes()).containsExactly("worker-gateway");
                });
        assertThat(service.deliveryModes()).extracting(DeliveryModeView::code)
                .containsExactly("application-stream", "provider-presign", "worker-gateway");
    }

    @Test
    void theGatewaySettingsComeWithTheDeliveryMode() {
        SaveLocation withoutAudience = new SaveLocation("r2-legacy", "旧站上传", "gateway-only", true, false,
                "worker-gateway", "https://file.example.test", Map.of("bucket", "media"),
                Map.of(WorkerGatewaySettings.TOKEN_SECRET, "c2VjcmV0"));

        assertThatThrownBy(() -> service.save(withoutAudience))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Worker Audience不能为空");
        // 这个适配器只能经网关交付
        assertThatThrownBy(() -> service.save(new SaveLocation("r2-legacy", "旧站上传", "gateway-only", true, false,
                "provider-presign", "", Map.of("bucket", "media"), Map.of())))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持所选交付方式");
    }

    @Test
    void aGatewayOnItsOwnHostMustShareTheSitesDomain() {
        // 站点在别的域名下：浏览器不会把会话 cookie 带给网关，保存时就拦下并说明怎么填
        when(settings.siteUrl()).thenReturn("https://other.test");
        assertThatThrownBy(() -> service.save(gateway(false, "https://file.example.test")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("同属一个上级域名")
                .hasMessageContaining("HTTPS 域名");
        when(settings.siteUrl()).thenReturn("http://localhost:3000");
        assertThatThrownBy(() -> service.save(gateway(false, "https://file.example.test")))
                .isInstanceOf(BusinessException.class);
        // 没有地址、或者既不是完整地址也不是站内路径
        assertThatThrownBy(() -> service.save(gateway(false, ""))).hasMessageContaining("网关地址要填");
        assertThatThrownBy(() -> service.save(gateway(false, "file.example.test"))).hasMessageContaining("网关地址要填");
        verify(repository, never()).save(any());

        assertThatThrownBy(() -> service.save(gateway(false, "/media"))).hasMessageContaining("网关地址要填");
        when(settings.siteUrl()).thenReturn("https://www.example.test");
        assertThat(service.save(gateway(false, "https://file.example.test")).deliveryBaseUrl())
                .isEqualTo("https://file.example.test");
    }

    @Test
    void leavingTheGatewayDropsItsSettings() {
        StorageLocationEntity existing = new StorageLocationEntity();
        ReflectionTestUtils.setField(existing, "id", 7L);
        existing.setLocationCode("r2-primary");
        existing.setDisplayName("R2");
        existing.setProviderKind("direct");
        existing.setEnabled(true);
        existing.setDeliveryMode(DeliveryMode.WORKER_GATEWAY);
        existing.setDeliveryBaseUrl("https://file.example.test");
        existing.setSettings(new LinkedHashMap<>(Map.of("endpoint", "https://acct.r2.example.test",
                WorkerGatewaySettings.AUDIENCE, "file.example.test", WorkerGatewaySettings.KEY_ID, "k1")));
        existing.setEncryptedSecrets(cipher.encrypt("r2-primary",
                Map.of("accessKey", "AKIA", WorkerGatewaySettings.TOKEN_SECRET, "c2VjcmV0")));
        existing.setUpdatedAt(Instant.EPOCH);
        when(repository.findByLocationCode("r2-primary")).thenReturn(Optional.of(existing));

        // 表单刚切换交付方式时还带着网关的域名：收下但不存
        var view = service.save(new SaveLocation("r2-primary", "R2", "direct", true, false, "provider-presign", "",
                Map.of("endpoint", "https://acct.r2.example.test", WorkerGatewaySettings.AUDIENCE, "file.example.test"),
                Map.of()));

        assertThat(view.deliveryMode()).isEqualTo("provider-presign");
        assertThat(view.settings()).containsOnlyKeys("endpoint");
        assertThat(view.configuredSecretKeys()).containsExactly("accessKey");
    }

    @Test
    void settingsNobodyDeclaresAreRefused() {
        assertThatThrownBy(() -> service.save(new SaveLocation("r2-primary", "R2", "direct", true, false,
                "provider-presign", "", Map.of("endpoint", "https://acct.r2.example.test", "colour", "blue"),
                Map.of("accessKey", "AKIA"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("都不认识的字段");
        verify(repository, never()).save(any());
    }

    @Test
    void anImportedLocationCanCompleteItsMissingConnectionButCannotReplaceAnEstablishedDestination() {
        StorageLocationEntity existing = new StorageLocationEntity();
        ReflectionTestUtils.setField(existing, "id", 8L);
        existing.setLocationCode("imported-media");
        existing.setDisplayName("Imported media");
        existing.setProviderKind("direct");
        existing.setEnabled(true);
        existing.setDeliveryMode(DeliveryMode.PROVIDER_PRESIGN);
        existing.setSettings(Map.of());
        existing.setEncryptedSecrets(cipher.encrypt("imported-media", Map.of("accessKey", "test-key")));
        when(repository.findByLocationCode("imported-media")).thenReturn(Optional.of(existing));
        var referencedService = new StorageLocationAdminService(repository, cipher, TestStorageAdapters.registry(),
                mock(StorageLocationCatalog.class), List.of(code -> true), settings);

        var saved = referencedService.save(new SaveLocation("imported-media", "Media", "direct", true, false,
                "provider-presign", "", Map.of("endpoint", "https://storage.example.test"), Map.of()));
        assertThat(saved.settings()).containsEntry("endpoint", "https://storage.example.test");
        assertThat(saved.configuredSecretKeys()).containsExactly("accessKey");
        assertThatThrownBy(() -> referencedService.save(new SaveLocation("imported-media", "Media", "direct", true, false,
                "provider-presign", "", Map.of("endpoint", "https://different.example.test"), Map.of())))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不能修改");
    }

    @Test
    void savingNormalizesLocationCodeAndRejectsBlankOrNullCodes() {
        var view = service.save(new SaveLocation("  R2-Legacy  ", "旧站上传", "gateway-only", true, false, "worker-gateway",
                "https://file.example.test", Map.of("bucket", "media", WorkerGatewaySettings.AUDIENCE, "file.example.test"),
                Map.of(WorkerGatewaySettings.TOKEN_SECRET, "c2VjcmV0")));

        assertThat(view.locationCode()).isEqualTo("r2-legacy");
        verify(repository).findByLocationCode("r2-legacy");

        assertThatThrownBy(() -> service.save(new SaveLocation(null, "旧站上传", "gateway-only", true, false, "worker-gateway",
                "https://file.example.test", Map.of("bucket", "media", WorkerGatewaySettings.AUDIENCE, "file.example.test"),
                Map.of(WorkerGatewaySettings.TOKEN_SECRET, "c2VjcmV0"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("位置代码格式无效");
        assertThatThrownBy(() -> service.save(new SaveLocation("   ", "旧站上传", "gateway-only", true, false, "worker-gateway",
                "https://file.example.test", Map.of("bucket", "media", WorkerGatewaySettings.AUDIENCE, "file.example.test"),
                Map.of(WorkerGatewaySettings.TOKEN_SECRET, "c2VjcmV0"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("位置代码格式无效");
    }

    @Test
    void savingLocationEvictsCatalogCacheOnlyWhenPersisted() {
        assertThatThrownBy(() -> service.save(gateway(true, "https://file.example.test")))
                .isInstanceOf(BusinessException.class);
        verify(catalog, never()).evictAll();

        service.save(gateway(false, "https://file.example.test"));
        verify(catalog).evictAll();
    }

    private static SaveLocation gateway(boolean defaultUpload, String deliveryBaseUrl) {
        return new SaveLocation("r2-legacy", "旧站上传", "gateway-only", true, defaultUpload, "worker-gateway",
                deliveryBaseUrl, Map.of("bucket", "media", WorkerGatewaySettings.AUDIENCE, "file.example.test"),
                Map.of(WorkerGatewaySettings.TOKEN_SECRET, "c2VjcmV0"));
    }
}
