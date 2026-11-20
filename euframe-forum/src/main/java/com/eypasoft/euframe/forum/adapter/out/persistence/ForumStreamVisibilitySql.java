package com.eypasoft.euframe.forum.adapter.out.persistence;

/** 帖子流与话题发现共同使用的版块可见条件，参数由认证信息生成。 */
final class ForumStreamVisibilitySql {
    static final String BOARD_ACCESS = """
            b.status = 'ACTIVE' AND (b.view_access = 'PUBLIC'
                OR (b.view_access = 'SIGNIN' AND CAST(:viewerId AS bigint) IS NOT NULL)
                OR (b.view_access = 'VIP' AND :viewerVip))
            """;

    private ForumStreamVisibilitySql() { }
}
