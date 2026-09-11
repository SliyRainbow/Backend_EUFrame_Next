package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import com.eypasoft.euframe.user.growth.adapter.out.persistence.ExperienceEntry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ExperienceEntryRepository extends JpaRepository<ExperienceEntry, Long> {
    List<ExperienceEntry> findByUserIdOrderByCreatedAtDescIdDesc(Long userId, Pageable pageable);
}
