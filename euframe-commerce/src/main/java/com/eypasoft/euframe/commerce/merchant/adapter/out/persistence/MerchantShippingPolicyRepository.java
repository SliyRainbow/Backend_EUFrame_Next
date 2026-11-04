package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface MerchantShippingPolicyRepository extends JpaRepository<MerchantShippingPolicyEntity, Long> {
}
