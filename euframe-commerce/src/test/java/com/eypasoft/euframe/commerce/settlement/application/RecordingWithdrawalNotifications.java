package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.settlement.application.port.out.WithdrawalNotificationPort;

import java.util.ArrayList;
import java.util.List;

/** 提现通知端口的替身：记下发出了哪些通知。真实投递（提交后、去重、写进消息模块）由组合根的适配器负责。 */
final class RecordingWithdrawalNotifications implements WithdrawalNotificationPort {

    private final List<WithdrawalNotice> published = new ArrayList<>();

    @Override
    public void publish(WithdrawalNotice notice) {
        published.add(notice);
    }

    List<WithdrawalNotice> published() {
        return List.copyOf(published);
    }
}
