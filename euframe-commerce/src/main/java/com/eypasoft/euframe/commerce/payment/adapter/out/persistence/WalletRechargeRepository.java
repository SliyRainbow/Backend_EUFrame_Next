package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Spring Data 仓储。只被同包的适配器调用。 */
interface WalletRechargeRepository extends JpaRepository<WalletRechargeEntity, Long> {

    Optional<WalletRechargeEntity> findByPayNo(String payNo);
}
