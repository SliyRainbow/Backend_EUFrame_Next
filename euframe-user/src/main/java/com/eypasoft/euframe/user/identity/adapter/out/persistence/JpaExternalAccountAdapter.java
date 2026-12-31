package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.identity.application.port.out.ExternalAccountPersistencePort;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.Set;

@Repository
public class JpaExternalAccountAdapter implements ExternalAccountPersistencePort {
    private final ExternalAccountRepository repository;

    public JpaExternalAccountAdapter(ExternalAccountRepository repository) { this.repository = repository; }
    @Override public Optional<Long> findOwner(String provider, String providerUserId) {
        return repository.findByProviderAndProviderUserId(provider, providerUserId).map(ExternalAccount::getUserId);
    }
    @Override public boolean isBound(Long userId, String provider) { return repository.existsByUserIdAndProvider(userId, provider); }
    @Override public Set<String> boundProviders(Long userId) { return repository.findProvidersByUserId(userId); }
    @Override public void bind(Long userId, String provider, String providerUserId) {
        repository.saveAndFlush(ExternalAccount.bind(userId, provider, providerUserId));
    }
}
