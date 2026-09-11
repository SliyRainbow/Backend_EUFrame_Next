package com.eypasoft.euframe.user.ledger.adapter.out.persistence;

import com.eypasoft.euframe.user.ledger.adapter.out.persistence.UserWallet;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface UserWalletRepository extends JpaRepository<UserWallet, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from UserWallet w where w.userId = :userId")
    Optional<UserWallet> findByUserIdForUpdate(Long userId);
}
