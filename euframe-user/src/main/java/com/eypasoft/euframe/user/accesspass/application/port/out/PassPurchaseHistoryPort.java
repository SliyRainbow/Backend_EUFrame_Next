package com.eypasoft.euframe.user.accesspass.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import java.math.BigDecimal;
import java.time.Instant;

/** 普通购买记录查询；来源不改变归属、分页或展示入口。 */
public interface PassPurchaseHistoryPort {
    PageResult<Purchase> findByUser(long userId, PageWindow window);

    java.util.Optional<String> nameForGrant(long userId, Instant grantedAt);

    record Purchase(long id, String purchaseNo, String name, String rating, Integer durationDays,
                    String paymentMethod, Long paidPoints, BigDecimal paidAmount, Instant expiresAt,
                    boolean expiryKnown, Instant createdAt) { }
}
