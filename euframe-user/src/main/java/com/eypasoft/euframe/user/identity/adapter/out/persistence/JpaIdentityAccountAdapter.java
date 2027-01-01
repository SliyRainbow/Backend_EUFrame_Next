package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Repository
public class JpaIdentityAccountAdapter implements IdentityAccountPersistencePort {
    private final UserRepository repository;

    public JpaIdentityAccountAdapter(UserRepository repository) {
        this.repository = repository;
    }

    @Override public Optional<IdentityAccount> findById(Long id) { return repository.findById(id).map(JpaIdentityAccountAdapter::toAccount); }
    @Override public Optional<IdentityAccount> lockById(Long id) { return repository.findByIdForUpdate(id).map(JpaIdentityAccountAdapter::toAccount); }
    @Override
    public Optional<IdentityAccount> findByLogin(String account) {
        String normalized = account == null ? null : account.trim().toLowerCase(Locale.ROOT);
        return repository.findByEmailNormalized(normalized)
                .or(() -> repository.findByUsernameNormalized(normalized)).map(JpaIdentityAccountAdapter::toAccount);
    }
    @Override
    public Optional<IdentityAccount> lockByLogin(String account) {
        String normalized = account == null ? null : account.trim().toLowerCase(Locale.ROOT);
        return repository.findByEmailForUpdate(normalized)
                .or(() -> repository.findByUsernameForUpdate(normalized)).map(JpaIdentityAccountAdapter::toAccount);
    }
    @Override public List<IdentityAccount> findAllById(Collection<Long> ids) {
        return repository.findAllById(ids).stream().map(JpaIdentityAccountAdapter::toAccount).toList();
    }
    @Override public boolean existsById(Long id) { return repository.existsById(id); }
    @Override public boolean existsByUsername(String username) { return repository.existsByUsername(username); }
    @Override public boolean existsByEmail(String email) { return repository.existsByEmail(email); }
    @Override public long count() { return repository.count(); }
    @Override public IdentityAccount save(IdentityAccount account) { return toAccount(repository.saveAndFlush(toEntity(account))); }

    @Override
    public PageResult<IdentityAccount> searchPublicUsers(String keyword, PageWindow page) {
        page.offset();
        String safeKeyword = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        PageRequest pageable = PageRequest.of(page.number(), page.size());
        if (safeKeyword.isEmpty()) {
            return result(repository.findByStatusOrderByIdDesc(AccountStatus.ACTIVE.code(), pageable));
        }
        String escaped = SqlLikePatterns.escape(safeKeyword);
        return result(repository.searchPublicUsers(safeKeyword, escaped, pageable));
    }

    @Override
    public PageResult<IdentityAccount> searchAdminUsers(String keyword, PageWindow page) {
        page.offset();
        String safeKeyword = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        PageRequest pageable = PageRequest.of(page.number(), page.size(), Sort.by("id").descending());
        if (safeKeyword.isEmpty()) {
            return result(repository.findAll(pageable));
        }
        String escaped = SqlLikePatterns.escape(safeKeyword);
        return result(repository.searchAdminUsers(escaped, pageable));
    }
    private static PageResult<IdentityAccount> result(Page<User> page) {
        return new PageResult<>(page.getContent().stream().map(JpaIdentityAccountAdapter::toAccount).toList(),
                page.getTotalElements(), page.getTotalPages(), page.getNumber(), page.getSize(),
                page.isFirst(), page.isLast(), page.isEmpty(), page.getNumberOfElements());
    }

    private static IdentityAccount toAccount(User source) {
        IdentityAccount target = new IdentityAccount();
        target.setId(source.getId());
        target.setUsername(source.getUsername());
        target.setEmail(source.getEmail());
        target.setPhone(source.getPhone());
        target.setPassword(source.getPassword());
        target.setNickname(source.getNickname());
        target.setAvatar(source.getAvatar());
        target.setBanner(source.getBanner());
        target.setBio(source.getBio());
        target.setIpLocation(source.getIpLocation());
        target.setQqId(source.getQqId());
        target.setBirthday(source.getBirthday());
        target.setGender(source.getGender());
        target.setRace(source.getRace());
        target.setPrivacy(source.getPrivacy());
        target.setLocation(source.getLocation());
        target.setRole(source.getRole());
        target.setStatus(source.getStatus());
        target.setTokenVersion(source.getTokenVersion());
        target.setCreatedAt(source.getCreatedAt());
        target.setUpdatedAt(source.getUpdatedAt());
        target.setVersion(source.getVersion());
        return target;
    }

    private static User toEntity(IdentityAccount source) {
        User target = new User();
        target.setId(source.getId());
        target.setUsername(source.getUsername());
        target.setEmail(source.getEmail());
        target.setPhone(source.getPhone());
        target.setPassword(source.getPassword());
        target.setNickname(source.getNickname());
        target.setAvatar(source.getAvatar());
        target.setBanner(source.getBanner());
        target.setBio(source.getBio());
        target.setIpLocation(source.getIpLocation());
        target.setQqId(source.getQqId());
        target.setBirthday(source.getBirthday());
        target.setGender(source.getGender());
        target.setRace(source.getRace());
        target.setPrivacy(source.getPrivacy());
        target.setLocation(source.getLocation());
        target.setRole(source.getRole());
        target.setStatus(source.getStatus());
        target.setTokenVersion(source.getTokenVersion());
        target.setCreatedAt(source.getCreatedAt());
        target.setUpdatedAt(source.getUpdatedAt());
        target.setVersion(source.getVersion());
        return target;
    }
}
