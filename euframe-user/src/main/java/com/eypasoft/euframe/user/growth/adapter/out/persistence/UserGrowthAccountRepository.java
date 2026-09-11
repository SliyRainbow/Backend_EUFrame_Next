package com.eypasoft.euframe.user.growth.adapter.out.persistence;

import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface UserGrowthAccountRepository extends JpaRepository<UserGrowthAccount, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from UserGrowthAccount g where g.userId = :userId")
    Optional<UserGrowthAccount> findByUserIdForUpdate(Long userId);
}
