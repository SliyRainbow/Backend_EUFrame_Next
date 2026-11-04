package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface MerchantTierRepository extends JpaRepository<MerchantTierEntity, String> {

    List<MerchantTierEntity> findAllByOrderByPositionAscCodeAsc();
}
