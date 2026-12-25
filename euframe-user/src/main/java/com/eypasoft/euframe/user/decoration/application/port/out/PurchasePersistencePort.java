package com.eypasoft.euframe.user.decoration.application.port.out;

import com.eypasoft.euframe.user.decoration.domain.Purchase;

import java.util.Optional;

/** 购买记录的存储端口。只增不改。 */
public interface PurchasePersistencePort {

    Optional<Purchase> findByIdempotencyKey(long userId, String idempotencyKey);

    Purchase save(Purchase purchase);
}
