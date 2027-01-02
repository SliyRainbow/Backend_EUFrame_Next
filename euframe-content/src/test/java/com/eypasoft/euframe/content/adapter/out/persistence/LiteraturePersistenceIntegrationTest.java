package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.api.query.ContentAdministrationView;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleVisibility;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.LiteratureContent;
import com.eypasoft.euframe.content.domain.model.LiteratureWordCount;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 小说随作品一起保存：章节只写真正变了的行、字数汇总、插图登记、首次发布时间、读者与作者按章读取、章节检索；
 * 以及修订稿（与作品共用版本号）、统一审核队列、下架与删除的数据库侧行为。
 */
class LiteraturePersistenceIntegrationTest {

    private static final long AUTHOR_ID = 9_880_001L;
    private static final long REVIEWER_ID = 9_880_002L;
    private static final long IMAGE_A = 9_880_101L;
    private static final long IMAGE_B = 9_880_102L;
    private static final long IMAGE_C = 9_880_103L;
    private static final String REQUEST_HASH = "e".repeat(64);

    private JdbcTemplate jdbc;
    private JdbcCreateContentArticleAdapter creates;
    private JdbcUpdateContentArticleAdapter updates;
    private JdbcContentArticleReader articles;
    private JdbcLiteratureChapterReader chapters;
    private JdbcContentSearchReader search;
    private JdbcArticleRevisionAdapter revisions;
    private JdbcContentAdministrationAdapter administration;
    private final List<UUID> requestIds = new ArrayList<>();
    private final List<Long> articleIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        DataSource dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        creates = new JdbcCreateContentArticleAdapter(namedJdbc);
        updates = new JdbcUpdateContentArticleAdapter(namedJdbc);
        articles = new JdbcContentArticleReader(namedJdbc);
        chapters = new JdbcLiteratureChapterReader(namedJdbc);
        search = new JdbcContentSearchReader(namedJdbc,
                ContentPolicyTestFixture.allowingReads());
        revisions = new JdbcArticleRevisionAdapter(namedJdbc,
                JsonMapper.builder().build());
        administration = new JdbcContentAdministrationAdapter(namedJdbc);
        cleanup();
        seed();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void chaptersAreStoredInOrderAndSumUpToTheWorkTotals() {
        long work = create(ArticleStatus.DRAFT, added("第一章", "晨光"), added("第二章", "a".repeat(600)), added("第三章", ""));

        LiteratureContent literature = literature(work);
        assertEquals(List.of("第一章", "第二章", "第三章"), literature.chapters().stream().map(LiteratureContent.Chapter::title).toList());
        assertEquals(List.of(2, 600, 0), literature.chapters().stream().map(LiteratureContent.Chapter::wordCount).toList());
        assertEquals(602, literature.wordCount());
        assertEquals(2, literature.readingMinutes());
        assertTrue(literature.chapters().stream().allMatch(chapter -> chapter.publishedAt() == null));
        assertEquals("第一章\n晨光", jdbc.queryForObject(
                "SELECT search_text FROM content.literature_chapter WHERE id = ?", String.class, chapterIds(work).getFirst()));
    }

    /** 长篇保存一次通常只改一两章：没变的章节一条 UPDATE 都不发（xmin 不变），改了正文的才重写 */
    @Test
    void savingOnlyRewritesTheChaptersThatChanged() {
        long work = create(ArticleStatus.DRAFT, added("第一章", "一"), added("第二章", "二"), added("第三章", "三"));
        List<Long> ids = chapterIds(work);
        List<String> before = rowVersions(ids);

        update(work, ArticleStatus.DRAFT, kept(ids.get(0), "第一章"), kept(ids.get(1), "第二章"), edited(ids.get(2), "第三章", "三改"));

        List<String> after = rowVersions(ids);
        assertEquals(before.subList(0, 2), after.subList(0, 2));
        assertFalse(before.get(2).equals(after.get(2)));
        assertEquals("<p>三改</p>", body(ids.get(2)));
        assertEquals(4, literature(work).wordCount());
    }

