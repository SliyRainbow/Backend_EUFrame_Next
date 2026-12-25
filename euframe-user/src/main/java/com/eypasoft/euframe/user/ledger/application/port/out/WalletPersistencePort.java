package com.eypasoft.euframe.user.ledger.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletBalance;
import com.eypasoft.euframe.user.ledger.domain.WalletHistoryEntry;
import com.eypasoft.euframe.user.ledger.domain.WalletMovement;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.List;
import java.math.BigDecimal;

/**
 * 钱包持久化出站端口。
 *
 * <p>接口只使用领域类型：JPA 实体、Spring Data 的 Page/Pageable 都不得出现在签名里，
 * 否则应用层又会被绑回具体的持久化技术。</p>
 */
public interface WalletPersistencePort {

    boolean exists(long userId);

    /** 创建新钱包，调用者需与所属账号创建处于同一事务。 */
    void create(long userId, WalletBalance opening);

    Optional<WalletBalance> find(long userId);

    Map<Long, WalletBalance> findAll(Collection<Long> userIds);

    /**
     * 取余额并加悲观锁，供同一事务内的写路径使用。
     *
     * @return 钱包不存在时为空；调用方负责抛出业务异常
     */
    Optional<WalletBalance> lockForUpdate(long userId);

    void save(long userId, WalletBalance balance);

    /** At most one row per asset/key. Caller holds the wallet lock before deciding a replay. */
    List<RecordedChange> findChanges(long userId, String businessKey);

    record RecordedChange(WalletAsset asset, BigDecimal amount, BigDecimal after,
                          String businessType, Long operatorUserId, String description) { }

    /** 追加一条流水。金额三元组来自聚合，适配器不得再自行计算。 */
    void appendEntry(long userId, WalletMovement movement, String businessType, String businessKey,
                     Long operatorUserId, String description);

    PageResult<WalletHistoryEntry> history(long userId, WalletAsset asset, PageWindow window);
}
