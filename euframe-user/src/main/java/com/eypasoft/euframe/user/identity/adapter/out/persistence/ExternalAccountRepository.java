package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ExternalAccountRepository extends JpaRepository<ExternalAccount, Long> {
    Optional<ExternalAccount> findByProviderAndProviderUserId(String provider, String providerUserId);
    boolean existsByUserIdAndProvider(Long userId, String provider);
}
