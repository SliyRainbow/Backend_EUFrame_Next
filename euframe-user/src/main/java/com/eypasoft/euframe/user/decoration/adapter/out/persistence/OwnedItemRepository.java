package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface OwnedItemRepository extends JpaRepository<OwnedItemEntity, OwnedItemEntity.OwnedItemId> {

    /** 走主键 (user_id, item_id) 的前缀。 */
    @Query("select o from OwnedItemEntity o where o.id.userId = :userId")
    List<OwnedItemEntity> findByUser(@Param("userId") Long userId);

    /** 走 idx_owned_item_item。 */
    @Query("select count(o) > 0 from OwnedItemEntity o where o.id.itemId = :itemId")
    boolean existsByItem(@Param("itemId") Long itemId);

    /** 走 idx_owned_item_item。 */
    @Query("select o.id.itemId as itemId, count(o) as owners from OwnedItemEntity o "
            + "where o.id.itemId in :itemIds group by o.id.itemId")
    List<OwnerCount> countOwners(@Param("itemIds") Collection<Long> itemIds);

    interface OwnerCount {
        Long getItemId();

        Long getOwners();
    }
}