    @Test
    void renamingAChapterKeepsItsBodyAndRewritesOnlyTheTitlePartOfItsSearchText() {
        long work = create(ArticleStatus.DRAFT, added("第一章", "月下飞马"));
        long chapter = chapterIds(work).getFirst();

        update(work, ArticleStatus.DRAFT, kept(chapter, "序章"));

        assertEquals("<p>月下飞马</p>", body(chapter));
        assertEquals("序章\n月下飞马", jdbc.queryForObject(
                "SELECT search_text FROM content.literature_chapter WHERE id = ?", String.class, chapter));
    }

    @Test
    void chaptersCanBeReorderedInsertedAndRemovedInOneSave() {
        long work = create(ArticleStatus.DRAFT, added("一", "甲"), added("二", "乙", IMAGE_A), added("三", "丙"));
        List<Long> ids = chapterIds(work);

        update(work, ArticleStatus.DRAFT, added("新", "丁"), kept(ids.get(2), "三"), kept(ids.get(0), "一"));

        assertEquals(List.of("新", "三", "一"), literature(work).chapters().stream().map(LiteratureContent.Chapter::title).toList());
        assertEquals(List.of(0, 1, 2), jdbc.queryForList(
                "SELECT position FROM content.literature_chapter WHERE article_id = ? ORDER BY position", Integer.class, work));
        assertEquals(List.of(), registeredImages(work));
    }

    @Test
    void chapterImagesAreRegisteredForTheWorkAndFollowTheBody() {
        long work = create(ArticleStatus.DRAFT, added("插图", "图", IMAGE_A));
        assertEquals(List.of(IMAGE_A), registeredImages(work));
        assertEquals("BODY_IMAGE", jdbc.queryForObject(
                "SELECT role FROM content.article_media WHERE article_id = ? AND source_kind = 'LITERATURE_CHAPTER_IMAGE'",
                String.class, work));

        update(work, ArticleStatus.DRAFT, edited(chapterIds(work).getFirst(), "插图", "图", IMAGE_B));
        assertEquals(List.of(IMAGE_B), registeredImages(work));
    }

    @Test
    void chaptersFromAnotherWorkAreRefused() {
        long mine = create(ArticleStatus.DRAFT, added("一", "甲"));
        long other = create(ArticleStatus.DRAFT, added("别人的", "乙"));

        assertThrows(BusinessException.class,
                () -> update(mine, ArticleStatus.DRAFT, kept(chapterIds(other).getFirst(), "别人的")));
    }

    /** 首次发布时间只记一次：作品发布时已有的章节取发布时间，之后加进来的章节取加入时的时间 */
    @Test
    void eachChapterIsStampedOnceWhenReadersFirstSeeIt() {
        long work = create(ArticleStatus.IN_REVIEW, added("一", "甲"));
        assertNull(literature(work).chapters().getFirst().publishedAt());

        assertEquals(1, administration.updateReview(work, ArticleStatus.PUBLISHED, null, REVIEWER_ID, version(work)));
        Instant first = literature(work).chapters().getFirst().publishedAt();
        assertNotNull(first);

        update(work, ArticleStatus.PUBLISHED, kept(chapterIds(work).getFirst(), "一"), added("二", "乙"));
        List<LiteratureContent.Chapter> published = literature(work).chapters();
        assertEquals(first, published.get(0).publishedAt());
        assertNotNull(published.get(1).publishedAt());
    }

    @Test
    void theEditStateListsBlankChaptersAndWhetherARevisionIsPending() {
        long work = create(ArticleStatus.PUBLISHED, added("有字", "甲"), added("空章", ""), added("只有图", "", IMAGE_A));
        List<Long> ids = chapterIds(work);

        var state = updates.findState(work).orElseThrow();
        assertEquals(java.util.Set.of(ids.get(1)), state.blankChapterIds());
        assertFalse(state.hasRevision());

        revisions.save(work, AUTHOR_ID, state.version(), revision("修订后的标题"), ArticleRevisionStatus.DRAFT);
        assertTrue(updates.findState(work).orElseThrow().hasRevision());
    }

