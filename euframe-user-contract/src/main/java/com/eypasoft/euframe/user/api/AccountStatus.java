package com.eypasoft.euframe.user.api;

/**
 * 账号状态：identity.user_account.status 里存的是 {@link #code()}（由 ck_user_account_status 约束）。
 *
 * <p>一个状态回答三个问题：能不能登录（{@link #canSignIn()}，只有正常账号），
 * 名下的内容给不给别人看（{@link #inGoodStanding()}，封禁以外都给），
 * 算不算一个人（{@link #isPerson()}，系统占位以外都算）。</p>
 */
public enum AccountStatus {
    /** 封禁：不能登录，名下内容对别人屏蔽 */
    BANNED(0),
    /** 正常 */
    ACTIVE(1),
    /**
     * 系统占位：不对应真人，比如承接老站游客评论的「历史访客」。不能登录（没人拥有它），
     * 名下内容照常展示；后台不能修改它，别人也不能关注它。
     */
    SYSTEM(2);

    private final int code;

    AccountStatus(int code) {
        this.code = code;
    }

    /** 库里存的整数 */
    public int code() {
        return code;
    }

    /** 能登录、能以自己的身份行动 */
    public boolean canSignIn() {
        return this == ACTIVE;
    }

    /** 没被封禁：名下内容照常展示 */
    public boolean inGoodStanding() {
        return this != BANNED;
    }

    /** 对应一个真人（封禁的也是人）：按人数的统计只数这些，见 {@link AccountStandingSql#isPerson} */
    public boolean isPerson() {
        return this != SYSTEM;
    }

    /** 库里的整数 → 状态；认不出的（含 null）按封禁处理：失败方向是收紧，与 {@link AccountStandingSql} 一致。 */
    public static AccountStatus of(Integer code) {
        if (code != null) {
            for (AccountStatus status : values()) {
                if (status.code == code) return status;
            }
        }
        return BANNED;
    }
}
