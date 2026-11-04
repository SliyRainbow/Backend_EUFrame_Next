package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Spring Data 仓储。仅供同包适配器使用。 */
interface AccessPassRepository extends JpaRepository<AccessPassEntity, Long> {

    /** 未撤销的那一条，走部分唯一索引 uk_content_access_pass_active；是否到期由调用方判定。 */
    Optional<AccessPassEntity> findByUserIdAndRevokedAtIsNull(Long userId);
}
