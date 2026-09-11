package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ContentAccessPassRepository extends JpaRepository<ContentAccessPass, Long> {

    /** 未撤销的那一条（部分唯一索引保证至多一条）；是否到期由调用方判定。 */
    Optional<ContentAccessPass> findByUserIdAndRevokedAtIsNull(Long userId);
}
