package com.eypasoft.euframe.system.repository;

import com.eypasoft.euframe.system.entity.ThemeEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ThemeRepository extends JpaRepository<ThemeEntity, String> {

    // 查询我的主题 (按时间倒序)
    List<ThemeEntity> findByAuthorOrderByCreateTimeDesc(String author);

    // 查询市场主题 (公开的，且不是发布者自己的，按时间倒序)
    List<ThemeEntity> findByIsPublicTrueAndAuthorNotOrderByCreateTimeDesc(String author);
}
