package com.eypasoft.euframe.system.repository;

import com.eypasoft.euframe.system.entity.StorageLocationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface StorageLocationRepository extends JpaRepository<StorageLocationEntity, Long> {

    /** Serialize configuration saves with the short transaction that first selects an upload binding. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended('system:storage-locations', 0)) AS text)", nativeQuery = true)
    String lockConfiguration();

    @Transactional(readOnly = true)
    Optional<StorageLocationEntity> findByLocationCode(String code);

    Optional<StorageLocationEntity> findFirstByEnabledTrueAndDefaultUploadTrue();

    List<StorageLocationEntity> findAllByEnabledTrueOrderByDisplayNameAsc();

    List<StorageLocationEntity> findAllByOrderByDisplayNameAsc();

    @Query("select l.locationCode from StorageLocationEntity l order by l.locationCode")
    List<String> findAllLocationCodes();

    @Modifying
    @Query("update StorageLocationEntity l set l.defaultUpload = false where l.defaultUpload = true")
    int clearDefaultUpload();
}
