package com.eypasoft.euframe.forum.application.port.out;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;

public interface ForumTopicPersistencePort {
    /** boardId 为空表示全站；置顶帖只在流首页单独取。 */
    /** viewerVip 参与版块级阅读权限过滤（VIP 版块）。 */
    List<TopicRecord> listPinned(Long boardId, StreamFilter filter, Long viewerId, boolean viewerVip);
    List<TopicRecord> listStream(Long boardId, StreamSort sort, StreamFilter filter, Long viewerId, boolean viewerVip,
                                 StreamCursor cursor, int limit);
    List<TopicRecord> listStream(Long boardId, StreamSort sort, StreamFilter filter, Long viewerId, boolean viewerVip,
                                 StreamCursor cursor, int limit, Long subjectId);
    /** 不过滤状态；可见性判断在应用层（PENDING/REJECTED/DRAFT 仅作者可见）。 */
    Optional<TopicRecord> findById(long topicId);
    /** 仅查询状态，避免每次检索素材都读取帖子正文。 */
    Optional<String> findStatus(long topicId);
    /** Serialize editing, moving, publishing and moderation against the same topic row. */
    Optional<TopicRecord> findByIdForUpdate(long topicId);
    /** 同版块最新活跃的已发布帖（排除 excludeId），供详情页推荐。 */
    List<TopicRecord> listRelated(long boardId, long excludeId, int limit);
    /** 作者维度列表（我的帖子/个人主页），(created_at, id) keyset，statuses 过滤。 */
    List<TopicRecord> listByAuthor(long authorId, Collection<String> statuses, StreamCursor cursor, int limit, ForumSearchViewer viewer);
    /**
     * 若干作者已发布的帖子（关注动态），按 (published_at, id) 倒序；before 为 keyset 上界，null 从最新开始。
     * 版块级阅读权限与帖子流同一口径：查看者进不去的版块里的帖子不列出来。
     */
    List<TopicRecord> listPublishedByAuthors(Collection<Long> authorIds, TimelineBound before, int limit, ForumSearchViewer viewer);
    /** 用户收藏的已发布帖，按收藏时间倒序，(favorited_at, topic_id) keyset。 */
    List<FavoriteRecord> listFavorites(long userId, StreamCursor cursor, int limit, ForumSearchViewer viewer);
    long countPublishedByAuthor(long authorId);
    /**
     * 该用户收藏了多少个帖子。
     *
     * <p>只数还看得见的：帖子被删或被隐藏之后，收藏记录还在，但对收藏者来说
     * 那一条已经不存在了——把它算进「我的收藏」只会让数字对不上他能看到的东西。</p>
     */
    long countFavoritesByUser(long userId);

    /** Returns published and optional favorite topic counts for a user profile. */
    default UserTopicCounts countUserTopics(long userId, boolean includeFavorites) {
        long published = countPublishedByAuthor(userId);
        long favorites = includeFavorites ? countFavoritesByUser(userId) : 0L;
        return new UserTopicCounts(published, favorites);
    }

    record UserTopicCounts(long publishedCount, long favoriteCount) { }
    long insertTopic(NewTopic topic);
    /** 正文域字段更新（草稿另可换版块/类型）；null 字段不变。返回是否命中。 */
    boolean updateContent(long topicId, TopicContentPatch patch);
    /**
     * 原子状态迁移：status ∈ fromStatuses 时置为 toStatus，并按是否跨越 PUBLISHED
     * 边界同步版块 topic_count / reply_count（帖子自身 reply_count 随行迁移）。
     * 返回迁移前状态；未命中为空。
     */
    Optional<String> changeStatus(long topicId, Collection<String> fromStatuses, String toStatus);
    /** 置顶/精华/锁定；null 字段不变。返回是否命中。 */
    boolean updateModerationFlags(long topicId, String pinnedScope, Boolean featured, Boolean locked);
    /** 管理端全量列表（offset 分页，keyword 匹配标题）；status 为空时排除 DELETED。 */
    List<TopicRecord> pageForAdmin(String status, Long boardId, String keyword, int offset, int limit);
    long countForAdmin(String status, Long boardId, String keyword);
    /** 站内搜索：PUBLISHED 帖按标题/正文 ILIKE，最近活跃优先。 */
    List<TopicRecord> searchPublished(String keyword, long offset, int limit, ForumSearchViewer viewer);
    long countPublishedByKeyword(String keyword, ForumSearchViewer viewer);
    /** (viewer, 天) 去重标记；首次标记返回 true。 */
    boolean tryMarkViewed(long topicId, String viewerKey, LocalDate day);
    void increaseViewCount(long topicId);

    /**
     * 原子记录 (viewer, 天) 浏览去重标记并在首次命中时递增已发布帖子的浏览量。
     * 首次记录并递增返回 true；同日重复浏览或帖子非 PUBLISHED 返回 false。
     */
    default boolean recordUniqueView(long topicId, String viewerKey, LocalDate day) {
        if (!tryMarkViewed(topicId, viewerKey, day)) {
            return false;
        }
        increaseViewCount(topicId);
        return true;
    }

    int purgeViewMarksBefore(LocalDate day);
    boolean hasFavorite(long topicId, long userId);
    /** 这些帖子里被该用户收藏的那几条（走 topic_favorite 主键）。 */
    java.util.Set<Long> findFavoritedTopicIds(long userId, Collection<Long> topicIds);
    Optional<ReactionResult> addFavorite(long topicId, long userId);
    Optional<ReactionResult> removeFavorite(long topicId, long userId);
    /** 采纳主楼回复；仅提问帖且尚未采纳时生效，返回是否更新。 */
    boolean acceptReply(long topicId, long replyId);

