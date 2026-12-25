package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.user.accesspass.application.port.out.AccessPassPersistencePort;
import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** 内容通行证存储端口的 JPA 实现；按人的锁是事务级咨询锁。 */
@Component
class JpaAccessPassStorageAdapter implements AccessPassPersistencePort {

    private static final String LOCK_SQL = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))";
    /** 前缀与别的咨询锁（装扮衣柜、论坛、上传会话……）区分开。 */
    private static final String LOCK_KEY_PREFIX = "euframe:content-pass:";

    private final AccessPassRepository passes;
    private final NamedParameterJdbcTemplate jdbc;

    JpaAccessPassStorageAdapter(AccessPassRepository passes, NamedParameterJdbcTemplate jdbc) {
        this.passes = passes;
        this.jdbc = jdbc;
    }

    @Override
    public void lock(long userId) {
        jdbc.queryForObject(LOCK_SQL, Map.of("key", LOCK_KEY_PREFIX + userId), Integer.class);
    }

    @Override
    public Optional<AccessPass> findCurrent(long userId) {
        return passes.findByUserIdAndRevokedAtIsNull(userId).map(AccessPassEntity::toDomain);
    }

    @Override
    public AccessPass save(AccessPass pass) {
        AccessPassEntity entity = pass.id() == AccessPass.UNSAVED_ID
                ? new AccessPassEntity(pass.userId())
                : passes.findById(pass.id()).orElseThrow(() -> new IllegalStateException("pass " + pass.id() + " vanished"));
        entity.apply(pass);
        return passes.save(entity).toDomain();
    }

    @Override
    public void revoke(long passId, long operatorId, Instant now) {
        AccessPassEntity entity = passes.findById(passId)
                .orElseThrow(() -> new IllegalStateException("pass " + passId + " vanished"));
        entity.revoke(operatorId, now);
        passes.save(entity);
    }
}
