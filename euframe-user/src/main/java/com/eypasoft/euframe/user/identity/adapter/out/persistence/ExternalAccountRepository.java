package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.Set;

public interface ExternalAccountRepository extends JpaRepository<ExternalAccount, Long> {
    Optional<ExternalAccount> findByProviderAndProviderUserId(String provider, String providerUserId);
    boolean existsByUserIdAndProvider(Long userId, String provider);
    @Query("select distinct e.provider from ExternalAccount e where e.userId = :userId")
    Set<String> findProvidersByUserId(@Param("userId") Long userId);
}
