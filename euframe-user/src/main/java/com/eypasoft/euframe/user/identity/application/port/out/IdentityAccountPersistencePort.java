package com.eypasoft.euframe.user.identity.application.port.out;

import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Account storage. Writes join the use case transaction and preserve optimistic version checks. */
public interface IdentityAccountPersistencePort {
    Optional<IdentityAccount> findById(Long id);
    Optional<IdentityAccount> lockById(Long id);
    default Optional<IdentityAccount> findByLogin(String account) {
        return lockByLogin(account);
    }
    Optional<IdentityAccount> lockByLogin(String account);
    List<IdentityAccount> findAllById(Collection<Long> ids);
    boolean existsById(Long id);
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
    long count();
    IdentityAccount save(IdentityAccount account);
    PageResult<IdentityAccount> searchPublicUsers(String keyword, PageWindow page);
    PageResult<IdentityAccount> searchAdminUsers(String keyword, PageWindow page);
}