    enum StreamSort { LATEST_REPLY, NEWEST, HOT, SCORE }

    /** 列表栏目筛选，与排序正交。FOLLOWING 需要 viewerId。 */
    enum StreamFilter { ALL, FEATURED, QUESTION, SOLVED, POLL, FOLLOWING }

    /** 时间流用 (at, id)；热度流用 (score, id)；首页传 null。 */
    record StreamCursor(Instant at, Long score, long id) {
        public static StreamCursor byTime(Instant at, long id) { return new StreamCursor(at, null, id); }
        public static StreamCursor byScore(long score, long id) { return new StreamCursor(null, score, id); }
    }

    record NewTopic(
            long boardId,
            long authorId,
            String type,
            String title,
            String contentHtml,
            String coverImage,
            String status,
            String viewAccess
    ) { }

    /** null 表示不修改；boardId/type 仅草稿编辑路径会带值。 */
    record TopicContentPatch(
            Long boardId,
            String type,
            String title,
            String contentHtml,
            String coverImage,
            String viewAccess,
            Long expectedVersion
    ) {
        public TopicContentPatch(Long boardId, String type, String title, String contentHtml,
                                 String coverImage, String viewAccess) {
            this(boardId, type, title, contentHtml, coverImage, viewAccess, null);
        }
    }

    record FavoriteRecord(TopicRecord topic, Instant favoritedAt) { }

    record TopicRecord(
            long id,
            long boardId,
            String boardSlug,
            String boardName,
            long authorId,
            String type,
            Long acceptedReplyId,
            String title,
            String contentHtml,
            String coverImage,
            String status,
            String viewAccess,
            boolean locked,
            String pinnedScope,
            boolean featured,
            long viewCount,
            long replyCount,
            long favoriteCount,
            int scoreTotal,
            int hotScore,
            /** 所属版块的阅读权限（PUBLIC/SIGNIN/VIP），帖子可见性要一并判 */
            String boardViewAccess,
            Instant lastReplyAt,
            Instant createdAt,
            /** 第一次发布的时间；草稿、待审的帖子为 null */
            Instant publishedAt,
            /** 隐藏块之外的前几张配图（可重建投影）；是否可以给人看由调用方按阅读权限决定 */
            List<String> previewImages,
            /** 作者没被封禁（AccountStandingSql 判定）；封禁作者的帖子只有版主和管理员看得到原文 */
            boolean authorInGoodStanding,
            /** 所属版块当前是否处于启用状态（ACTIVE） */
            boolean boardActive,
            /** 乐观编辑版本 */
            long version
    ) {
        public TopicRecord {
            previewImages = previewImages == null ? List.of() : List.copyOf(previewImages);
        }

        public TopicRecord(
                long id, long boardId, String boardSlug, String boardName, long authorId, String type,
                Long acceptedReplyId, String title, String contentHtml, String coverImage, String status,
                String viewAccess, boolean locked, String pinnedScope, boolean featured, long viewCount,
                long replyCount, long favoriteCount, int scoreTotal, int hotScore, String boardViewAccess,
                Instant lastReplyAt, Instant createdAt, Instant publishedAt, List<String> previewImages,
                boolean authorInGoodStanding
        ) {
            this(id, boardId, boardSlug, boardName, authorId, type, acceptedReplyId, title, contentHtml,
                    coverImage, status, viewAccess, locked, pinnedScope, featured, viewCount, replyCount,
                    favoriteCount, scoreTotal, hotScore, boardViewAccess, lastReplyAt, createdAt, publishedAt,
                    previewImages, authorInGoodStanding, true, 0);
        }

        public TopicRecord(
                long id, long boardId, String boardSlug, String boardName, long authorId, String type,
                Long acceptedReplyId, String title, String contentHtml, String coverImage, String status,
                String viewAccess, boolean locked, String pinnedScope, boolean featured, long viewCount,
                long replyCount, long favoriteCount, int scoreTotal, int hotScore, String boardViewAccess,
                Instant lastReplyAt, Instant createdAt, Instant publishedAt, List<String> previewImages,
                boolean authorInGoodStanding, boolean boardActive
        ) {
            this(id, boardId, boardSlug, boardName, authorId, type, acceptedReplyId, title, contentHtml,
                    coverImage, status, viewAccess, locked, pinnedScope, featured, viewCount, replyCount,
                    favoriteCount, scoreTotal, hotScore, boardViewAccess, lastReplyAt, createdAt, publishedAt,
                    previewImages, authorInGoodStanding, boardActive, 0);
        }
    }

    record ReactionResult(boolean active, long count) { }

    /**
     * 治理队列：某状态的帖子，限定在给定版块内，按创建时间**正序**（先到先审）。
     * boardIds 为空表示不限版块（全站管理员）。
     */
    List<TopicRecord> listByStatusForBoards(String status, Collection<Long> boardIds, StreamCursor cursor, int limit);

    /** 把帖子移到另一个版块，并重算两个版块的计数。返回是否真的移动过。 */
    boolean moveToBoard(long topicId, long targetBoardId);

    /** 重算单个帖子的热度排序值（静态互动分 + 随时间衰减的新帖加成）。 */
    void syncHotScore(long topicId);

    /** 重算所有已发布帖子的热度排序值；由定时任务调用，对齐老站 10 分钟的缓存周期。 */
    int syncAllHotScores();

    /** 获取作者级事务排他锁，串行化同一账号并发发帖上限校验。 */
    default void lockAuthorPostingWindow(long authorId) {
    }

    /** 统计作者在指定时间窗口内已提交（非草稿）的帖子数量。 */
    default long countSubmittedBetween(long authorId, Instant fromInclusive, Instant toExclusive) {
        return 0L;
    }
}
