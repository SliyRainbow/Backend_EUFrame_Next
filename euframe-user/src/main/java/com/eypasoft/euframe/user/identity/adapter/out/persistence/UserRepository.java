package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Locale;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsernameNormalized(String usernameNormalized);
    Optional<User> findByEmailNormalized(String emailNormalized);
    boolean existsByUsernameNormalized(String usernameNormalized);
    boolean existsByEmailNormalized(String emailNormalized);

    default Optional<User> findByUsername(String username) {
        return findByUsernameNormalized(normalize(username));
    }

    default Optional<User> findByEmail(String email) {
        return findByEmailNormalized(normalize(email));
    }

    default boolean existsByUsername(String username) {
        return existsByUsernameNormalized(normalize(username));
    }

    default boolean existsByEmail(String email) {
        return existsByEmailNormalized(normalize(email));
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.emailNormalized = :account")
    Optional<User> findByEmailForUpdate(String account);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.usernameNormalized = :account")
    Optional<User> findByUsernameForUpdate(String account);

    Page<User> findByNicknameContainingIgnoreCase(String nickname, Pageable pageable);

    @Query("""
            select u from User u
            where u.status = 1
              and (:keyword = ''
                or u.usernameNormalized like concat('%', :keyword, '%')
                or lower(coalesce(u.nickname, '')) like concat('%', :keyword, '%'))
            """)
    Page<User> searchPublicUsers(String keyword, Pageable pageable);

    @Query("""
            select u from User u
            where :keyword = ''
               or u.usernameNormalized like concat('%', :keyword, '%')
               or u.emailNormalized like concat('%', :keyword, '%')
               or lower(coalesce(u.nickname, '')) like concat('%', :keyword, '%')
            """)
    Page<User> searchAdminUsers(String keyword, Pageable pageable);

    private static String normalize(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }
}
