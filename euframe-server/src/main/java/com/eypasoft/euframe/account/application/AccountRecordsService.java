package com.eypasoft.euframe.account.application;

import com.eypasoft.euframe.account.application.port.out.AccountRecordsReader;
import com.eypasoft.euframe.commerce.application.port.in.BuyerOrderQuery;
import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Composes account read models while each business module retains its own writes and state transitions. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class AccountRecordsService {
    private final AccountRecordsReader records;
    private final BuyerOrderQuery orders;

    public AccountRecordsService(AccountRecordsReader records, BuyerOrderQuery orders) {
        this.records = records;
        this.orders = orders;
    }

    public PageResult<AccountOrderView> orders(long userId, OrderStatus status, PageWindow window) {
        return orders(userId, status, null, window);
    }

    public PageResult<AccountOrderView> orders(long userId, OrderStatus status, String keyword, PageWindow window) {
        String normalizedKeyword = normalizeKeyword(keyword);
        var page = records.orders(userId, status, normalizedKeyword, window);
        var ids = page.content().stream().filter(row -> row.kind() == AccountOrderView.Kind.SHOP)
                .map(AccountRecordsReader.OrderReference::id).toList();
        Map<Long, OrderView> details = orders.findMineByIds(userId, ids).stream()
                .collect(Collectors.toMap(OrderView::id, Function.identity()));
        return page.map(row -> {
            if (row.kind() == AccountOrderView.Kind.SHOP && !details.containsKey(row.id())) {
                throw new IllegalStateException("Buyer order projection is inconsistent");
            }
            return new AccountOrderView(row.kind().name() + ":" + row.id(), row.kind(),
                    row.kind() == AccountOrderView.Kind.SHOP ? details.get(row.id()) : null, row.pass());
        });
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null) return null;
        String trimmed = keyword.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public PageResult<WalletRecordView> wallet(long userId, String asset, PageWindow window) {
        if (!"BALANCE".equals(asset) && !"POINTS".equals(asset)) throw new BusinessException(400, "资产类型无效");
        return records.wallet(userId, asset, window);
    }
}
