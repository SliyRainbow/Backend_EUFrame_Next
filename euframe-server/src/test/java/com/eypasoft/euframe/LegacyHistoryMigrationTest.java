package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LegacyHistoryMigrationTest {
    @Test
    void historyHasIdentityAndUnitConstraintsAndCannotCreditLiveWallets() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").target("105").load().migrate();
            var flyway = Flyway.configure()
                    .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").target("106").load();
            flyway.migrate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var statement = connection.createStatement()) {
                statement.execute("""
                        INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                        VALUES(90001,'legacy-fixture','unused','USER',1,now(),now());
                        INSERT INTO ledger.user_wallet(user_id,balance,points) VALUES(90001,12.34,100);
                        INSERT INTO system.data_import_batch(id,source_system,source_sha256,plan_sha256,summary)
                        VALUES('fixture','wordpress:test',repeat('a',64),repeat('b',64),'{}');
                        INSERT INTO identity.legacy_account(source_system,source_user_id,user_id,source_points,source_balance,source_experience,batch_id)
                        VALUES('wordpress:test',7,90001,100,12.34,50,'fixture');
                        INSERT INTO ledger.legacy_wallet_entry(source_system,source_user_id,asset_type,source_record_key,
                        amount,balance_after,event_type,source_created_at,batch_id)
                        VALUES('wordpress:test',7,'BALANCE',repeat('c',64),500,500,'recharge',now(),'fixture');
                        """);
                try (var result = statement.executeQuery("SELECT balance,points FROM ledger.user_wallet WHERE user_id=90001")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getBigDecimal(1)).isEqualByComparingTo("12.34");
                    assertThat(result.getLong(2)).isEqualTo(100);
                }
                assertThatThrownBy(() -> statement.execute("""
                        INSERT INTO identity.legacy_account(source_system,source_user_id,user_id,source_points,source_balance,source_experience,batch_id)
                        VALUES('wordpress:test',8,90001,0,0,0,'fixture')
                        """)).hasMessageContaining("unique");
                assertThatThrownBy(() -> statement.execute("""
                        INSERT INTO ledger.legacy_wallet_entry(source_system,source_user_id,asset_type,source_record_key,
                        amount,balance_after,event_type,source_created_at,batch_id)
                        VALUES('wordpress:test',7,'POINTS',repeat('d',64),0.25,1,'invalid',now(),'fixture')
                        """)).hasMessageContaining("check constraint");
                assertThatThrownBy(() -> statement.execute("DELETE FROM identity.user_account WHERE id=90001"))
                        .hasMessageContaining("foreign key");
                assertThatThrownBy(() -> statement.execute("""
                        INSERT INTO commerce.legacy_order_payment VALUES('wordpress:test',1,1)
                        """)).hasMessageContaining("foreign key");
            }
        }
    }
}
