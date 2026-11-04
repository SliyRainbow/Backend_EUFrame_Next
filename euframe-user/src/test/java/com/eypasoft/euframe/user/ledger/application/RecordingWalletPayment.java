package com.eypasoft.euframe.user.ledger.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.WalletPayment;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 记下每一笔扣款的钱包替身，系统商城（装扮、内容通行证）的购买测试共用。可以设成「钱不够」，
 * 按真实钱包的错误码拒绝扣款。线程安全：并发购买的集成测试也用它数扣了几次。
 */
public final class RecordingWalletPayment implements WalletPayment {

    public record Debit(long userId, String asset, BigDecimal amount, String businessType, String businessKey,
                 String description) { }

    private final List<Debit> debits = new CopyOnWriteArrayList<>();
    private volatile boolean insufficient;

    public void runOutOfMoney() {
        insufficient = true;
    }

    public List<Debit> debits() {
        return List.copyOf(debits);
    }

    @Override
    public void debitPoints(long userId, long amount, String businessType, String businessKey, String description) {
        record(new Debit(userId, "POINTS", BigDecimal.valueOf(amount), businessType, businessKey, description));
    }

    @Override
    public void debitBalance(long userId, BigDecimal amount, String businessType, String businessKey,
                             String description) {
        record(new Debit(userId, "BALANCE", amount, businessType, businessKey, description));
    }

    @Override
    public void creditBalance(long userId, BigDecimal amount, String businessType, String businessKey,
                              String description) {
        throw new UnsupportedOperationException("系统商城不往钱包里加钱");
    }

    @Override
    public void refundPoints(long userId, long amount, String businessType, String businessKey, String description) {
        throw new UnsupportedOperationException("系统商城不退积分");
    }

    @Override
    public void settlePoints(long userId, long amount, String businessType, String businessKey, String description) {
        throw new UnsupportedOperationException("系统商城没有店主结算");
    }

    private void record(Debit debit) {
        if (insufficient) throw new BusinessException(400, "wallet.balance_insufficient", "余额不足");
        debits.add(debit);
    }
}
