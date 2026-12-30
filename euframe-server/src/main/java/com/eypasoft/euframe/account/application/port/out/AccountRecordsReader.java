package com.eypasoft.euframe.account.application.port.out;

import com.eypasoft.euframe.account.application.AccountOrderView;
import com.eypasoft.euframe.account.application.WalletRecordView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

/** Read-only account projection spanning purchases, recharge payments and wallet entries. */
public interface AccountRecordsReader {
    default PageResult<OrderReference> orders(long userId, OrderStatus status, PageWindow window) {
        return orders(userId, status, null, window);
    }

    PageResult<OrderReference> orders(long userId, OrderStatus status, String keyword, PageWindow window);
    PageResult<WalletRecordView> wallet(long userId, String asset, PageWindow window);

    record OrderReference(long id, AccountOrderView.Kind kind, AccountOrderView.PassOrder pass) { }
}
