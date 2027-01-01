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

    /**
     * Paginates users by account status ordered by {@code id DESC}.
     * Active-user ({@code status = 1}) public directory browsing and count queries rely on the
     * partial index {@code idx_user_account_active_id}.
     */
    Page<User> findByStatusOrderByIdDesc(Integer status, Pageable pageable);

    @Query(
            value = """
                    select u from User u
                    where u.status = 1
                      and (u.usernameNormalized like concat('%', :escapedKeyword, '%') escape '\\'
                        or lower(coalesce(u.nickname, '')) like concat('%', :escapedKeyword, '%') escape '\\')
                    order by
                      case
                        when lower(coalesce(u.nickname, '')) = :keyword or u.usernameNormalized = :keyword then 0
                        when lower(coalesce(u.nickname, '')) like concat(:escapedKeyword, '%') escape '\\'
                          or u.usernameNormalized like concat(:escapedKeyword, '%') escape '\\' then 1
                        else 2
                      end asc,
                      u.id desc
                    """,
            countQuery = """
                    select count(u) from User u
                    where u.status = 1
                      and (u.usernameNormalized like concat('%', :escapedKeyword, '%') escape '\\'
                        or lower(coalesce(u.nickname, '')) like concat('%', :escapedKeyword, '%') escape '\\')
                    """
    )
    Page<User> searchPublicUsers(String keyword, String escapedKeyword, Pageable pageable);

    @Query("""
            select u from User u
            where u.usernameNormalized like concat('%', :escapedKeyword, '%') escape '\\'
               or u.emailNormalized like concat('%', :escapedKeyword, '%') escape '\\'
               or lower(coalesce(u.nickname, '')) like concat('%', :escapedKeyword, '%') escape '\\'
            """)
    Page<User> searchAdminUsers(String escapedKeyword, Pageable pageable);

    private static String normalize(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }
}
