package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.commerce.payment.application.port.out.WalletRechargeHistoryPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WalletRechargeQueryService {
    private final WalletRechargeHistoryPort history;

    public WalletRechargeQueryService(WalletRechargeHistoryPort history) {
        this.history = history;
    }

    @Transactional(readOnly = true)
    public PageResult<WalletRechargeHistoryPort.Recharge> listMine(long userId, PageWindow window) {
        return history.findByUser(userId, window);
    }
}
