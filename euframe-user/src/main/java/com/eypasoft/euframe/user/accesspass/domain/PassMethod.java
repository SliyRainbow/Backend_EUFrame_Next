package com.eypasoft.euframe.user.accesspass.domain;

/** 当前这张通行证最近一次是怎么来的。取值与 {@code ck_content_access_pass_method} 一致。 */
public enum PassMethod {
    /** 老站会员迁移（V35）。 */
    LEGACY_VIP,
    /** 管理员授予或调整。 */
    ADMIN_GRANT,
    /** 用户在用户中心用钱包买下（或续期、升级）。 */
    PURCHASE
}
