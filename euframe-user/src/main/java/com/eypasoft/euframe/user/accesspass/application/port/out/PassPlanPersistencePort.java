package com.eypasoft.euframe.user.accesspass.application.port.out;

import com.eypasoft.euframe.user.accesspass.domain.PassPlan;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 通行证套餐的存储端口。套餐是运营级小数据，整表读，按排序值、id 排列。 */
public interface PassPlanPersistencePort {

    Optional<PassPlan> findById(long planId);

    /** 在卖的套餐。 */
    List<PassPlan> findListed();

    /** 全部套餐（含未上架），后台用。 */
    List<PassPlan> findAll();

    /** id 为 {@link PassPlan#UNSAVED_ID} 时新建，否则覆盖。 */
    PassPlan save(PassPlan plan);

    /** 每档卖出过几次；没卖过的不在结果里。 */
    Map<Long, Long> countPurchases(Collection<Long> planIds);

    void delete(long planId);
}
