package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.LabelRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.forum.application.query.ForumTopicCardView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ForumTopicTimelineQueryServiceTest {
    private static final Instant PUBLISHED = Instant.parse("2026-09-01T08:00:00Z");
    private static final ForumSearchViewer MEMBER = new ForumSearchViewer(1L, false, false);

    private final ForumTopicPersistencePort topics = mock(ForumTopicPersistencePort.class);
    private final ForumTagPersistencePort tags = mock(ForumTagPersistencePort.class);
    private final ForumAuthorDirectoryPort authors = mock(ForumAuthorDirectoryPort.class);
    private final ForumTopicTimelineQueryService service =
            new ForumTopicTimelineQueryService(topics, tags, authors, new JsoupForumContentSanitizer());

    @Test
    void cardsCarryTheListExcerptImagesAuthorLabelsAndPublicationTime() {
        when(topics.listPublishedByAuthors(eq(List.of(7L)), any(), eq(21), eq(MEMBER)))
                .thenReturn(List.of(topic(42, 7, "PUBLIC", "PUBLIC", "<p>公开正文</p><div data-hide=\"reply\">回复可见</div>",
                        List.of("https://cdn.example/1.png", "/api/content/media-assets/9001/content"))));
        when(authors.findByIds(any())).thenReturn(Map.of(7L, new AuthorSummary(7, "小明", "/a/7.png")));
        when(tags.listByTopicIds(any())).thenReturn(Map.of(42L, List.of(new LabelRecord(3, "TOPIC", "新人报到"))));

        ForumTopicCardView card = service.listPublishedBy(List.of(7L), null, 21, MEMBER).getFirst();

        assertThat(card.id()).isEqualTo("42");
        assertThat(card.excerpt()).isEqualTo("公开正文");
        assertThat(card.images()).containsExactly("https://cdn.example/1.png", "/api/content/media-assets/9001/content");
        assertThat(card.previewWithheld()).isFalse();
        assertThat(card.author()).isEqualTo(new ForumTopicCardView.Author("7", "小明", "/a/7.png"));
        assertThat(card.labels()).containsExactly(new ForumTopicCardView.Label("3", "TOPIC", "新人报到"));
        assertThat(card.publishedAt()).isEqualTo(PUBLISHED);
    }

    @Test
    void restrictedTopicsOrBoardsNeverLeakAnExcerptOrImagesIntoTheFeed() {
        List<String> images = List.of("https://cdn.example/secret.png");
        when(topics.listPublishedByAuthors(any(), any(), anyInt(), any())).thenReturn(List.of(
                topic(1, 7, "SIGNIN", "PUBLIC", "<p>登录可见</p>", images),
                topic(2, 7, "PUBLIC", "VIP", "<p>VIP 版块</p>", images)));
        when(authors.findByIds(any())).thenReturn(Map.of());
        when(tags.listByTopicIds(any())).thenReturn(Map.of());

        List<ForumTopicCardView> cards = service.listPublishedBy(List.of(7L), null, 21, MEMBER);

        assertThat(cards).extracting(ForumTopicCardView::excerpt).containsExactly("", "");
        assertThat(cards).allSatisfy(card -> {
            assertThat(card.images()).isEmpty();
            assertThat(card.previewWithheld()).isTrue();
        });
        // 作者账号查不到（注销等）时退回占位名，卡片照样能渲染
        assertThat(cards.getFirst().author()).isEqualTo(new ForumTopicCardView.Author("7", "用户7", ""));
    }

    @Test
    void noAuthorsMeansNoQuery() {
        assertThat(service.listPublishedBy(List.of(), null, 21, MEMBER)).isEmpty();
        verifyNoInteractions(topics, tags, authors);
    }

    private static TopicRecord topic(long id, long authorId, String viewAccess, String boardAccess, String html,
                                     List<String> images) {
        return new TopicRecord(id, 3L, "chat", "聊天灌水", authorId, "DISCUSSION", null,
                "标题" + id, html, "", "PUBLISHED", viewAccess, false, "NONE", false,
                5, 2, 1, 0, 0, boardAccess, PUBLISHED, PUBLISHED, PUBLISHED, images, true);
    }
}
