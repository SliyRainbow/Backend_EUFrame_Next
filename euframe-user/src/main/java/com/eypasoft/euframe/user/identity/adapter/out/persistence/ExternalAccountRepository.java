package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.identity.adapter.out.persistence.ExternalAccount;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExternalAccountRepository extends JpaRepository<ExternalAccount, Long> {
    Optional<ExternalAccount> findByProviderAndProviderUserId(String provider, String providerUserId);
    boolean existsByProviderAndProviderUserId(String provider, String providerUserId);
    boolean existsByUserIdAndProvider(Long userId, String provider);
    List<ExternalAccount> findByUserIdIn(Collection<Long> userIds);
}
