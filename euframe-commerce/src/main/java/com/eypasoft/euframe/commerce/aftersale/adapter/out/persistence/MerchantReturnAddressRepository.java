package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface MerchantReturnAddressRepository extends JpaRepository<MerchantReturnAddressEntity, Long> {
}
