package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchaseHistoryPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PassPurchaseHistoryService {
    private final PassPurchaseHistoryPort history;

    public PassPurchaseHistoryService(PassPurchaseHistoryPort history) {
        this.history = history;
    }

    @Transactional(readOnly = true)
    public PageResult<PassPurchaseHistoryPort.Purchase> listMine(long userId, PageWindow window) {
        return history.findByUser(userId, window);
    }
}
