package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.PageSizePolicy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumGrowthPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort.PollRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumRevisionImagePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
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
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
import java.util.Set;
import java.util.stream.Collectors;
import java.util.Locale;

@Service
public class ForumTopicService implements ForumTopicUseCase {
    private static final int MAX_TAGS = 5;
    private static final int MIN_POLL_OPTIONS = 2;
    private static final int MAX_POLL_OPTIONS = 8;
    private static final Set<String> VIEW_ACCESS_VALUES = Set.of("PUBLIC", "SIGNIN", "REPLY", "VIP");
    /** 作者可自行编辑/删除的状态（DELETED 之外全部）。 */
    private static final Set<String> AUTHOR_MUTABLE_STATUSES =
            Set.of("DRAFT", "PUBLISHED", "PENDING", "REJECTED");
    private static final Set<String> MINE_STATUSES = Set.of("DRAFT", "PUBLISHED", "PENDING", "REJECTED");

    private final ForumBoardPersistencePort boards;
    private final ForumTopicPersistencePort topics;
    private final ForumTagPersistencePort tags;
    private final ForumReplyPersistencePort replies;
    private final ForumPollPersistencePort polls;
    private final ForumTopicViews views;
    private final ForumTopicAccess access;
    private final ForumContentSanitizerPort sanitizer;
    private final ForumGrowthPort growth;
    private final ForumNotificationPort notifications;
    private final ForumMentionNotifier mentions;
    private final UserSanctionQuery sanctions;
    private final ForumModeratorAuthority authority;
    private final ForumTopicScorePersistencePort scores;
    /** 「今天」取业务时区（缺省 Asia/Shanghai），不跟随 JVM 默认时区。 */
    private final BusinessClock clock;
    private final boolean reviewBeforePublish;
    private final RuntimeSettingsProvider runtimeSettings;
    private final IdentityAccountDirectory accounts;
    private final ForumModerationAuditPort audit;
    private final ForumRevisionImagePort revisionImages;

    @Autowired
    public ForumTopicService(ForumBoardPersistencePort boards,
                             ForumTopicPersistencePort topics,
                             ForumTagPersistencePort tags,
                             ForumReplyPersistencePort replies,
                             ForumPollPersistencePort polls,
                             ForumTopicViews views,
                             ForumTopicAccess access,
                             ForumContentSanitizerPort sanitizer,
                             ForumGrowthPort growth,
                             ForumNotificationPort notifications,
                             ForumMentionNotifier mentions,
                             UserSanctionQuery sanctions,
                             ForumModeratorAuthority authority,
                             ForumTopicScorePersistencePort scores,
                             BusinessClock clock,
                             @Value("${app.forum.review-before-publish:false}") boolean reviewBeforePublish,
                             RuntimeSettingsProvider runtimeSettings,
                             IdentityAccountDirectory accounts,
                             ForumModerationAuditPort audit,
                             ForumRevisionImagePort revisionImages) {
        this.boards = boards;
        this.topics = topics;
        this.tags = tags;
        this.replies = replies;
        this.polls = polls;
        this.views = views;
        this.access = access;
        this.sanitizer = sanitizer;
        this.growth = growth;
        this.notifications = notifications;
        this.mentions = mentions;
        this.sanctions = sanctions;
        this.authority = authority;
        this.scores = scores;
        this.clock = clock;
        this.reviewBeforePublish = reviewBeforePublish;
        this.runtimeSettings = runtimeSettings == null
                ? RuntimeSettingsProvider.DEFAULTS
                : runtimeSettings;
        this.accounts = accounts;
        this.audit = audit;
        this.revisionImages = revisionImages;
    }

