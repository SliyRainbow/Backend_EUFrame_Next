package com.eypasoft.euframe.objectstorage.autoconfigure;

import com.eypasoft.euframe.objectstorage.local.LocalStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.pan123.Pan123StorageProviderFactory;
import com.eypasoft.euframe.objectstorage.s3.S3StorageProviderFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Discovers the built-in storage adapter plug-ins through Spring Boot's auto-configuration SPI.
 * A third-party adapter jar can follow the same pattern without living under the application's
 * component-scan package or changing any core module.
 */
@AutoConfiguration
public class BuiltInStorageAdaptersAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(S3StorageProviderFactory.class)
    S3StorageProviderFactory s3StorageProviderFactory() {
        return new S3StorageProviderFactory();
    }

    @Bean
    @ConditionalOnMissingBean(LocalStorageProviderFactory.class)
    LocalStorageProviderFactory localStorageProviderFactory() {
        return new LocalStorageProviderFactory();
    }

    @Bean
    @ConditionalOnMissingBean(Pan123StorageProviderFactory.class)
    Pan123StorageProviderFactory pan123StorageProviderFactory(ObjectMapper objectMapper) {
        return new Pan123StorageProviderFactory(objectMapper);
    }
}
