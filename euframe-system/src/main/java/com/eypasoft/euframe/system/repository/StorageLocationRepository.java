package com.eypasoft.euframe.system.repository;

import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface StorageLocationRepository extends JpaRepository<StorageLocationEntity, Long> {
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    Optional<StorageLocationEntity> findByLocationCode(String code);
    Optional<StorageLocationEntity> findFirstByEnabledTrueAndDefaultUploadTrue();
    List<StorageLocationEntity> findAllByEnabledTrueOrderByDisplayNameAsc();
    List<StorageLocationEntity> findAllByOrderByDisplayNameAsc();
    @Modifying @Query("update StorageLocationEntity l set l.defaultUpload=false where l.defaultUpload=true")
    int clearDefaultUpload();
}
