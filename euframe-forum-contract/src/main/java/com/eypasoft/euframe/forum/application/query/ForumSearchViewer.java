package com.eypasoft.euframe.forum.application.query;

/** Viewer capabilities resolved from authentication by the inbound adapter. */
public record ForumSearchViewer(Long userId, boolean vip, boolean moderator) {
    public static ForumSearchViewer anonymous() { return new ForumSearchViewer(null, false, false); }

    /** 由账号角色推出论坛阅读能力：VIP 进 VIP 版块，管理员与编辑按全站版主对待。 */
    public static ForumSearchViewer ofAccount(long userId, String role) {
        return new ForumSearchViewer(userId, "VIP".equals(role), "ADMIN".equals(role) || "EDITOR".equals(role));
    }
}