    @Test
    void readersSeeTheChaptersOfPublishedWorksWhileAuthorsCanLoadAnyOfTheirOwn() {
        long draft = create(ArticleStatus.DRAFT, added("一", "甲"));
        long draftChapter = chapterIds(draft).getFirst();
        assertTrue(chapters.findReadable(draft, draftChapter).isEmpty());
        assertEquals("<p>甲</p>", chapters.findBody(draft, draftChapter).orElseThrow().chapter().bodyHtml());
        assertEquals(AUTHOR_ID, chapters.findBody(draft, draftChapter).orElseThrow().authorId());

        long published = create(ArticleStatus.PUBLISHED, added("一", "甲"), added("二", "乙"), added("三", "丙"));
        List<Long> ids = chapterIds(published);
        var middle = chapters.findReadable(published, ids.get(1)).orElseThrow().chapter();
        assertEquals(Long.toString(ids.get(0)), middle.previousChapterId());
        assertEquals(Long.toString(ids.get(2)), middle.nextChapterId());
        assertTrue(chapters.findReadable(published, draftChapter).isEmpty());
    }

    @Test
    void searchFindsNovelsByTheirChapterTextOnceTheyArePublished() {
        long work = create(ArticleStatus.DRAFT, added("第一章", "晨曦中的独角兽合唱团"));
        assertEquals(List.of(), searchIds("独角兽合唱"));

        update(work, ArticleStatus.PUBLISHED, kept(chapterIds(work).getFirst(), "第一章"));
        assertEquals(List.of(work), searchIds("独角兽合唱"));
    }

    /** 修订稿与作品共用版本号：作者的每次保存、审核员的驳回都推进它；作品不在发布状态时存不进修订稿 */
    @Test
    void revisionsKeepTheWholeWriteCommandAndShareTheWorkVersion() {
        long work = create(ArticleStatus.PUBLISHED, added("一", "甲"));
        long version = version(work);
        CreateContentArticleCommand proposed = revision("改后的标题");

        assertTrue(revisions.save(work, AUTHOR_ID, version + 5, proposed, ArticleRevisionStatus.DRAFT).isEmpty());
        long saved = revisions.save(work, AUTHOR_ID, version, proposed, ArticleRevisionStatus.IN_REVIEW).orElseThrow();
        assertEquals(version + 1, saved);
        ArticleRevisionPort.StoredRevision stored = revisions.find(work).orElseThrow();
        assertEquals(proposed, stored.content());
        assertEquals(ArticleRevisionStatus.IN_REVIEW, stored.status());
        assertNotNull(stored.submittedAt());
        assertEquals("章节测试小说", articles.findById(work).orElseThrow().title());

        long rejected = revisions.reject(work, "新标题不合适", saved).orElseThrow();
        assertEquals(ArticleRevisionStatus.REJECTED, revisions.find(work).orElseThrow().status());
        assertEquals("新标题不合适", revisions.find(work).orElseThrow().rejectionReason());

        long resaved = revisions.save(work, AUTHOR_ID, rejected, proposed, ArticleRevisionStatus.DRAFT).orElseThrow();
        assertNull(revisions.find(work).orElseThrow().rejectionReason());
        assertTrue(revisions.discard(work, AUTHOR_ID, resaved).isPresent());
        assertTrue(revisions.find(work).isEmpty());

        long draft = create(ArticleStatus.DRAFT, added("一", "甲"));
        assertTrue(revisions.save(draft, AUTHOR_ID, version(draft), proposed, ArticleRevisionStatus.DRAFT).isEmpty());
    }

