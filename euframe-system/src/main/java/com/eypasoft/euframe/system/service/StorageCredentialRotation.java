package com.eypasoft.euframe.system.service;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Rotate saved storage credentials before their catalog is exposed. Failure rolls back the complete batch. */
@Component
class StorageCredentialRotation implements InitializingBean {
    private final JdbcTemplate jdbc;
    private final ConfigurationSecretCipher cipher;
    private final TransactionTemplate transaction;

    StorageCredentialRotation(JdbcTemplate jdbc, ConfigurationSecretCipher cipher, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.transaction = new TransactionTemplate(manager);
    }

    @Override
    public void afterPropertiesSet() {
        if (!cipher.rotationConfigured()) return;
        transaction.executeWithoutResult(status -> {
            var rows = jdbc.query("SELECT location_code,encrypted_secrets FROM system.storage_location ORDER BY location_code FOR UPDATE",
                    (row, index) -> new Credential(row.getString(1), row.getString(2)));
            for (var row : rows) {
                String encrypted = cipher.encrypt(row.location(), cipher.decrypt(row.location(), row.encrypted()));
                jdbc.update("UPDATE system.storage_location SET encrypted_secrets=?,updated_at=CURRENT_TIMESTAMP WHERE location_code=?",
                        encrypted, row.location());
            }
        });
    }

    private record Credential(String location, String encrypted) { }
}
