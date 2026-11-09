package com.eypasoft.euframe.commerce.application.port.in;

import java.util.Collection;
import java.util.List;

/** Batch projection for the buyer's unified order list; every result is scoped to the buyer. */
public interface BuyerOrderQuery {
    List<OrderView> findMineByIds(long buyerId, Collection<Long> orderIds);
}