    @Test
    void theReviewQueueHoldsSubmissionsAndRevisionsAlike() {
        long submission = create(ArticleStatus.IN_REVIEW, added("一", "甲"));
        long published = create(ArticleStatus.PUBLISHED, added("一", "甲"));
        long before = administration.countReviewQueue();
        revisions.save(published, AUTHOR_ID, version(published), revision("修订后的标题"), ArticleRevisionStatus.IN_REVIEW);
        assertEquals(before + 1, administration.countReviewQueue());

        List<ContentAdministrationView.QueueItem> ours = administration.findReviewQueue(new PageWindow(0, 100)).content()
                .stream().filter(item -> item.id() == submission || item.id() == published).toList();
        assertEquals(List.of(ContentAdministrationView.ReviewSubject.SUBMISSION, ContentAdministrationView.ReviewSubject.REVISION),
                ours.stream().map(ContentAdministrationView.QueueItem::subject).toList());
        assertEquals("修订后的标题", ours.get(1).title());
        assertEquals(ArticleRevisionStatus.IN_REVIEW, administration.findReviewTarget(published).orElseThrow().revisionStatus());

        revisions.withdrawFromReview(published);
        assertEquals(before, administration.countReviewQueue());
        assertEquals(ArticleRevisionStatus.DRAFT, revisions.find(published).orElseThrow().status());
    }

    @Test
    void takingDownAndDeletingAWorkAreVersionedAndRecorded() {
        long work = create(ArticleStatus.PUBLISHED, added("一", "甲"));
        long version = version(work);

        assertEquals(0, administration.takeDown(work, "侵权", REVIEWER_ID, version + 1));
        assertEquals(1, administration.takeDown(work, "侵权", REVIEWER_ID, version));
        var taken = articles.findById(work).orElseThrow();
        assertEquals(ArticleStatus.REJECTED, taken.status());
        assertEquals("侵权", taken.rejectionReason());
        assertNotNull(taken.publishedAt());

        administration.appendReviewEvent(work, REVIEWER_ID, "TAKE_DOWN", ArticleStatus.PUBLISHED, ArticleStatus.REJECTED,
                "COPYRIGHT", "侵权", null, false);
        administration.appendReviewEvent(work, REVIEWER_ID, "REJECT", ArticleStatus.PUBLISHED, ArticleStatus.PUBLISHED,
                "QUALITY", "修订稿不行", null, true);
        List<ContentAdministrationView.ReviewEvent> history = administration.findReviewRecord(work).orElseThrow().history();
        assertEquals(List.of(true, false), history.stream().map(ContentAdministrationView.ReviewEvent::revision).toList());

        assertEquals(1, administration.softDelete(work, version(work)));
        assertTrue(administration.findReviewTarget(work).isEmpty());
        assertTrue(articles.findById(work).isEmpty());
    }

