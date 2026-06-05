package com.eypasoft.euframe.content.repository;

import com.eypasoft.euframe.content.entity.ResourceFile;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ResourceFileRepository extends JpaRepository<ResourceFile, Long> {
    List<ResourceFile> findByResourceId(Long resourceId);
}
