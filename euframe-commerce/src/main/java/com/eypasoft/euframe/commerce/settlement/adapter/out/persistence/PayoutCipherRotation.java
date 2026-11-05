package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.service.SecretCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Map;

/**
 * Reseals payout data before startup in one atomic transaction. Keyset batches bound JVM memory
 * without splitting commits: any corrupt row, timeout or interruption rolls back every batch.
 * Current-key rows are authenticated but not rewritten. While a previous key remains configured,
 * startup still scans history; remove it only after a successful maintenance-window rotation.
 */
@Component
class PayoutCipherRotation implements InitializingBean {
    private static final Logger LOG = LoggerFactory.getLogger(PayoutCipherRotation.class);
    static final int BATCH_SIZE = 256;
    private final NamedParameterJdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final TransactionTemplate transaction;

    PayoutCipherRotation(NamedParameterJdbcTemplate jdbc, SecretCipher cipher, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setTimeout(600);
    }

    @Override
    public void afterPropertiesSet() {
        if (!cipher.rotationConfigured()) return;
        long started = System.nanoTime();
        long[] counts = transaction.execute(status -> {
            jdbc.getJdbcTemplate().execute("SET LOCAL lock_timeout = '10s'");
            // Fence concurrent payout writers and other startup rotations for the whole transaction.
            jdbc.getJdbcTemplate().execute("LOCK TABLE commerce.merchant_payout_account, commerce.merchant_withdrawal IN SHARE ROW EXCLUSIVE MODE");
            long[] accounts = rotate("merchant_payout_account", "merchant_id", "account_cipher");
            long[] withdrawals = rotate("merchant_withdrawal", "id", "payout_account_cipher");
            return new long[]{accounts[0] + withdrawals[0], accounts[1] + withdrawals[1]};
        });
        if (counts != null) LOG.info("Payout key rotation verified {} rows, updated {} rows in {} ms",
                counts[0], counts[1], (System.nanoTime() - started) / 1_000_000);
    }

    /** Identifiers are the two fixed, internal table/column tuples above; values stay parameterized. */
    private long[] rotate(String table, String idColumn, String cipherColumn) {
        String select = "SELECT " + idColumn + " AS row_id, merchant_id, " + cipherColumn + " AS sealed"
                + " FROM commerce." + table + " WHERE " + idColumn + " > :after"
                + " ORDER BY " + idColumn + " LIMIT :limit";
        String update = "UPDATE commerce." + table + " SET " + cipherColumn
                + " = :sealed, version = version + 1 WHERE " + idColumn + " = :id";
        long cursor = Long.MIN_VALUE;
        long inspected = 0;
        long changed = 0;
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("Payout key rotation interrupted");
            var rows = jdbc.query(select, Map.of("after", cursor, "limit", BATCH_SIZE),
                    (rs, index) -> new Row(rs.getLong("row_id"), rs.getLong("merchant_id"), rs.getString("sealed")));
            if (rows.isEmpty()) return new long[]{inspected, changed};
            var updates = new ArrayList<MapSqlParameterSource>();
            for (Row row : rows) {
                String sealed = cipher.reencryptIfRequired(SealedPayoutAccount.cipherPurpose(row.merchantId()), row.sealed());
                if (!row.sealed().equals(sealed)) {
                    updates.add(new MapSqlParameterSource().addValue("id", row.id()).addValue("sealed", sealed));
                }
            }
            if (!updates.isEmpty()) jdbc.batchUpdate(update, updates.toArray(MapSqlParameterSource[]::new));
            inspected += rows.size();
            changed += updates.size();
            cursor = rows.getLast().id();
        }
    }

    private record Row(long id, long merchantId, String sealed) { }
}