    @Test
    void moderatorRemovesViolatingChaptersUpdatesPendingRevisionsAndExposesScaleInLists() {
        long work = create(ArticleStatus.PUBLISHED, added("第一章", "甲乙"), added("第二章", "丙丁"), added("第三章", "戊己"));
        var initialChapters = literature(work).chapters();
        assertEquals(3, initialChapters.size());

        ContentAdministrationView.Item listedBefore = administration.find(
                        ArticleType.LITERATURE, ArticleStatus.PUBLISHED, null, new PageWindow(0, 50))
                .content().stream().filter(item -> item.id() == work).findFirst().orElseThrow();
        assertEquals(3, listedBefore.chapterCount());
        assertEquals(6, listedBefore.wordCount());

        // 移除中间章节后，剩余章节自动紧凑重排为 0..1，总字数同步回算且禁止删空最后一章
        long middleId = initialChapters.get(1).id();
        administration.removeReviewLiteratureChapters(work, Set.of(middleId));
        var afterRemoval = literature(work);
        assertEquals(2, afterRemoval.chapters().size());
        assertEquals(List.of("第一章", "第三章"),
                afterRemoval.chapters().stream().map(LiteratureContent.Chapter::title).toList());
        assertEquals(List.of(0, 1),
                afterRemoval.chapters().stream().map(LiteratureContent.Chapter::position).toList());
        assertEquals(4, afterRemoval.wordCount());

        Set<Long> allRemainingIds = Set.of(afterRemoval.chapters().get(0).id(), afterRemoval.chapters().get(1).id());
        assertThrows(
                BusinessException.class,
                () -> administration.removeReviewLiteratureChapters(work, allRemainingIds)
        );

        // 待审修订稿支持审核员原位更新内容且保持入队时间不变，队列同步透出修订稿最新章节数
        long v1 = revisions.save(work, AUTHOR_ID, version(work), revision("待审初版"), ArticleRevisionStatus.IN_REVIEW).orElseThrow();
        Instant originalSubmittedAt = revisions.find(work).orElseThrow().submittedAt();
        CreateContentArticleCommand polished = new CreateContentArticleCommand(
                ArticleType.LITERATURE, null, ArticleVisibility.PUBLIC, "审核员润色版", "新简介", "<p>导读</p>",
                null, ContentRating.GENERAL, List.of("奇幻"), List.of(),
                new CreateContentArticleCommand.LiteratureCommand(List.of(
                        new CreateContentArticleCommand.LiteratureChapterCommand(afterRemoval.chapters().get(0).id(), "第一章", null),
                        new CreateContentArticleCommand.LiteratureChapterCommand(afterRemoval.chapters().get(1).id(), "第三章", null),
                        new CreateContentArticleCommand.LiteratureChapterCommand(null, "第四章", "<p>新增章节</p>")
                ))
        );
        long v2 = revisions.updateInReview(work, v1, polished).orElseThrow();
        assertEquals(v1 + 1, v2);
        var updatedStored = revisions.find(work).orElseThrow();
        assertEquals("审核员润色版", updatedStored.content().title());
        assertEquals(originalSubmittedAt, updatedStored.submittedAt());

        ContentAdministrationView.QueueItem queued = administration.findReviewQueue(new PageWindow(0, 100))
                .content().stream().filter(item -> item.id() == work).findFirst().orElseThrow();
        assertEquals(3, queued.chapterCount());
    }

