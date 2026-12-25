package com.eypasoft.euframe.user.accesspass.application.port.out;

import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;

import java.util.Optional;

/** 通行证购买记录的存储端口。只增不改。 */
public interface PassPurchasePersistencePort {

    Optional<PassPurchase> findByIdempotencyKey(long userId, String idempotencyKey);

    PassPurchase save(PassPurchase purchase);
}
