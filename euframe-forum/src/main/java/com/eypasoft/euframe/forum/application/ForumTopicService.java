package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.PageSizePolicy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort.PollRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.LabelRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.FavoriteRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.NewTopic;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamCursor;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamFilter;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamSort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicContentPatch;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicScorePersistencePort;
import com.eypasoft.euframe.moderation.application.port.in.SpeechGuard;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class ForumTopicService implements ForumTopicUseCase {
    private static final int MAX_TAGS = 5;
    private static final int MIN_POLL_OPTIONS = 2;
    private static final int MAX_POLL_OPTIONS = 8;
    private static final Set<String> VIEW_ACCESS_VALUES = Set.of("PUBLIC", "SIGNIN", "REPLY", "VIP");
    /** 作者可自行编辑/删除的状态（DELETED 之外全部）。 */
    private static final Set<String> AUTHOR_MUTABLE_STATUSES =
            Set.of("DRAFT", "PUBLISHED", "PENDING", "REJECTED", "HIDDEN");
    private static final Set<String> MINE_STATUSES = Set.of("DRAFT", "PUBLISHED", "PENDING", "REJECTED", "HIDDEN");

    private final ForumBoardPersistencePort boards;
    private final ForumTopicPersistencePort topics;
    private final ForumTagPersistencePort tags;
    private final ForumReplyPersistencePort replies;
    private final ForumPollPersistencePort polls;
    private final ForumAuthorDirectoryPort authors;
    private final ForumContentSanitizerPort sanitizer;
    private final ForumGrowthPort growth;
    private final ForumNotificationPort notifications;
    private final ForumMentionNotifier mentions;
    private final UserSanctionQuery sanctions;
    private final ForumModeratorAuthority authority;
    private final ForumTopicScorePersistencePort scores;
    /** 「今天」取业务时区（缺省 Asia/Shanghai），不跟随 JVM 默认时区。 */
    private final BusinessClock clock;
    private final ScheduledTaskRunner taskLock;
    private final boolean reviewBeforePublish;

    public ForumTopicService(ForumBoardPersistencePort boards,
                             ForumTopicPersistencePort topics,
                             ForumTagPersistencePort tags,
                             ForumReplyPersistencePort replies,
                             ForumPollPersistencePort polls,
                             ForumAuthorDirectoryPort authors,
                             ForumContentSanitizerPort sanitizer,
                             ForumGrowthPort growth,
                             ForumNotificationPort notifications,
                             ForumMentionNotifier mentions,
                             UserSanctionQuery sanctions,
                             ForumModeratorAuthority authority,
                             ForumTopicScorePersistencePort scores,
                             BusinessClock clock,
                             ScheduledTaskRunner taskLock,
                             @Value("${app.forum.review-before-publish:false}") boolean reviewBeforePublish) {
        this.boards = boards;
        this.topics = topics;
        this.tags = tags;
        this.replies = replies;
        this.polls = polls;
        this.authors = authors;
        this.sanitizer = sanitizer;
        this.growth = growth;
        this.notifications = notifications;
        this.mentions = mentions;
        this.sanctions = sanctions;
        this.authority = authority;
        this.scores = scores;
        this.clock = clock;
        this.taskLock = taskLock;
        this.reviewBeforePublish = reviewBeforePublish;
    }

    @Override
    @Transactional(readOnly = true)
    public TopicPage listTopics(String boardSlug, TopicSort sort, TopicFilter filter, Viewer viewer,
                                String cursor, int size) {
        Viewer safeViewer = viewer == null ? Viewer.GUEST : viewer;
        Long viewerId = safeViewer.present() ? safeViewer.id() : null;
        Long boardId = resolveBoardId(boardSlug);
        int limit = clampSize(size);
        StreamSort streamSort = toStreamSort(sort);
        StreamFilter streamFilter = toStreamFilter(filter);

        List<TopicRecord> pinned = cursor == null || cursor.isBlank()
                ? topics.listPinned(boardId, streamFilter, viewerId, safeViewer.vip())
                : List.of();
        List<TopicRecord> stream = topics.listStream(
                boardId, streamSort, streamFilter, viewerId, safeViewer.vip(), parseCursor(cursor, streamSort), limit + 1);

        boolean hasMore = stream.size() > limit;
        List<TopicRecord> page = hasMore ? stream.subList(0, limit) : stream;
        String nextCursor = hasMore ? encodeCursor(page.getLast(), streamSort) : null;

        List<TopicRecord> all = Stream.concat(pinned.stream(), page.stream()).toList();
        Map<Long, AuthorSummary> authorMap = loadAuthorMap(all);
        Map<Long, List<LabelRecord>> labelMap = tags.listByTopicIds(all.stream().map(TopicRecord::id).toList());

        return new TopicPage(
                mapSummaries(pinned, authorMap, labelMap),
                mapSummaries(page, authorMap, labelMap),
                nextCursor,
                hasMore
        );
    }

    @Override
    @Transactional
    public TopicDetail getTopic(long topicId, Viewer viewer, String viewKey) {
        Viewer safeViewer = viewer == null ? Viewer.GUEST : viewer;
        TopicRecord topic = requireVisible(topicId, safeViewer);
        if ("PUBLISHED".equals(topic.status()) && viewKey != null && !viewKey.isBlank()
                && topics.tryMarkViewed(topicId, viewKey, clock.today())) {
            topics.increaseViewCount(topicId);
        }
        boolean favorited = safeViewer.present() && topics.hasFavorite(topicId, safeViewer.id());
        int myScore = safeViewer.present() ? scores.findUserScore(topicId, safeViewer.id()) : 0;
        return toDetail(topic, safeViewer, favorited, myScore);
    }

    /** 浏览去重标记只保留近两天，凌晨清理。 */
    @Scheduled(fixedDelayString = "${app.forum.view-dedup-cleanup-delay-ms:60000}")
    public void purgeStaleViewMarks() {
        taskLock.tryRun("forum:view-dedup-cleanup", java.time.Duration.ofMinutes(10),
                () -> topics.purgeViewMarksBefore(clock.today().minusDays(1)));
    }

    /**
     * 热度排序值重算。含随时间衰减的新帖加成，所以必须周期性刷新，
     * 否则"新帖加成"只会停在上一次写入的那一刻。10 分钟对齐老站的缓存周期。
     * 发帖/回帖/评分那几条路径会顺手刷单个帖子，这里兜住浏览量、收藏这类不方便逐次刷的。
     */
    @Scheduled(fixedDelayString = "${app.forum.hot-score-refresh-ms:30000}", initialDelay = 60_000)
    public void refreshHotScores() {
        taskLock.tryRun("forum:hot-score-refresh", java.time.Duration.ofMinutes(15), topics::syncAllHotScores);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TopicSummary> listRelated(long topicId, int size, Viewer viewer) {
        TopicRecord topic = topics.findById(topicId)
                .filter(t -> "PUBLISHED".equals(t.status()))
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));

        Viewer safeViewer = viewer == null ? Viewer.GUEST : viewer;
        boolean boardAllowed = (safeViewer.present() && safeViewer.id() == topic.authorId())
                || canModerate(topic, safeViewer) || "PUBLIC".equals(topic.boardViewAccess())
                || ("SIGNIN".equals(topic.boardViewAccess()) && safeViewer.present())
                || ("VIP".equals(topic.boardViewAccess()) && safeViewer.vip());
        if (!boardAllowed) throw new BusinessException(404, "帖子不存在");
        int limit = size <= 0 ? 5 : Math.min(size, 10);
        List<TopicRecord> related = topics.listRelated(topic.boardId(), topicId, limit);
        Map<Long, AuthorSummary> authorMap = loadAuthorMap(related);
        Map<Long, List<LabelRecord>> labelMap = tags.listByTopicIds(related.stream().map(TopicRecord::id).toList());
        return mapSummaries(related, authorMap, labelMap);
    }

    @Override
    @Transactional
    public TopicDetail createTopic(long authorId, CreateTopic command, boolean canBypassReview, boolean vip) {
        SpeechGuard.requireCanSpeak(sanctions, authorId);
        var board = boards.findActiveBySlug(normalizeSlug(command.boardSlug()))
                .orElseThrow(() -> new BusinessException(404, "版块不存在"));
        requireCanPost(board, authorId, vip, canBypassReview);
        String title = validateTitle(command.title());
        String contentHtml = validateContent(command.content());
        String coverImage = normalizeCover(command.coverImage());
        String viewAccess = normalizeViewAccess(command.viewAccess());
        List<Long> tagIds = resolveLabels(authorId, command.topicName(), command.tagNames());
        PollDraft pollDraft = normalizePoll(command.poll());

        String status = command.draft()
                ? "DRAFT"
                : (reviewBeforePublish && !canBypassReview ? "PENDING" : "PUBLISHED");
        String type = command.type() == TopicType.QUESTION ? "QUESTION" : "DISCUSSION";
        long topicId = topics.insertTopic(new NewTopic(
                board.id(), authorId, type, title, contentHtml, coverImage, status, viewAccess));
        if (!tagIds.isEmpty()) {
            tags.bindToTopic(topicId, tagIds);
        }
        if (pollDraft != null) {
            polls.insertPoll(topicId, pollDraft.kind(), pollDraft.endAt(), pollDraft.options());
        }
        if ("PUBLISHED".equals(status)) {
            growth.fireTask(authorId, ForumGrowthPort.TASK_POST);
            mentions.notifyMentions(contentHtml, authorId, topicId, "TOPIC:" + topicId,
                    Map.of("topicTitle", title), Set.of());
        }
        TopicRecord created = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(500, "帖子创建失败"));
        return toDetail(created, new Viewer(authorId, false, false), false, 0);
    }

    @Override
    @Transactional
    public TopicDetail updateTopic(long authorId, long topicId, UpdateTopic command, boolean canBypassReview) {
        TopicRecord topic = requireEditable(authorId, topicId, canBypassReview);
        boolean byModerator = topic.authorId() != authorId;
        boolean draft = "DRAFT".equals(topic.status());
        // 锁定是拦作者的，不该把来处理问题的版主也一起拦在外面
        if (!draft && topic.locked() && !byModerator) {
            throw new BusinessException(403, "帖子已锁定，无法编辑");
        }
        if (!draft && (command.boardSlug() != null || command.type() != null)) {
            throw new BusinessException(400, "已发布的帖子不能更换版块或类型");
        }
        if (!draft && command.poll() != null) {
            throw new BusinessException(400, "投票创建后不可修改");
        }

        Long boardId = null;
        if (draft && command.boardSlug() != null) {
            boardId = boards.findActiveBySlug(normalizeSlug(command.boardSlug()))
                    .orElseThrow(() -> new BusinessException(404, "版块不存在"))
                    .id();
        }
        String title = command.title() == null ? null : validateTitle(command.title());
        String contentHtml = command.content() == null ? null : validateContent(command.content());
        String coverImage = command.coverImage() == null ? null : normalizeCover(command.coverImage());
        String viewAccess = command.viewAccess() == null ? null : normalizeViewAccess(command.viewAccess());
        String type = draft && command.type() != null
                ? (command.type() == TopicType.QUESTION ? "QUESTION" : "DISCUSSION")
                : null;

        topics.updateContent(topicId, new TopicContentPatch(boardId, type, title, contentHtml, coverImage, viewAccess));

        // 话题/标签整体重设（编辑器每次提交完整表单）
        List<Long> tagIds = resolveLabels(authorId, command.topicName(), command.tagNames());
        tags.unbindAllFromTopic(topicId);
        if (!tagIds.isEmpty()) {
            tags.bindToTopic(topicId, tagIds);
        }

        // 草稿的投票整体替换：null 即移除（草稿不可能有票，直接删）
        if (draft) {
            PollDraft pollDraft = normalizePoll(command.poll());
            polls.deleteByTopicId(topicId);
            if (pollDraft != null) {
                polls.insertPoll(topicId, pollDraft.kind(), pollDraft.endAt(), pollDraft.options());
            }
        }

        // 被驳回的帖子编辑后自动重新送审（或直接发布）
        if ("REJECTED".equals(topic.status())) {
            String target = reviewBeforePublish && !canBypassReview ? "PENDING" : "PUBLISHED";
            topics.changeStatus(topicId, Set.of("REJECTED"), target);
            if ("PUBLISHED".equals(target)) {
                growth.fireTask(authorId, ForumGrowthPort.TASK_POST);
            }
        }

        TopicRecord updated = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(500, "帖子更新失败"));
        return toDetail(updated, new Viewer(authorId, false, false),
                topics.hasFavorite(topicId, authorId), scores.findUserScore(topicId, authorId));
    }

    @Override
    @Transactional
    public TopicDetail publishTopic(long authorId, long topicId, boolean canBypassReview) {
        TopicRecord topic = requireOwnMutable(authorId, topicId);
        if (!"DRAFT".equals(topic.status())) {
            throw new BusinessException(400, "只有草稿可以发布");
        }
        String target = reviewBeforePublish && !canBypassReview ? "PENDING" : "PUBLISHED";
        topics.changeStatus(topicId, Set.of("DRAFT"), target)
                .orElseThrow(() -> new BusinessException(400, "发布失败，请刷新后重试"));
        if ("PUBLISHED".equals(target)) {
            growth.fireTask(authorId, ForumGrowthPort.TASK_POST);
        }
        TopicRecord published = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(500, "帖子发布失败"));
        return toDetail(published, new Viewer(authorId, false, false), false, 0);
    }

    @Override
    @Transactional
    public void deleteOwnTopic(long authorId, long topicId) {
        requireOwnMutable(authorId, topicId);
        topics.changeStatus(topicId, AUTHOR_MUTABLE_STATUSES, "DELETED")
                .orElseThrow(() -> new BusinessException(400, "删除失败，请刷新后重试"));
    }

    @Override
    @Transactional(readOnly = true)
    public TopicPage listMine(long authorId, String status, String cursor, int size) {
        Set<String> statuses = normalizeMineStatus(status);
        return authorPage(authorId, statuses, cursor, size);
    }

    @Override
    @Transactional(readOnly = true)
    public TopicPage listForModeration(String status, Collection<Long> boardIds, boolean allBoards,
                                       String cursor, int size) {
        // 不是管理员、又一个版块都不管：直接空列表，避免 IN () 退化成"全站待审"
        if (!allBoards && (boardIds == null || boardIds.isEmpty())) {
            return new TopicPage(List.of(), List.of(), null, false);
        }
        int limit = clampSize(size);
        List<TopicRecord> rows = topics.listByStatusForBoards(
                status, allBoards ? List.of() : boardIds, parseTimeCursor(cursor), limit + 1);
        boolean hasMore = rows.size() > limit;
        List<TopicRecord> page = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = hasMore && !page.isEmpty()
                ? page.getLast().createdAt().toEpochMilli() + "_" + page.getLast().id()
                : null;
        return new TopicPage(List.of(), toSummaries(page), nextCursor, hasMore);
    }

    @Override
    @Transactional(readOnly = true)
    public TopicPage listByAuthor(long authorId, String cursor, int size, Viewer viewer) {
        return authorPage(authorId, Set.of("PUBLISHED"), cursor, size, viewer);
    }

    @Override
    @Transactional(readOnly = true)
    public TopicPage listFavorites(long userId, String cursor, int size, Viewer viewer) {
        int limit = clampSize(size);
        List<FavoriteRecord> rows = topics.listFavorites(userId, parseTimeCursor(cursor), limit + 1, searchViewer(viewer));
        boolean hasMore = rows.size() > limit;
        List<FavoriteRecord> page = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = hasMore
                ? page.getLast().favoritedAt().toEpochMilli() + "_" + page.getLast().topic().id()
                : null;
        List<TopicRecord> records = page.stream().map(FavoriteRecord::topic).toList();
        return new TopicPage(List.of(), toSummaries(records), nextCursor, hasMore);
    }

    private TopicPage authorPage(long authorId, Set<String> statuses, String cursor, int size) {
        return authorPage(authorId, statuses, cursor, size, new Viewer(authorId, false, false));
    }

    private TopicPage authorPage(long authorId, Set<String> statuses, String cursor, int size, Viewer viewer) {
        int limit = clampSize(size);
        List<TopicRecord> rows = topics.listByAuthor(authorId, statuses, parseTimeCursor(cursor), limit + 1, searchViewer(viewer));
        boolean hasMore = rows.size() > limit;
        List<TopicRecord> page = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = hasMore
                ? page.getLast().createdAt().toEpochMilli() + "_" + page.getLast().id()
                : null;
        return new TopicPage(List.of(), toSummaries(page), nextCursor, hasMore);
    }

    private List<TopicSummary> toSummaries(List<TopicRecord> records) {
        Map<Long, AuthorSummary> authorMap = loadAuthorMap(records);
        Map<Long, List<LabelRecord>> labelMap = tags.listByTopicIds(records.stream().map(TopicRecord::id).toList());
        return mapSummaries(records, authorMap, labelMap);
    }

    private static com.eypasoft.euframe.forum.application.query.ForumSearchViewer searchViewer(Viewer viewer) {
        Viewer safe = viewer == null ? Viewer.GUEST : viewer;
        return new com.eypasoft.euframe.forum.application.query.ForumSearchViewer(safe.id(), safe.vip(), safe.moderator());
    }

    @Override
    public ReactionStatus toggleFavorite(long topicId, long userId) {
        boolean favorited = topics.hasFavorite(topicId, userId);
        if (!favorited) {
            topics.findById(topicId).ifPresent(topic -> BannedAuthorContent.requireInteractive(topic.authorInGoodStanding()));
        }
        var result = favorited
                ? topics.removeFavorite(topicId, userId)
                : topics.addFavorite(topicId, userId);
        return result
                .map(r -> new ReactionStatus(r.active(), r.count()))
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
    }

    @Override
    @Transactional
    public void acceptReply(long topicId, long replyId, long actorId) {
        acceptReply(topicId, replyId, actorId, false);
    }

    @Override
    @Transactional
    public void acceptReply(long topicId, long replyId, long actorId, boolean byModerator) {
        TopicRecord topic = topics.findById(topicId)
                .filter(t -> "PUBLISHED".equals(t.status()))
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        if (!"QUESTION".equals(topic.type())) {
            throw new BusinessException(400, "只有提问帖可以采纳回答");
        }
        if (!byModerator && topic.authorId() != actorId) {
            throw new BusinessException(403, "只有楼主可以采纳回答");
        }
        if (topic.acceptedReplyId() != null) {
            throw new BusinessException(400, "该提问已采纳过回答");
        }
        var reply = replies.findPublishedById(replyId)
                .orElseThrow(() -> new BusinessException(404, "回复不存在"));
        if (reply.topicId() != topicId || reply.parentReplyId() != null) {
            throw new BusinessException(400, "只能采纳本帖的主楼回复");
        }
        // 版主代为采纳时，"不能采纳自己的回复"要按楼主来判，而不是按操作人
        if (reply.authorId() == topic.authorId()) {
            throw new BusinessException(400, "不能采纳楼主自己的回复");
        }
        if (!topics.acceptReply(topicId, replyId)) {
            throw new BusinessException(400, "采纳失败，请刷新后重试");
        }
        notifications.publish(new ForumNotification(
                reply.authorId(), ForumNotificationPort.TYPE_ACCEPT, actorId, topicId,
                Map.of("topicTitle", topic.title())));
    }

    @Override
    @Transactional
    public PollView votePoll(long topicId, long userId, List<Long> optionIds) {
        TopicRecord topic = topics.findById(topicId)
                .filter(t -> "PUBLISHED".equals(t.status()))
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        BannedAuthorContent.requireInteractive(topic.authorInGoodStanding());
        PollRecord poll = polls.findByTopicId(topicId)
                .orElseThrow(() -> new BusinessException(404, "该帖没有投票"));
        if (poll.endAt() != null && poll.endAt().isBefore(Instant.now())) {
            throw new BusinessException(400, "投票已截止");
        }
        if (!polls.findVotedOptionIds(poll.id(), userId).isEmpty()) {
            throw new BusinessException(400, "你已经投过票了");
        }
        Set<Long> valid = poll.options().stream()
                .map(ForumPollPersistencePort.PollOptionRecord::id)
                .collect(Collectors.toSet());
        List<Long> chosen = optionIds == null ? List.of() : optionIds.stream().distinct().toList();
        if (chosen.isEmpty() || !valid.containsAll(chosen)) {
            throw new BusinessException(400, "投票选项无效");
        }
        boolean single = !"MULTIPLE".equals(poll.kind());
        if (single && chosen.size() != 1) {
            throw new BusinessException(400, "该投票只能选择一项");
        }
        polls.vote(poll.id(), userId, chosen);
        return toPollView(polls.findByTopicId(topicId).orElse(poll), new HashSet<>(chosen));
    }

    // ---------- 可见性与组装 ----------

    private TopicRecord requireVisible(long topicId, Viewer viewer) {
        TopicRecord topic = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        boolean isAuthor = viewer.present() && viewer.id().equals(topic.authorId());
        boolean visible = switch (topic.status()) {
            case "PUBLISHED" -> true;
            // 待审/被驳回：作者查看自己的投稿状态；本版版主与管理员要能进来审核
            case "PENDING", "REJECTED" -> isAuthor || canModerate(topic, viewer);
            // 已隐藏：只有治理方能看（恢复入口在这上面），作者看到的仍是 404
            case "HIDDEN" -> canModerate(topic, viewer);
            // 草稿只有作者自己看得见——还没发布的东西不该进治理视野
            case "DRAFT" -> isAuthor;
            // DELETED 只在管理端回收站
            default -> false;
        };
        if (!visible) throw new BusinessException(404, "帖子不存在");
        return topic;
    }

    /** 该访客是否对这个帖子所属版块有治理权（全站管理员或本版版主）。 */
    private boolean canModerate(TopicRecord topic, Viewer viewer) {
        if (viewer.moderator()) return true;
        return viewer.present() && authority.canModerateBoard(topic.boardId(), viewer.id(), false);
    }

    /**
     * 可编辑判定：作者本人，或该版块的版主/管理员（老站的 posts_edit_other）。
     * 版主编辑他人帖子是治理动作的一种——改个错标题、去掉一段违规内容，
     * 比直接删帖温和得多，老站一直有这个权限。
     */
    /**
     * 版块发帖门槛（老站 plate 的 add_limit）。ALL/SIGNIN 走到这里都已经满足——
     * 能进发帖流程本来就得先登录；真正会拦人的是 VIP 与 MODERATOR（公告版）。
     */
    /**
     * 帖子级门槛与版块级门槛取更严的那个。
     * 排序：PUBLIC &lt; SIGNIN &lt; REPLY &lt; VIP（版块只会取前三种里的 PUBLIC/SIGNIN/VIP）。
     */
    private static String stricterAccess(String topicAccess, String boardAccess) {
        return accessRank(boardAccess) > accessRank(topicAccess) ? boardAccess : topicAccess;
    }

    private static int accessRank(String access) {
        return switch (access == null ? "PUBLIC" : access) {
            case "SIGNIN" -> 1;
            case "REPLY" -> 2;
            case "VIP" -> 3;
            default -> 0;
        };
    }

    private void requireCanPost(ForumBoardPersistencePort.BoardRecord board, long authorId,
                                boolean vip, boolean siteWide) {
        switch (board.postAccess() == null ? "SIGNIN" : board.postAccess()) {
            case "VIP" -> {
                if (!vip && !siteWide) throw new BusinessException(403, "该版块仅会员可以发帖");
            }
            case "MODERATOR" -> {
                if (!authority.canModerateBoard(board.id(), authorId, siteWide)) {
                    throw new BusinessException(403, "该版块仅版主可以发帖");
                }
            }
            default -> { }
        }
    }

    private TopicRecord requireEditable(long actorId, long topicId, boolean siteWide) {
        TopicRecord topic = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        if (topic.authorId() != actorId) {
            // 草稿是作者还没发布的东西，版主也不该编辑
            if ("DRAFT".equals(topic.status())) throw new BusinessException(404, "帖子不存在");
            authority.requireBoardAuthority(topic.boardId(), actorId, siteWide,
                    ForumModeratorAuthority.Action.EDIT_TOPIC);
        }
        if (!AUTHOR_MUTABLE_STATUSES.contains(topic.status())) {
            throw new BusinessException(404, "帖子不存在");
        }
        return topic;
    }

    private TopicRecord requireOwnMutable(long authorId, long topicId) {
        TopicRecord topic = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        if (topic.authorId() != authorId) {
            throw new BusinessException(403, "只能操作自己的帖子");
        }
        if (!AUTHOR_MUTABLE_STATUSES.contains(topic.status())) {
            throw new BusinessException(404, "帖子不存在");
        }
        return topic;
    }

    private static Set<String> normalizeMineStatus(String status) {
        if (status == null || status.isBlank()) return MINE_STATUSES;
        String normalized = status.trim().toUpperCase();
        if (!MINE_STATUSES.contains(normalized)) {
            throw new BusinessException(400, "无效的状态筛选");
        }
        return Set.of(normalized);
    }

    /** 帖子级门槛 + 内联隐藏块的双层裁剪；封禁作者的帖子对非治理方整篇换成屏蔽提示。 */
    private TopicDetail toDetail(TopicRecord topic, Viewer viewer, boolean favorited, int myScore) {
        boolean isAuthor = viewer.present() && viewer.id() == topic.authorId();
        boolean moderator = canModerate(topic, viewer);
        // 版主要审的帖子可能带阅读门槛，看不到正文就没法审——治理身份等同于作者的阅读权限
        boolean privileged = isAuthor || moderator;
        boolean masked = BannedAuthorContent.masked(topic.authorInGoodStanding(), moderator);
        boolean hasReplied = viewer.present()
                && ("REPLY".equals(topic.viewAccess()) || hasHiddenBlockNeed(topic.contentHtml()))
                && replies.hasUserReplied(topic.id(), viewer.id());

        // 版块级门槛与帖子级门槛取更严的那个：受限版块里的公开帖，仍然受版块的限制
        String effectiveAccess = stricterAccess(topic.viewAccess(), topic.boardViewAccess());
        boolean accessible = privileged || switch (effectiveAccess) {
            case "SIGNIN" -> viewer.present();
            case "REPLY" -> hasReplied;
            case "VIP" -> viewer.vip();
            default -> true;
        };

        String contentHtml = "";
        if (accessible && !masked) {
            Set<String> granted = new HashSet<>();
            if (privileged) {
                granted.addAll(Set.of("signin", "reply", "vip", "pay"));
            } else {
                if (viewer.present()) granted.add("signin");
                if (hasReplied) granted.add("reply");
                if (viewer.vip()) granted.add("vip");
            }
            contentHtml = sanitizer.gateHiddenBlocks(topic.contentHtml(), granted);
        }

        AuthorSummary author = authors.findByIds(Set.of(topic.authorId())).get(topic.authorId());
        List<LabelRecord> labels = masked ? List.of() : tags.listByTopicIds(List.of(topic.id()))
                .getOrDefault(topic.id(), List.of());
        PollView poll = accessible && !masked ? loadPoll(topic.id(), viewer) : null;

        return new TopicDetail(
                String.valueOf(topic.id()),
                topic.boardSlug(),
                topic.boardName(),
                topic.type(),
                topic.acceptedReplyId() != null,
                topic.acceptedReplyId() == null ? null : String.valueOf(topic.acceptedReplyId()),
                topic.status(),
                masked ? "" : topic.title(),
                contentHtml,
                masked ? "" : topic.coverImage(),
                effectiveAccess,
                accessible,
                toAuthor(topic.authorId(), author),
                mapLabels(labels),
                poll,
                topic.pinnedScope(),
                topic.featured(),
                topic.locked(),
                topic.viewCount(),
                topic.replyCount(),
                topic.favoriteCount(),
                favorited,
                topic.scoreTotal(),
                myScore,
                topic.createdAt(),
                !topic.authorInGoodStanding(),
                masked
        );
    }

    private boolean hasHiddenBlockNeed(String html) {
        return html != null && html.contains("data-hide");
    }

    private PollView loadPoll(long topicId, Viewer viewer) {
        Optional<PollRecord> poll = polls.findByTopicId(topicId);
        if (poll.isEmpty()) return null;
        Set<Long> voted = viewer.present()
                ? polls.findVotedOptionIds(poll.get().id(), viewer.id())
                : Set.of();
        return toPollView(poll.get(), voted);
    }

    private static PollView toPollView(PollRecord poll, Set<Long> votedOptionIds) {
        return new PollView(
                String.valueOf(poll.id()),
                poll.kind(),
                poll.endAt(),
                poll.endAt() != null && poll.endAt().isBefore(Instant.now()),
                poll.voterCount(),
                poll.options().stream()
                        .map(option -> new PollOptionView(String.valueOf(option.id()), option.label(), option.voteCount()))
                        .toList(),
                votedOptionIds.stream().map(String::valueOf).toList()
        );
    }

    // ---------- 输入规整 ----------

    private static String validateTitle(String rawTitle) {
        String title = rawTitle == null ? "" : rawTitle.trim();
        if (title.length() < 2 || title.length() > 120) {
            throw new BusinessException(400, "标题长度需在 2-120 字之间");
        }
        return title;
    }

    private String validateContent(String rawContent) {
        String contentHtml = sanitizer.sanitize(rawContent);
        if (sanitizer.toExcerpt(sanitizer.stripHiddenBlocks(contentHtml), 1).isEmpty()
                && sanitizer.toExcerpt(contentHtml, 1).isEmpty()) {
            throw new BusinessException(400, "内容不能为空");
        }
        if (contentHtml.length() > 300_000) {
            throw new BusinessException(400, "内容过长");
        }
        return contentHtml;
    }

    private Long resolveBoardId(String boardSlug) {
        if (boardSlug == null || boardSlug.isBlank()) return null;
        return boards.findActiveBySlug(normalizeSlug(boardSlug))
                .orElseThrow(() -> new BusinessException(404, "版块不存在"))
                .id();
    }

    private record PollDraft(String kind, Instant endAt, List<String> options) { }

    private static PollDraft normalizePoll(PollSpec spec) {
        if (spec == null || spec.options().isEmpty()) return null;
        String kind = switch (spec.kind() == null ? "" : spec.kind().toUpperCase()) {
            case "MULTIPLE" -> "MULTIPLE";
            case "PK" -> "PK";
            default -> "SINGLE";
        };
        List<String> options = spec.options().stream()
                .map(option -> option == null ? "" : option.trim())
                .filter(option -> !option.isEmpty())
                .distinct()
                .toList();
        int min = "PK".equals(kind) ? 2 : MIN_POLL_OPTIONS;
        int max = "PK".equals(kind) ? 2 : MAX_POLL_OPTIONS;
        if (options.size() < min || options.size() > max) {
            throw new BusinessException(400, "PK".equals(kind) ? "PK 投票需要恰好 2 个选项" : "投票选项需要 2-8 个");
        }
        if (options.stream().anyMatch(option -> option.length() > 64)) {
            throw new BusinessException(400, "投票选项不能超过 64 字");
        }
        Instant endAt = spec.durationDays() == null || spec.durationDays() <= 0
                ? null
                : Instant.now().plus(Math.min(spec.durationDays(), 365), ChronoUnit.DAYS);
        return new PollDraft(kind, endAt, options);
    }

    private static String normalizeViewAccess(String viewAccess) {
        if (viewAccess == null || viewAccess.isBlank()) return "PUBLIC";
        String normalized = viewAccess.trim().toUpperCase();
        if (!VIEW_ACCESS_VALUES.contains(normalized)) {
            throw new BusinessException(400, "阅读权限设置无效");
        }
        return normalized;
    }

    /** 话题至多一个、标签至多五个；名称去空白、去重、限长 24。 */
    private List<Long> resolveLabels(long authorId, String topicName, List<String> tagNames) {
        List<Long> ids = new ArrayList<>();
        String topic = normalizeLabelName(topicName);
        if (topic != null) {
            ids.add(tags.upsert("TOPIC", topic, authorId));
        }
        Set<String> uniqueTags = new LinkedHashSet<>();
        for (String raw : tagNames) {
            String name = normalizeLabelName(raw);
            if (name != null) uniqueTags.add(name);
        }
        if (uniqueTags.size() > MAX_TAGS) {
            throw new BusinessException(400, "标签最多 " + MAX_TAGS + " 个");
        }
        for (String name : uniqueTags) {
            ids.add(tags.upsert("TAG", name, authorId));
        }
        return ids;
    }

    private static String normalizeLabelName(String name) {
        if (name == null) return null;
        String normalized = name.trim();
        if (normalized.isEmpty()) return null;
        if (normalized.length() > 24) {
            throw new BusinessException(400, "话题/标签不能超过 24 字");
        }
        return normalized;
    }

    private static String normalizeCover(String coverImage) {
        if (coverImage == null || coverImage.isBlank()) return "";
        String url = coverImage.trim();
        if (url.length() > 512 || !(url.startsWith("https://") || url.startsWith("http://") || url.startsWith("/"))) {
            throw new BusinessException(400, "封面图片地址无效");
        }
        return url;
    }

    private Map<Long, AuthorSummary> loadAuthorMap(List<TopicRecord> records) {
        return authors.findByIds(records.stream().map(TopicRecord::authorId).collect(Collectors.toSet()));
    }

    private List<TopicSummary> mapSummaries(List<TopicRecord> records,
                                            Map<Long, AuthorSummary> authorMap,
                                            Map<Long, List<LabelRecord>> labelMap) {
        return records.stream()
                .map(topic -> new TopicSummary(
                        String.valueOf(topic.id()),
                        topic.boardSlug(),
                        topic.boardName(),
                        topic.type(),
                        topic.status(),
                        topic.acceptedReplyId() != null,
                        topic.title(),
                        ForumTopicListing.excerpt(topic, sanitizer),
                        topic.coverImage(),
                        toAuthor(topic.authorId(), authorMap.get(topic.authorId())),
                        mapLabels(labelMap.get(topic.id())),
                        topic.pinnedScope(),
                        topic.featured(),
                        topic.locked(),
                        topic.viewCount(),
                        topic.replyCount(),
                        topic.favoriteCount(),
                        topic.scoreTotal(),
                        topic.lastReplyAt(),
                        topic.createdAt()
                ))
                .toList();
    }

    private static List<LabelView> mapLabels(List<LabelRecord> labels) {
        if (labels == null || labels.isEmpty()) return List.of();
        return labels.stream()
                .map(label -> new LabelView(String.valueOf(label.id()), label.kind(), label.name()))
                .toList();
    }

    static AuthorView toAuthor(long authorId, AuthorSummary summary) {
        if (summary == null) {
            return new AuthorView(String.valueOf(authorId), "用户" + authorId, "");
        }
        return new AuthorView(String.valueOf(summary.id()), summary.displayName(), summary.avatarUrl());
    }

    private static int clampSize(int size) {
        return PageSizePolicy.PUBLIC.resolve(size);
    }

    private static StreamSort toStreamSort(TopicSort sort) {
        if (sort == TopicSort.NEWEST) return StreamSort.NEWEST;
        if (sort == TopicSort.HOT) return StreamSort.HOT;
        if (sort == TopicSort.SCORE) return StreamSort.SCORE;
        return StreamSort.LATEST_REPLY;
    }

    private static StreamFilter toStreamFilter(TopicFilter filter) {
        if (filter == null) return StreamFilter.ALL;
        return switch (filter) {
            case FEATURED -> StreamFilter.FEATURED;
            case QUESTION -> StreamFilter.QUESTION;
            case SOLVED -> StreamFilter.SOLVED;
            case POLL -> StreamFilter.POLL;
            case FOLLOWING -> StreamFilter.FOLLOWING;
            case ALL -> StreamFilter.ALL;
        };
    }

    /**
     * 游标统一是两段 long："{epochMilli}_{id}"（时间流）或 "{score}_{id}"（热度流），
     * 按当前排序解释。
     */
    private static StreamCursor parseCursor(String cursor, StreamSort sort) {
        long[] parts = splitCursor(cursor);
        if (parts == null) return null;
        return sort == StreamSort.HOT || sort == StreamSort.SCORE
                ? StreamCursor.byScore(parts[0], parts[1])
                : StreamCursor.byTime(Instant.ofEpochMilli(parts[0]), parts[1]);
    }

    private static StreamCursor parseTimeCursor(String cursor) {
        long[] parts = splitCursor(cursor);
        return parts == null ? null : StreamCursor.byTime(Instant.ofEpochMilli(parts[0]), parts[1]);
    }

    private static long[] splitCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return null;
        int split = cursor.indexOf('_');
        if (split > 0) {
            try {
                return new long[]{
                        Long.parseLong(cursor.substring(0, split)),
                        Long.parseLong(cursor.substring(split + 1))
                };
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        throw new BusinessException(400, "无效的分页游标");
    }

    private static String encodeCursor(TopicRecord last, StreamSort sort) {
        if (sort == StreamSort.HOT) return last.hotScore() + "_" + last.id();
        if (sort == StreamSort.SCORE) return last.scoreTotal() + "_" + last.id();
        Instant at = sort == StreamSort.NEWEST ? last.createdAt() : last.lastReplyAt();
        return at.toEpochMilli() + "_" + last.id();
    }

    private static String normalizeSlug(String slug) {
        return slug == null ? "" : slug.trim().toLowerCase();
    }
}