    @Test
    void batchInsertAndMixedReplacePersistChaptersImagesRenamesAndReordersCorrectly() {
        long work = create(ArticleStatus.DRAFT,
                added("第一章", "不动正文", IMAGE_A),
                added("第二章", "只改标题", IMAGE_B),
                added("第三章", "只换位置"),
                added("第四章", "改正文换图", IMAGE_A, IMAGE_B),
                added("第五章", "改正文清图", IMAGE_C),
                added("第六章", "待删章节", IMAGE_C));
        List<Long> initialIds = chapterIds(work);
        assertEquals(6, initialIds.size());
        assertEquals(List.of(IMAGE_A), chapterImages(initialIds.get(0)));
        assertEquals(List.of(IMAGE_B), chapterImages(initialIds.get(1)));
        assertEquals(List.of(), chapterImages(initialIds.get(2)));
        assertEquals(List.of(IMAGE_A, IMAGE_B), chapterImages(initialIds.get(3)));
        assertEquals(List.of(IMAGE_C), chapterImages(initialIds.get(4)));
        assertEquals(List.of(IMAGE_C), chapterImages(initialIds.get(5)));

        String untouchedVersionBefore = rowVersions(List.of(initialIds.get(0))).getFirst();
        Instant reorderOnlyUpdatedBefore = updatedAt(initialIds.get(2));

        // 一次保存混合：未动章、仅改标题、仅换位置、改正文换图、改正文清图、删除一章、新增两章（含不同插图）
        update(work, ArticleStatus.DRAFT,
                kept(initialIds.get(0), "第一章"),
                kept(initialIds.get(1), "第二章·新名"),
                added("新增A", "新插一", IMAGE_C, IMAGE_A),
                edited(initialIds.get(3), "第四章·修订", "全新正文一", IMAGE_B),
                kept(initialIds.get(2), "第三章"),
                edited(initialIds.get(4), "第五章·无图", "清图后的正文"),
                added("新增B", "新插二", IMAGE_B));

        LiteratureContent after = literature(work);
        assertEquals(List.of("第一章", "第二章·新名", "新增A", "第四章·修订", "第三章", "第五章·无图", "新增B"),
                after.chapters().stream().map(LiteratureContent.Chapter::title).toList());
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6),
                after.chapters().stream().map(LiteratureContent.Chapter::position).toList());

        List<Long> finalIds = chapterIds(work);
        assertEquals(initialIds.get(0), finalIds.get(0));
        assertEquals(initialIds.get(1), finalIds.get(1));
        assertEquals(initialIds.get(3), finalIds.get(3));
        assertEquals(initialIds.get(2), finalIds.get(4));
        assertEquals(initialIds.get(4), finalIds.get(5));

        // 未动章 xmin 不变；仅换位置章 updated_at 不变；仅改标题章保留正文并仅替换 search_text 标题前缀
        assertEquals(untouchedVersionBefore, rowVersions(List.of(initialIds.get(0))).getFirst());
        assertEquals(reorderOnlyUpdatedBefore, updatedAt(initialIds.get(2)));
        assertEquals("<p>只改标题</p>", body(initialIds.get(1)));
        assertEquals("第二章·新名\n只改标题", searchText(initialIds.get(1)));

        // 各章节插图精确对应（含新增章生成的 ID 与编辑章重建后的插图）
        assertEquals(List.of(IMAGE_A), chapterImages(finalIds.get(0)));
        assertEquals(List.of(IMAGE_B), chapterImages(finalIds.get(1)));
        assertEquals(List.of(IMAGE_C, IMAGE_A), chapterImages(finalIds.get(2)));
        assertEquals(List.of(IMAGE_B), chapterImages(finalIds.get(3)));
        assertEquals(List.of(), chapterImages(finalIds.get(4)));
        assertEquals(List.of(), chapterImages(finalIds.get(5)));
        assertEquals(List.of(IMAGE_B), chapterImages(finalIds.get(6)));
        assertEquals(List.of(IMAGE_A, IMAGE_A, IMAGE_B, IMAGE_B, IMAGE_B, IMAGE_C), registeredImages(work));

        int expectedWords = LiteratureWordCount.of("不动正文")
                + LiteratureWordCount.of("只改标题")
                + LiteratureWordCount.of("新插一")
                + LiteratureWordCount.of("全新正文一")
                + LiteratureWordCount.of("只换位置")
                + LiteratureWordCount.of("清图后的正文")
                + LiteratureWordCount.of("新插二");
        assertEquals(expectedWords, after.wordCount());
        assertEquals((int) Math.ceil(expectedWords / 500.0), after.readingMinutes());
    }

    @Test
    void moderatorBatchUpdatesMultipleReviewChaptersWithImagesHideMarkupAndWordCount() {
        long work = create(ArticleStatus.IN_REVIEW,
                added("第一章", "旧甲", IMAGE_A),
                added("第二章", "旧乙", IMAGE_B),
                added("第三章", "保留丙", IMAGE_C));
        long otherWork = create(ArticleStatus.IN_REVIEW, added("他作", "他文"));
        List<Long> ids = chapterIds(work);
        long otherChapterId = chapterIds(otherWork).getFirst();

        // 混入不属于当前作品的章节 ID 时拒绝
        assertThrows(BusinessException.class, () -> administration.updateReviewLiteratureChapters(work, List.of(
                new ContentAdministrationPort.RevisedChapter(ids.get(0), "一", "<p>一</p>", "一", 1, List.of()),
                new ContentAdministrationPort.RevisedChapter(otherChapterId, "二", "<p>二</p>", "二", 1, List.of())
        )));

        String hiddenHtml = "<p>公开段</p><div data-hide=\"reply\"><p>隐藏段</p></div>";
        String longBody = "字".repeat(520);
        administration.updateReviewLiteratureChapters(work, List.of(
                new ContentAdministrationPort.RevisedChapter(
                        ids.get(0), "第一章·审校", hiddenHtml, "公开段隐藏段", 6, List.of(IMAGE_B, IMAGE_C)),
                new ContentAdministrationPort.RevisedChapter(
                        ids.get(1), "第二章·审校", "<p>" + longBody + "</p>", longBody, 520, List.of())
        ));

        LiteratureContent after = literature(work);
        assertEquals(List.of("第一章·审校", "第二章·审校", "第三章"),
                after.chapters().stream().map(LiteratureContent.Chapter::title).toList());
        assertEquals(hiddenHtml, body(ids.get(0)));
        assertEquals("第一章·审校\n公开段", searchText(ids.get(0)));
        assertEquals("<p>" + longBody + "</p>", body(ids.get(1)));
        assertEquals("第二章·审校\n" + longBody, searchText(ids.get(1)));
        assertEquals(List.of(IMAGE_B, IMAGE_C), chapterImages(ids.get(0)));
        assertEquals(List.of(), chapterImages(ids.get(1)));
        assertEquals(List.of(IMAGE_C), chapterImages(ids.get(2)));
        assertEquals(List.of(IMAGE_B, IMAGE_C, IMAGE_C), registeredImages(work));
        assertEquals(6 + 520 + 3, after.wordCount());
        assertEquals(2, after.readingMinutes());
    }

    private long create(ArticleStatus status, ChapterSpec... specs) {
        UUID requestId = UUID.randomUUID();
        requestIds.add(requestId);
        long id = creates.create(requestId, AUTHOR_ID, REQUEST_HASH, work(status, specs)).articleId();
        articleIds.add(id);
        return id;
    }

    private void update(long work, ArticleStatus status, ChapterSpec... specs) {
        updates.update(work, AUTHOR_ID, version(work), work(status, specs));
    }

    private static ContentArticleWriteModel work(ArticleStatus status, ChapterSpec... specs) {
        List<ContentArticleWriteModel.LiteratureChapterWriteModel> chapters = new ArrayList<>();
        for (int position = 0; position < specs.length; position++) chapters.add(specs[position].at(position));
        Instant publishedAt = status == ArticleStatus.PUBLISHED ? Instant.now() : null;
        return new ContentArticleWriteModel(
                ArticleType.LITERATURE, status, ArticleVisibility.PUBLIC, "章节测试小说", null,
                "<p>作品介绍</p>", List.of(), null, ContentRating.GENERAL, publishedAt, List.of(), List.of(),
                new ContentArticleWriteModel.LiteratureWriteModel(chapters)
        );
    }

    private static ChapterSpec added(String title, String text, Long... images) {
        return new ChapterSpec(null, title, chapterText(text, images));
    }

    private static ChapterSpec edited(long id, String title, String text, Long... images) {
        return new ChapterSpec(id, title, chapterText(text, images));
    }

    private static ChapterSpec kept(long id, String title) {
        return new ChapterSpec(id, title, null);
    }

    private static ContentArticleWriteModel.ChapterText chapterText(String text, Long... images) {
        return new ContentArticleWriteModel.ChapterText("<p>" + text + "</p>", text, LiteratureWordCount.of(text), List.of(images));
    }

    private record ChapterSpec(Long id, String title, ContentArticleWriteModel.ChapterText text) {
        ContentArticleWriteModel.LiteratureChapterWriteModel at(int position) {
            return new ContentArticleWriteModel.LiteratureChapterWriteModel(id, title, position, text);
        }
    }

    private static CreateContentArticleCommand revision(String title) {
        return new CreateContentArticleCommand(
                ArticleType.LITERATURE, null, ArticleVisibility.PUBLIC, title, "新的简介", "<p>新的介绍</p>",
                null, ContentRating.GENERAL, List.of("修订"), List.of(), new CreateContentArticleCommand.LiteratureCommand(List.of(
                        new CreateContentArticleCommand.LiteratureChapterCommand(1L, "沿用正文的一章", null),
                        new CreateContentArticleCommand.LiteratureChapterCommand(null, "新加的一章", "<p>新章</p>")
                ))
        );
    }

    private long version(long work) {
        Long version = jdbc.queryForObject("SELECT version FROM content.article WHERE id = ?", Long.class, work);
        return version == null ? 0 : version;
    }

    private LiteratureContent literature(long work) {
        return (LiteratureContent) articles.findById(work).orElseThrow().content();
    }

    private List<Long> chapterIds(long work) {
        return jdbc.queryForList("SELECT id FROM content.literature_chapter WHERE article_id = ? ORDER BY position", Long.class, work);
    }

    private List<String> rowVersions(List<Long> chapterIds) {
        return chapterIds.stream().map(id -> jdbc.queryForObject(
                "SELECT xmin::text FROM content.literature_chapter WHERE id = ?", String.class, id)).toList();
    }

    private String body(long chapter) {
        return jdbc.queryForObject("SELECT body_html FROM content.literature_chapter WHERE id = ?", String.class, chapter);
    }

    private String searchText(long chapter) {
        return jdbc.queryForObject("SELECT search_text FROM content.literature_chapter WHERE id = ?", String.class, chapter);
    }

    private Instant updatedAt(long chapter) {
        return jdbc.queryForObject("SELECT updated_at FROM content.literature_chapter WHERE id = ?", Instant.class, chapter);
    }

    private List<Long> chapterImages(long chapter) {
        return jdbc.queryForList("""
                SELECT asset_id FROM content.literature_chapter_image
                WHERE chapter_id = ? ORDER BY position
                """, Long.class, chapter);
    }

    private List<Long> registeredImages(long work) {
        return jdbc.queryForList("""
                SELECT asset_id FROM content.article_media
                WHERE article_id = ? AND source_kind = 'LITERATURE_CHAPTER_IMAGE' ORDER BY asset_id
                """, Long.class, work);
    }

    private List<Long> searchIds(String keyword) {
        return search.search(keyword, ArticleType.LITERATURE, new PageWindow(0, 20), false, ContentRating.ADULT)
                .content().stream().map(ContentSearchReader.SearchRow::id)
                .filter(articleIds::contains).toList();
    }

    private void seed() {
        for (long user : new long[]{AUTHOR_ID, REVIEWER_ID}) {
            jdbc.update("""
                    INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (?, ?, 'integration-test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, 0)
                    """, user, "literature-user-" + user);
        }
        for (long asset : new long[]{IMAGE_A, IMAGE_B, IMAGE_C}) {
            jdbc.update("""
                    INSERT INTO content.media_asset
                        (id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                         media_kind, mime_type, byte_size, sha256, status)
                    VALUES (?, ?, 's3', 'content', ?, 'image.png', 'IMAGE', 'image/png', 100, ?, 'READY')
                    """, asset, AUTHOR_ID, "chapter/" + asset + ".png", Long.toHexString(asset).repeat(16).substring(0, 64));
        }
    }

    private void cleanup() {
        requestIds.forEach(id -> jdbc.update("DELETE FROM content.article_command WHERE request_id = ?", id));
        articleIds.forEach(id -> jdbc.update("DELETE FROM content.article WHERE id = ?", id));
        requestIds.clear();
        articleIds.clear();
        jdbc.update("DELETE FROM content.article_command WHERE actor_id = ?", AUTHOR_ID);
        jdbc.update("DELETE FROM content.article WHERE author_id = ?", AUTHOR_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE id IN (?, ?, ?)", IMAGE_A, IMAGE_B, IMAGE_C);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", AUTHOR_ID, REVIEWER_ID);
    }
}
