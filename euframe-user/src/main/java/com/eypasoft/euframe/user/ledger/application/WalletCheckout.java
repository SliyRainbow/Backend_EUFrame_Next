package com.eypasoft.euframe.user.ledger.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.WalletPayment;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 系统商城（装扮、内容通行证）用钱包结账时一模一样的那几步：校验请求标识、生成单号、按资产扣钱包。
 *
 * <p>两个商城的购买是同一个套路：先锁住买家、按请求标识查有没有成交过，再按库里的标价扣钱包、发放、记账，
 * 都在同一个事务里。锁、发放与记账各归各的子域；这里只收不随商品变的部分。</p>
 *
 * <p>余额不够的买家先去钱包充值，充值走的是商城那条在线支付——系统商城与商户商城用的是同一个钱包、
 * 同一条收款通道。</p>
 */
@Component
public class WalletCheckout {

    public static final int IDEMPOTENCY_KEY_MAX_LENGTH = 80;
    private static final DateTimeFormatter PURCHASE_NO_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final WalletPayment wallet;

    public WalletCheckout(WalletPayment wallet) {
        this.wallet = wallet;
    }

    /** 请求头 Idempotency-Key 去掉首尾空白；空的、超长的是 400。重试、双击都带同一个，只成交一次。 */
    public static String requireIdempotencyKey(String raw) {
        String key = raw == null ? "" : raw.strip();
        if (key.isEmpty() || key.length() > IDEMPOTENCY_KEY_MAX_LENGTH) {
            throw new BusinessException(400, "wallet.purchase_key_invalid", "缺少有效的请求标识，请刷新后重试");
        }
        return key;
    }

    /**
     * 单号 = 前缀 + 秒级时间（UTC）+ 8 位随机段，共 23 位；前缀让各类单号一眼可辨（充值单是 R）。
     * 真撞上单号的唯一约束，事务回滚、再点一次即可——PostgreSQL 在约束冲突之后整个事务都已作废，同事务重试没有用。
     */
    public static String newPurchaseNo(char prefix, Instant now) {
        return prefix + PURCHASE_NO_TIME.format(LocalDateTime.ofInstant(now, ZoneOffset.UTC))
                + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * 按扣款的资产从钱包里扣。单号就是钱包流水的幂等键：同一笔重放不会扣第二次。
     * 余额或积分不够是钱包抛出的 400（wallet.balance_insufficient），调用方的整个事务随之回滚。
     */
    public void pay(long userId, WalletCharge charge, String businessType, String purchaseNo, String description) {
        switch (charge.asset()) {
            case POINTS -> wallet.debitPoints(userId, charge.points(), businessType, purchaseNo, description);
            case BALANCE -> wallet.debitBalance(userId, charge.amount(), businessType, purchaseNo, description);
        }
    }
}