    public ForumTopicService(ForumBoardPersistencePort boards,
                             ForumTopicPersistencePort topics,
                             ForumTagPersistencePort tags,
                             ForumReplyPersistencePort replies,
                             ForumPollPersistencePort polls,
                             ForumTopicViews views,
                             ForumTopicAccess access,
                             ForumContentSanitizerPort sanitizer,
                             ForumGrowthPort growth,
                             ForumNotificationPort notifications,
                             ForumMentionNotifier mentions,
                             UserSanctionQuery sanctions,
                             ForumModeratorAuthority authority,
                             ForumTopicScorePersistencePort scores,
                             BusinessClock clock,
                             boolean reviewBeforePublish,
                             RuntimeSettingsProvider runtimeSettings,
                             IdentityAccountDirectory accounts) {
        this(boards, topics, tags, replies, polls, views, access, sanitizer, growth, notifications, mentions,
                sanctions, authority, scores, clock, reviewBeforePublish, runtimeSettings, accounts, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public TopicPage listTopics(String boardSlug, TopicSort sort, TopicFilter filter, Viewer viewer,
                                String cursor, int size) {
        return listTopics(boardSlug, sort, filter, viewer, cursor, size, null);
    }

    @Override
    @Transactional(readOnly = true)
    public TopicPage listTopics(String boardSlug, TopicSort sort, TopicFilter filter, Viewer viewer,
                                String cursor, int size, Long subjectId) {
        if (subjectId != null && subjectId <= 0) throw new BusinessException(400, "forum.subject.invalid", "话题编号无效");
        Viewer safeViewer = viewer == null ? Viewer.GUEST : viewer;
        Long viewerId = safeViewer.present() ? safeViewer.id() : null;
        Long boardId = resolveBoardId(boardSlug);
        int limit = clampSize(size);
        StreamSort streamSort = toStreamSort(sort);
        StreamFilter streamFilter = toStreamFilter(filter);

        // 跨帖话题按所选顺序统一分页，置顶帖保留徽标，避免公告数量上限截断聚合结果。
        List<TopicRecord> pinned = subjectId == null && (cursor == null || cursor.isBlank())
                ? topics.listPinned(boardId, streamFilter, viewerId, safeViewer.vip())
                : List.of();
        List<TopicRecord> stream = subjectId == null
                ? topics.listStream(boardId, streamSort, streamFilter, viewerId, safeViewer.vip(), parseCursor(cursor, streamSort), limit + 1)
                : topics.listStream(boardId, streamSort, streamFilter, viewerId, safeViewer.vip(), parseCursor(cursor, streamSort), limit + 1, subjectId);

        boolean hasMore = stream.size() > limit;
        List<TopicRecord> page = hasMore ? stream.subList(0, limit) : stream;
        String nextCursor = hasMore ? encodeCursor(page.getLast(), streamSort) : null;

        return views.page(pinned, page, nextCursor, hasMore);
    }

    @Override
    @Transactional
    public TopicDetail getTopic(long topicId, Viewer viewer, String viewKey) {
        Viewer safeViewer = viewer == null ? Viewer.GUEST : viewer;
        TopicRecord topic = requireVisible(topicId, safeViewer);
        if ("PUBLISHED".equals(topic.status()) && access.canAccessBoard(topic, safeViewer)
                && viewKey != null && !viewKey.isBlank()
                && topics.tryMarkViewed(topicId, viewKey, clock.today())) {
            topics.increaseViewCount(topicId);
        }
        boolean favorited = safeViewer.present() && topics.hasFavorite(topicId, safeViewer.id());
        int myScore = safeViewer.present() ? scores.findUserScore(topicId, safeViewer.id()) : 0;
        return views.detail(topic, safeViewer, favorited, myScore);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TopicSummary> listRelated(long topicId, int size, Viewer viewer) {
        TopicRecord topic = topics.findById(topicId)
                .filter(t -> "PUBLISHED".equals(t.status()))
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));

        Viewer safeViewer = viewer == null ? Viewer.GUEST : viewer;
        access.requireBoard(topic, safeViewer);
        int limit = size <= 0 ? 5 : Math.min(size, 10);
        List<TopicRecord> related = topics.listRelated(topic.boardId(), topicId, limit);
        return views.summaries(related);
    }

    @Override
    @Transactional
    public TopicDetail createTopic(Viewer actor, CreateTopic command) {
        long authorId = requireActor(actor);
        boolean canBypassReview = actor.moderator();
        SpeechGuard.requireCanSpeak(sanctions, authorId);
        var board = boards.findActiveBySlug(normalizeSlug(command.boardSlug()))
                .orElseThrow(() -> new BusinessException(404, "版块不存在"));
        boolean boardModerator = authority.canModerateBoard(board.id(), authorId, canBypassReview);
        requireCanPost(board, authorId, actor.vip(), canBypassReview);
        if (!command.draft()) {
            enforceCommunityPostingPolicy(authorId, boardModerator, true);
        }
        String title = validateTitle(command.title());
        String contentHtml = validateContent(command.content());
        String coverImage = normalizeCover(command.coverImage());
        String viewAccess = normalizeViewAccess(command.viewAccess());
        PollDraft pollDraft = normalizePoll(command.poll(), null);
        checkSensitiveTopicInputs(title, contentHtml, command.topicName(), command.tagNames(), pollDraft);
        List<Long> tagIds = resolveLabels(authorId, command.topicName(), command.tagNames());

        String status = command.draft()
                ? "DRAFT"
                : (requiresTopicReview(canBypassReview) ? "PENDING" : "PUBLISHED");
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
        return views.detail(created, actor, false, 0);
    }

    @Override
    @Transactional
    public TopicDetail updateTopic(Viewer actor, long topicId, UpdateTopic command) {
        long authorId = requireActor(actor);
        boolean canBypassReview = actor.moderator();
        TopicRecord topic = requireEditable(authorId, topicId, canBypassReview);
        if (command.expectedVersion() != null && command.expectedVersion() != topic.version()) {
            throw new BusinessException(409, "论坛帖子已被其他窗口修改，请刷新后重试");
        }
        boolean byModerator = topic.authorId() != authorId;
        if (!byModerator) SpeechGuard.requireCanSpeak(sanctions, authorId);
        boolean draft = "DRAFT".equals(topic.status());
        boolean unvotedReviewEditable = draft || "PENDING".equals(topic.status()) || "REJECTED".equals(topic.status());
        // 锁定是拦作者的，不该把来处理问题的版主也一起拦在外面
        if (!draft && topic.locked() && !byModerator) {
            throw new BusinessException(403, "帖子已锁定，无法编辑");
        }
        if (!draft && (command.boardSlug() != null || command.type() != null)) {
            throw new BusinessException(400, "已发布的帖子不能更换版块或类型");
        }
        if (command.poll() != null) {
            if (!unvotedReviewEditable) {
                throw new BusinessException(400, "投票创建后不可修改");
            }
            if (!draft && polls.findByTopicId(topicId).map(p -> p.voterCount() > 0).orElse(false)) {
                throw new BusinessException(400, "已有用户参与投票，不可修改");
            }
        }

        Long boardId = null;
        if (draft || "REJECTED".equals(topic.status())) {
            String slug = draft && command.boardSlug() != null ? normalizeSlug(command.boardSlug()) : topic.boardSlug();
            var board = boards.findActiveBySlug(slug).orElseThrow(() -> new BusinessException(404, "版块不存在"));
            requireCanPost(board, authorId, actor.vip(), canBypassReview);
            if ("REJECTED".equals(topic.status()) && !byModerator) {
                boolean boardModerator = authority.canModerateBoard(board.id(), authorId, canBypassReview);
                enforceCommunityPostingPolicy(authorId, boardModerator, false);
            }
            if (draft && command.boardSlug() != null) boardId = board.id();
        }
        String title = command.title() == null ? null : validateTitle(command.title());
        String contentHtml = command.content() == null ? null : validateContent(command.content());
        String coverImage = command.coverImage() == null ? null : normalizeCover(command.coverImage());
        String viewAccess = command.viewAccess() == null ? null : normalizeViewAccess(command.viewAccess());
        String type = draft && command.type() != null
                ? (command.type() == TopicType.QUESTION ? "QUESTION" : "DISCUSSION")
                : null;
        PollDraft pollDraft = (draft || (unvotedReviewEditable && command.poll() != null))
                ? normalizePoll(command.poll(), topicId) : null;
        checkSensitiveTopicInputs(title, contentHtml, command.topicName(), command.tagNames(), pollDraft);
        if (byModerator && revisionImages != null) {
            Set<Long> added = new LinkedHashSet<>(sanitizer.siteImageIds(
                    coverImage != null ? coverImage : topic.coverImage(),
                    contentHtml != null ? contentHtml : topic.contentHtml()));
            if (!added.isEmpty()) {
                added.removeAll(sanitizer.siteImageIds(topic.coverImage(), topic.contentHtml()));
                if (!added.isEmpty()) {
                    revisionImages.requireNewImages(authorId, added);
                }
            }
        }

        boolean updateSucceeded = topics.updateContent(topicId,
                new TopicContentPatch(boardId, type, title, contentHtml, coverImage, viewAccess, command.expectedVersion()));
        if (command.expectedVersion() != null && !updateSucceeded) {
            throw new BusinessException(409, "论坛帖子已被其他窗口修改，请刷新后重试");
        }

        if (command.topicName() != null || command.tagNames() != null) {
            List<Long> tagIds = resolveLabels(authorId, command.topicName(),
                    command.tagNames() == null ? List.of() : command.tagNames());
            tags.unbindAllFromTopic(topicId);
            if (!tagIds.isEmpty()) {
                tags.bindToTopic(topicId, tagIds);
            }
        }
        if (byModerator && audit != null) {
            audit.append("TOPIC", topicId, authorId, "REVISE", "版主前台编辑帖子");
        }

        // 草稿或零票待审/被驳回帖的投票替换
        if (draft || (unvotedReviewEditable && command.poll() != null)) {
            polls.deleteByTopicId(topicId);
            if (pollDraft != null) {
                polls.insertPoll(topicId, pollDraft.kind(), pollDraft.endAt(), pollDraft.options());
            }
        }

        // 作者本人修改被驳回/下架退回的帖子后自动重新送审（或直接发布）；治理方后台修订不改变当前审核状态
        if (!byModerator && "REJECTED".equals(topic.status())) {
            String target = requiresTopicReview(canBypassReview) ? "PENDING" : "PUBLISHED";
            topics.changeStatus(topicId, Set.of("REJECTED"), target);
            if ("PUBLISHED".equals(target)) {
                growth.fireTask(authorId, ForumGrowthPort.TASK_POST);
            }
        }

        TopicRecord updated = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(500, "帖子更新失败"));
        return views.detail(updated, actor,
                topics.hasFavorite(topicId, authorId), scores.findUserScore(topicId, authorId));
    }

