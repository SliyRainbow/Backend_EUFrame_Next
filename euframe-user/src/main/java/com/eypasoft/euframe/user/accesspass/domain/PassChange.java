package com.eypasoft.euframe.user.accesspass.domain;

/** 一次购买对通行证做了什么。取值与 {@code ck_content_access_pass_purchase_change} 一致。 */
public enum PassChange {
    /** 原来没有（或已到期）：从现在起新开。 */
    GRANT,
    /** 同一分级：从当前到期时刻往后顺延。 */
    EXTEND,
    /** 更高的分级：从现在起替换原来的。 */
    UPGRADE
}
