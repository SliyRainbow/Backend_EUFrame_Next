package com.eypasoft.euframe.system.repository;

import com.eypasoft.euframe.system.entity.SysConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SysConfigRepository extends JpaRepository<SysConfig, String> {
    // 根据需要可添加: SysConfig findByConfigKey(String key);
    // 但 JpaRepository 默认的 findById 已经够用了
}
