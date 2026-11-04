package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/** Spring Data 仓储。仅供同包适配器使用。套餐是运营级小数据，整表读。 */
interface PassPlanRepository extends JpaRepository<PassPlanEntity, Long> {

    List<PassPlanEntity> findAllByOrderBySortOrderAscIdAsc();

    List<PassPlanEntity> findByListedTrueOrderBySortOrderAscIdAsc();

    /** 走 idx_content_access_pass_purchase_plan。 */
    @Query("select p.planId as planId, count(p) as purchases from PassPurchaseEntity p "
            + "where p.planId in :planIds group by p.planId")
    List<PurchaseCount> countPurchases(@Param("planIds") Collection<Long> planIds);

    interface PurchaseCount {
        Long getPlanId();

        Long getPurchases();
    }
}
