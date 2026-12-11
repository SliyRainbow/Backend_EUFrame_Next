package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

public interface ExperienceEntryRepository extends JpaRepository<ExperienceEntry, Long> {
    List<ExperienceEntry> findByUserIdOrderByCreatedAtDescIdDesc(Long userId, Pageable pageable);

    Page<ExperienceEntry> findByUserIdAndCreatedAtGreaterThanEqualOrderByCreatedAtDescIdDesc(
            Long userId, Instant since, Pageable pageable);

    @Transactional
    @Modifying
    @Query(value = """
            DELETE FROM growth.experience_entry WHERE id IN (
                SELECT e.id FROM growth.experience_entry e
                WHERE e.created_at < :cutoff
                ORDER BY e.id LIMIT :limit FOR UPDATE OF e SKIP LOCKED
            )
            """, nativeQuery = true)
    int deleteCreatedBeforeBatch(@Param("cutoff") Instant cutoff, @Param("limit") int limit);
}
