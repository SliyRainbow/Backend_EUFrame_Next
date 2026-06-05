package com.eypasoft.euframe.content.repository;

import com.eypasoft.euframe.content.entity.Danmaku;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DanmakuRepository extends JpaRepository<Danmaku, Long> {
    List<Danmaku> findByResourceIdOrderByVideoTimeAsc(Long resourceId);
}