package com.eypasoft.euframe.objectstorage;

import com.eypasoft.euframe.objectstorage.autoconfigure.BuiltInStorageAdaptersAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class StoragePluginConfigurationTest {
    @Test
    void anIndependentFactoryExtendsTheInstalledAdaptersWithoutVendorBranches() {
        var provider = mock(ObjectStorageProvider.class);
        var plugin = new ObjectStorageProviderFactory() {
            @Override public StorageAdapterDescriptor descriptor() {
                return new StorageAdapterDescriptor("independent", "Independent provider", "Test plugin", List.of(),
                        List.of(DeliveryMode.PROVIDER_PRESIGN));
            }
            @Override public ObjectStorageProvider create(StorageLocationDefinition location) { return provider; }
        };
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(BuiltInStorageAdaptersAutoConfiguration.class))
                .withBean("externalStoragePlugin", ObjectStorageProviderFactory.class, () -> plugin)
                .run(context -> {
                    var registry = new StorageAdapterRegistry(List.copyOf(context.getBeansOfType(ObjectStorageProviderFactory.class).values()));
                    assertThat(registry.descriptors()).extracting(StorageAdapterDescriptor::providerKind)
                            .containsExactly("independent", "local", "s3");
                    var location = new StorageLocationDefinition("independent-location", "Independent location", "independent",
                            true, false, DeliveryMode.PROVIDER_PRESIGN, "", Map.of(), Map.of(), null);
                    assertThat(registry.find(location.providerKind()).orElseThrow().create(location)).isSameAs(provider);
                });
    }
}