    @Override
    @Transactional
    public TopicDetail publishTopic(Viewer actor, long topicId) {
        long authorId = requireActor(actor);
        boolean canBypassReview = actor.moderator();
        SpeechGuard.requireCanSpeak(sanctions, authorId);
        TopicRecord topic = requireOwnMutable(authorId, topicId);
        if (!"DRAFT".equals(topic.status())) {
            throw new BusinessException(400, "只有草稿可以发布");
        }
        var board = boards.findActiveBySlug(topic.boardSlug()).orElseThrow(() -> new BusinessException(404, "版块不存在"));
        boolean boardModerator = authority.canModerateBoard(board.id(), authorId, canBypassReview);
        requireCanPost(board, authorId, actor.vip(), canBypassReview);
        enforceCommunityPostingPolicy(authorId, boardModerator, true);
        var existingLabels = tags.listByTopicIds(Set.of(topicId)).getOrDefault(topicId, List.of());
        String existingTopicName = existingLabels.stream()
                .filter(l -> "TOPIC".equals(l.kind())).map(l -> l.name()).findFirst().orElse(null);
        List<String> existingTagNames = existingLabels.stream()
                .filter(l -> "TAG".equals(l.kind())).map(l -> l.name()).toList();
        PollDraft existingPoll = polls.findByTopicId(topicId)
                .map(p -> new PollDraft(p.kind(), p.endAt(),
                        p.options().stream().map(o -> o.label()).toList()))
                .orElse(null);
        checkSensitiveTopicInputs(topic.title(), topic.contentHtml(), existingTopicName, existingTagNames, existingPoll);
        String target = requiresTopicReview(canBypassReview) ? "PENDING" : "PUBLISHED";
        topics.changeStatus(topicId, Set.of("DRAFT"), target)
                .orElseThrow(() -> new BusinessException(400, "发布失败，请刷新后重试"));
        TopicRecord published = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(500, "帖子发布失败"));
        if ("PUBLISHED".equals(target)) {
            growth.fireTask(authorId, ForumGrowthPort.TASK_POST);
            mentions.notifyMentions(published.contentHtml(), authorId, topicId, "TOPIC:" + topicId,
                    Map.of("topicTitle", published.title()), Set.of());
        }
        return views.detail(published, actor, false, 0);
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
                ? ForumTimeCursor.encode(page.getLast().createdAt(), page.getLast().id())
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
                ? ForumTimeCursor.encode(page.getLast().favoritedAt(), page.getLast().topic().id())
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
                ? ForumTimeCursor.encode(page.getLast().createdAt(), page.getLast().id())
                : null;
        return new TopicPage(List.of(), toSummaries(page), nextCursor, hasMore);
    }

    private List<TopicSummary> toSummaries(List<TopicRecord> records) {
        return views.summaries(records);
    }

    private static com.eypasoft.euframe.forum.application.query.ForumSearchViewer searchViewer(Viewer viewer) {
        Viewer safe = viewer == null ? Viewer.GUEST : viewer;
        return new com.eypasoft.euframe.forum.application.query.ForumSearchViewer(safe.id(), safe.vip(), safe.moderator());
    }

    @Override
    @Transactional
    public ReactionStatus setFavorite(long topicId, Viewer viewer, boolean active) {
        long userId = requireActor(viewer);
        if (active) {
            TopicRecord topic = topics.findById(topicId).orElseThrow(() -> new BusinessException(404, "帖子不存在"));
            access.requireBoard(topic, viewer);
            BannedAuthorContent.requireInteractive(topic.authorInGoodStanding());
        }
        var result = active ? topics.addFavorite(topicId, userId) : topics.removeFavorite(topicId, userId);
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
        TopicRecord topic = topics.findByIdForUpdate(topicId)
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
    public PollView votePoll(long topicId, Viewer viewer, List<Long> optionIds) {
        long userId = requireActor(viewer);
        // Serialize ballots with topic edits and the vote tally until this transaction commits.
        TopicRecord topic = topics.findByIdForUpdate(topicId)
                .filter(t -> "PUBLISHED".equals(t.status()))
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        BannedAuthorContent.requireInteractive(topic.authorInGoodStanding());
        if (!access.body(topic, viewer).readable()) throw new BusinessException(403, "请先满足本帖的阅读条件");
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
        return ForumTopicViews.toPollView(polls.findByTopicId(topicId).orElse(poll), new HashSet<>(chosen));
    }

    // ---------- 可见性与组装 ----------

    private TopicRecord requireVisible(long topicId, Viewer viewer) {
        TopicRecord topic = topics.findById(topicId)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        boolean isAuthor = viewer.present() && viewer.id().equals(topic.authorId());
        boolean moderator = access.canModerate(topic, viewer);
        if (!topic.boardActive() && !isAuthor && !moderator) {
            throw new BusinessException(404, "帖子不存在");
        }
        boolean visible = switch (topic.status()) {
            case "PUBLISHED" -> true;
            case "PENDING", "REJECTED" -> isAuthor || moderator;
            case "DRAFT" -> isAuthor;
            default -> false;
        };
        if (!visible) throw new BusinessException(404, "帖子不存在");
        return topic;
    }

    private boolean requiresTopicReview(boolean canBypassReview) {
        boolean policyRequireReview = runtimeSettings == RuntimeSettingsProvider.DEFAULTS
                ? reviewBeforePublish
                : RuntimeSettingsProvider.CommunityPolicy.of(runtimeSettings).threadRequireReview();
        return policyRequireReview && !canBypassReview;
    }

    private void enforceCommunityPostingPolicy(long authorId, boolean canBypassPolicy, boolean countDailyQuota) {
        if (canBypassPolicy) {
            return;
        }
        var policy = RuntimeSettingsProvider.CommunityPolicy.of(runtimeSettings);
        if (!policy.allowNewThreads()) {
            throw new BusinessException(403, "forum.new_threads_disabled", "当前社区暂未开放发布新帖");
        }
        int minLevel = policy.minLevelToPost();
        if (minLevel > 0 && accounts != null) {
            int userLevel = accounts.findById(authorId)
                    .map(com.eypasoft.euframe.user.api.IdentityAccountView::level)
                    .filter(java.util.Objects::nonNull)
                    .orElse(1);
            if (userLevel < minLevel) {
                throw new BusinessException(403, "forum.level_too_low", "等级达到 Lv." + minLevel + " 后才能发帖");
            }
        }
        int dailyLimit = policy.dailyPostLimit();
        if (countDailyQuota && dailyLimit > 0) {
            topics.lockAuthorPostingWindow(authorId);
            java.time.LocalDate today = clock.today();
            Instant from = clock.startOfDay(today);
            Instant to = clock.startOfDay(today.plusDays(1));
            if (topics.countSubmittedBetween(authorId, from, to) >= dailyLimit) {
                throw new BusinessException(429, "forum.daily_post_limit_reached",
                        "今日发帖数量已达上限（" + dailyLimit + " 篇）");
            }
        }
    }

    private void checkSensitiveTopicInputs(
            String title, String contentHtml, String topicName, List<String> tagNames, PollDraft pollDraft
    ) {
        var matcher = com.eypasoft.euframe.common.utils.SensitiveWordMatcher.of(runtimeSettings);
        if (matcher.isEmpty()) {
            return;
        }
        if (title != null) matcher.requireClean(title, "帖子标题");
        if (contentHtml != null) {
            matcher.requireClean(sanitizer.toExcerpt(contentHtml, Integer.MAX_VALUE), "帖子正文");
        }
        if (topicName != null) matcher.requireClean(topicName, "话题名称");
        if (tagNames != null) matcher.requireAllClean(tagNames, "帖子标签");
        if (pollDraft != null) matcher.requireAllClean(pollDraft.options(), "投票选项");
    }

    /** Enforces the board posting gate for an already authenticated author. */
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
        TopicRecord topic = topics.findByIdForUpdate(topicId)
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
        TopicRecord topic = topics.findByIdForUpdate(topicId)
                .orElseThrow(() -> new BusinessException(404, "帖子不存在"));
        if (topic.authorId() != authorId) {
            throw new BusinessException(403, "只能操作自己的帖子");
        }
        if (!AUTHOR_MUTABLE_STATUSES.contains(topic.status())) {
            throw new BusinessException(404, "帖子不存在");
        }
        return topic;
    }

    private static long requireActor(Viewer actor) {
        if (actor == null || !actor.present()) throw new BusinessException(401, "请先登录");
        return actor.id();
    }

    private static Set<String> normalizeMineStatus(String status) {
        if (status == null || status.isBlank()) return MINE_STATUSES;
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!MINE_STATUSES.contains(normalized)) {
            throw new BusinessException(400, "无效的状态筛选");
        }
        return Set.of(normalized);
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

    private PollDraft normalizePoll(PollSpec spec, Long draftTopicId) {
        if (spec == null || spec.options().isEmpty()) return null;
        String kind = switch (spec.kind() == null ? "" : spec.kind().toUpperCase(Locale.ROOT)) {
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
        if (spec.keepDeadline()) {
            if (draftTopicId == null || spec.durationDays() != null) {
                throw new BusinessException(400, "保留截止时间仅适用于已有草稿投票，不能同时设置新的有效期");
            }
            PollRecord existing = polls.findByTopicId(draftTopicId)
                    .orElseThrow(() -> new BusinessException(409, "草稿投票已变更，请重新加载"));
            return new PollDraft(kind, existing.endAt(), options);
        }
        Instant endAt = spec.durationDays() == null || spec.durationDays() <= 0
                ? null
                : Instant.now().plus(Math.min(spec.durationDays(), 365), ChronoUnit.DAYS);
        return new PollDraft(kind, endAt, options);
    }

    private static String normalizeViewAccess(String viewAccess) {
        if (viewAccess == null || viewAccess.isBlank()) return "PUBLIC";
        String normalized = viewAccess.trim().toUpperCase(Locale.ROOT);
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
        while (normalized.startsWith("#")) {
            normalized = normalized.substring(1).trim();
        }
        if (normalized.isEmpty()) return null;
        for (int i = 0; i < normalized.length(); i++) {
            if (Character.isISOControl(normalized.charAt(i))) {
                throw new BusinessException(400, "话题/标签包含无效控制字符");
            }
        }
        if (normalized.length() > 24) {
            throw new BusinessException(400, "话题/标签不能超过 24 字");
        }
        return normalized;
    }

    private static String normalizeCover(String coverImage) {
        if (coverImage == null || coverImage.isBlank()) return "";
        String url = coverImage.trim();
        boolean validScheme = url.startsWith("https://")
                || url.startsWith("http://")
                || (url.startsWith("/") && !url.startsWith("//") && !url.contains("\\"));
        if (url.length() > 512 || !validScheme) {
            throw new BusinessException(400, "封面图片地址无效");
        }
        return url;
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

    /** 时间排序使用无损时间游标，评分和热度排序使用数值游标。 */
    private static StreamCursor parseCursor(String cursor, StreamSort sort) {
        if (sort != StreamSort.HOT && sort != StreamSort.SCORE) return parseTimeCursor(cursor);
        long[] parts = splitCursor(cursor);
        if (parts == null) return null;
        return StreamCursor.byScore(parts[0], parts[1]);
    }

    private static StreamCursor parseTimeCursor(String cursor) {
        return ForumTimeCursor.decode(cursor);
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
        return ForumTimeCursor.encode(at, last.id());
    }

    private static String normalizeSlug(String slug) {
        return slug == null ? "" : slug.trim().toLowerCase(Locale.ROOT);
    }
}
