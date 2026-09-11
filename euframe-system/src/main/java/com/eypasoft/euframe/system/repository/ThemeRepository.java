package com.eypasoft.euframe.system.repository;

import com.eypasoft.euframe.system.entity.ThemeEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ThemeRepository extends JpaRepository<ThemeEntity, String> {

    List<ThemeEntity> findByAuthorIdOrderByCreatedAtDesc(Long authorId);

    List<ThemeEntity> findByIsPublicTrueOrderByCreatedAtDesc();
}
