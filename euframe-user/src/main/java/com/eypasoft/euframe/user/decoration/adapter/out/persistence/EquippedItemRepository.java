package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface EquippedItemRepository extends JpaRepository<EquippedItemEntity, EquippedItemEntity.SlotId> {

    /** 走主键 (user_id, kind) 的前缀。 */
    @Query("select e from EquippedItemEntity e where e.id.userId = :userId")
    List<EquippedItemEntity> findByUser(@Param("userId") Long userId);
}
