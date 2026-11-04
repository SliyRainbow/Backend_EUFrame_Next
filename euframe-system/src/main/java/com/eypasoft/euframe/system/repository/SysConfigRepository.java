package com.eypasoft.euframe.system.repository;

import com.eypasoft.euframe.system.entity.SysConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

@Repository
public interface SysConfigRepository extends JpaRepository<SysConfig, String> {
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from SysConfig c where c.configKey = :key")
    java.util.Optional<SysConfig> findByIdForUpdate(String key);
    // 根据需要可添加: SysConfig findByConfigKey(String key);
    // 但 JpaRepository 默认的 findById 已经够用了
}
