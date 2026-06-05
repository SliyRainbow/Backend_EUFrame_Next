package com.eypasoft.euframe.content.repository;

import com.eypasoft.euframe.content.entity.ResourceFavorite;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface ResourceFavoriteRepository extends JpaRepository<ResourceFavorite, Long> {
    boolean existsByUserIdAndResourceId(Long userId, Long resourceId);
    void deleteByUserIdAndResourceId(Long userId, Long resourceId);

    @Modifying
    @Query("delete from ResourceFavorite rf where rf.userId = :userId and rf.resourceId = :resourceId")
    int deleteByUserIdAndResourceIdReturning(Long userId, Long resourceId);

    long countByResourceId(Long resourceId);
}

