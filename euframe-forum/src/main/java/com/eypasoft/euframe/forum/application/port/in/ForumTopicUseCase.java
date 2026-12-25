package com.eypasoft.euframe.forum.application.port.in;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface ForumTopicUseCase {
    /**
     * boardSlug 为空表示全站流；仅首页（cursor 为空）返回置顶列表。
     * filter 与 sort 正交：filter 决定「取哪些帖子」，sort 决定「怎么排」。
     * FOLLOWING 依赖 viewerId；未登录时返回空列表而不是全站流。
     */
    /** viewer 参与版块级阅读权限过滤：受限版块的帖子不该出现在没资格的人的列表里。 */
    TopicPage listTopics(String boardSlug, TopicSort sort, TopicFilter filter, Viewer viewer,
                         String cursor, int size);
    /** subjectId 限定跨帖话题，其他筛选与分页规则保持一致。 */
    TopicPage listTopics(String boardSlug, TopicSort sort, TopicFilter filter, Viewer viewer,
                         String cursor, int size, Long subjectId);
    /**
     * PENDING/REJECTED/DRAFT 仅作者可见；阅读门槛与内联隐藏块按 viewer 语境裁剪正文。
     * viewKey 非空时按 (viewer, 天) 去重计浏览；空则不计。
     */
    TopicDetail getTopic(long topicId, Viewer viewer, String viewKey);
    /** 同版块的最新活跃帖（排除自身），用于详情页推荐。 */
    List<TopicSummary> listRelated(long topicId, int size, Viewer viewer);
    /** draft=true 存草稿（仅作者可见，不计数）；否则按先审后发判定 PENDING/PUBLISHED。 */
    TopicDetail createTopic(Viewer actor, CreateTopic command);
    /**
     * 作者编辑。DRAFT 可改版块/类型/投票；其余状态仅正文域字段。
     * REJECTED 编辑后自动重新送审（或直接发布）；PUBLISHED 编辑不重审（发布即见 + 事后管理）。
     */
    TopicDetail updateTopic(Viewer actor, long topicId, UpdateTopic command);
    /** 草稿发布：重新校验禁言与当前版块发帖权限后执行 DRAFT → PENDING/PUBLISHED。 */
    TopicDetail publishTopic(Viewer actor, long topicId);
    /** 作者软删（任意非 DELETED 状态）。 */
    void deleteOwnTopic(long authorId, long topicId);
    /** 我的帖子：全部状态（不含 DELETED），可按单一状态过滤；游标 (created_at, id)。 */
    TopicPage listMine(long authorId, String status, String cursor, int size);
    /** 某作者公开发布的帖子（个人主页）；游标 (created_at, id)。 */
    TopicPage listByAuthor(long authorId, String cursor, int size, Viewer viewer);
    /** 我收藏的帖子，按收藏时间倒序；游标 (favorited_at, topic_id)。 */
    TopicPage listFavorites(long userId, String cursor, int size, Viewer viewer);
    ReactionStatus setFavorite(long topicId, Viewer viewer, boolean active);
    /**
     * 治理队列列表（版主待审）：按状态取，限定在 boardIds 内；allBoards=true 时不限版块。
     * 放在这里而不是 ModerateBoardUseCase：列表的作者/标签装配逻辑都在本服务里，不该复制一份。
     */
    TopicPage listForModeration(String status, Collection<Long> boardIds, boolean allBoards,
                                String cursor, int size);

    /** 提问帖作者采纳一条主楼回复为最佳答案。 */
    void acceptReply(long topicId, long replyId, long actorId);

    /** 采纳答案；byModerator=true 时跳过"只有楼主"这一条（版主代为采纳，判权已在调用方做过）。 */
    void acceptReply(long topicId, long replyId, long actorId, boolean byModerator);
    /** 对帖子的投票投出所选选项；单选/PK 恰好一个，多选一到全部。 */
    PollView votePoll(long topicId, Viewer viewer, List<Long> optionIds);

    /** SCORE = 最高评分，对齐老站论坛首页的同名栏目 */
    enum TopicSort { LATEST_REPLY, NEWEST, HOT, SCORE }

    /**
     * 列表栏目筛选。对齐老站（子比）论坛首页的栏目：全部 / 精华 / 问答 / 已解决 / 投票 / 我关注的版块。
     * 与排序正交，可任意组合。
     */
    enum TopicFilter { ALL, FEATURED, QUESTION, SOLVED, POLL, FOLLOWING }

    enum TopicType { DISCUSSION, QUESTION }

    /** 请求方语境：入站适配器从认证信息解析，应用层不接触安全框架。 */
    record Viewer(Long id, boolean vip, boolean moderator) {
        public static final Viewer GUEST = new Viewer(null, false, false);
        public boolean present() { return id != null && id > 0; }
    }

    record PollSpec(String kind, Integer durationDays, List<String> options, boolean keepDeadline) {
        public PollSpec { options = options == null ? List.of() : List.copyOf(options); }
    }

    record CreateTopic(
            String boardSlug,
            String title,
            String content,
            TopicType type,
            String coverImage,
            String topicName,
            List<String> tagNames,
            String viewAccess,
            PollSpec poll,
            boolean draft
    ) {
        public CreateTopic { tagNames = tagNames == null ? List.of() : List.copyOf(tagNames); }
    }

    /** boardSlug/type/poll 仅草稿可改；置 null 表示对应字段不变（poll 例外：草稿传入即整体替换）。 */
    record UpdateTopic(
            String boardSlug,
            String title,
            String content,
            TopicType type,
            String coverImage,
            String topicName,
            List<String> tagNames,
            String viewAccess,
            PollSpec poll,
            Long expectedVersion
    ) {
        public UpdateTopic { tagNames = tagNames == null ? null : List.copyOf(tagNames); }

        public UpdateTopic(String boardSlug, String title, String content, TopicType type,
                           String coverImage, String topicName, List<String> tagNames,
                           String viewAccess, PollSpec poll) {
            this(boardSlug, title, content, type, coverImage, topicName, tagNames, viewAccess, poll, null);
        }
    }

    record LabelView(String id, String kind, String name) { }

    record PollOptionView(String id, String label, long voteCount) { }

    record PollView(
            String id,
            String kind,
            Instant endAt,
            boolean ended,
            long voterCount,
            List<PollOptionView> options,
            List<String> votedOptionIds
    ) {
        public PollView {
            options = List.copyOf(options);
            votedOptionIds = List.copyOf(votedOptionIds);
        }
    }

    record TopicSummary(
            String id,
            String boardSlug,
            String boardName,
            String type,
            String status,
            boolean solved,
            String title,
            String excerpt,
            String coverImage,
            AuthorView author,
            List<LabelView> labels,
            String pinnedScope,
            boolean featured,
            boolean locked,
            long viewCount,
            long replyCount,
            long favoriteCount,
            int scoreTotal,
            Instant lastReplyAt,
            Instant createdAt
    ) {
        public TopicSummary { labels = List.copyOf(labels); }
    }

    record TopicDetail(
            String id,
            String boardSlug,
            String boardName,
            String type,
            boolean solved,
            String acceptedReplyId,
            String status,
            String title,
            /** 无阅读权限时为空串，由 viewAccess/accessible 说明原因。 */
            String contentHtml,
            String coverImage,
            String viewAccess,
            /** 帖子自身的阅读设置，编辑回填使用此值。 */
            String topicViewAccess,
            boolean accessible,
            AuthorView author,
            List<LabelView> labels,
            PollView poll,
            String pinnedScope,
            boolean featured,
            boolean locked,
            long viewCount,
            long replyCount,
            long favoriteCount,
            boolean favorited,
            int scoreTotal,
            /** 当前访客给这帖打的净分，未登录或没打过是 0 */
            int myScore,
            Instant createdAt,
            /** 作者账号已被封禁：版主和管理员看到原文与提示，别人看到的是屏蔽提示 */
            boolean authorBanned,
            /** 这位查看者看到的是屏蔽提示：标题、正文、标签、投票都已去掉（见 BannedAuthorContent） */
            boolean contentMasked,
            long version
    ) {
        public TopicDetail { labels = List.copyOf(labels); }
    }

    record TopicPage(List<TopicSummary> pinned, List<TopicSummary> items, String nextCursor, boolean hasMore) {
        public TopicPage {
            pinned = List.copyOf(pinned);
            items = List.copyOf(items);
        }
    }

    record AuthorView(String id, String displayName, String avatarUrl, Integer level) {
        public AuthorView(String id, String displayName, String avatarUrl) {
            this(id, displayName, avatarUrl, null);
        }
    }

    record ReactionStatus(boolean active, long count) { }
}
