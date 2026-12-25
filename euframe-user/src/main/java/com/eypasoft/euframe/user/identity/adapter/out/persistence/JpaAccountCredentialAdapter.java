package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Repository
public class JpaAccountCredentialAdapter implements AccountCredentialStore {

    private final UserRepository users;

    public JpaAccountCredentialAdapter(UserRepository users) {
        this.users = users;
    }

    @Override
    public Optional<Account> findActiveByEmail(String email) {
        return users.findByEmail(email).map(JpaAccountCredentialAdapter::account).filter(Account::active);
    }

    @Override
    public Optional<Account> findById(long userId) {
        return users.findById(userId).map(JpaAccountCredentialAdapter::account);
    }

    @Override
    public Optional<Account> lockById(long userId) {
        return users.findByIdForUpdate(userId).map(JpaAccountCredentialAdapter::account);
    }

    @Override
    public boolean emailTaken(String email) {
        return users.existsByEmail(email);
    }

    @Override
    @Transactional
    public void replacePassword(long userId, String passwordHash) {
        User user = users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalStateException("account disappeared: " + userId));
        user.setPassword(passwordHash);
        user.bumpTokenVersion();
        users.saveAndFlush(user);
    }

    @Override
    @Transactional
    public boolean replaceEmail(long userId, String email) {
        User user = users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalStateException("account disappeared: " + userId));
        user.setEmail(email);
        try {
            users.saveAndFlush(user);
            return true;
        } catch (DataIntegrityViolationException taken) {
            return false;
        }
    }

    private static Account account(User user) {
        return new Account(user.getId(), user.getUsername(), user.getEmail(), user.getPassword(),
                Integer.valueOf(AccountStatus.ACTIVE.code()).equals(user.getStatus()));
    }
}
