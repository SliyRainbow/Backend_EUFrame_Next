package com.eypasoft.euframe.recommendation.feedback.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.port.in.ContentFeatureQuery;
import com.eypasoft.euframe.content.application.port.in.ContentTagQuery;
import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.application.query.ContentTagView.TagRef;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.feedback.application.port.out.RecommendationFeedbackPort;
import com.eypasoft.euframe.recommendation.feedback.application.port.out.RecommendationFeedbackPort.Entry;
import com.eypasoft.euframe.recommendation.feedback.application.query.RecommendationFeedbackView;
import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.eypasoft.euframe.recommendation.feedback.application.port.in.ManageRecommendationFeedbackUseCase.MAX_DISMISSED_ARTICLES;
import static com.eypasoft.euframe.recommendation.feedback.application.port.in.ManageRecommendationFeedbackUseCase.MAX_MUTED_TAGS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecommendationFeedbackServiceTest {
    private static final long USER = 7;
    private static final Instant NOW = Instant.parse("2026-09-25T06:00:00Z");
    /** 「紫悦」(21) 已经并进「暮光闪闪」(20)；「搞笑」(30) 是独立的标签 */
    private static final TagRef PONY = new TagRef(20, "暮光闪闪");
    private static final TagRef FUNNY = new TagRef(30, "搞笑");

    private final RecommendationFeedbackPort port = mock(RecommendationFeedbackPort.class);
    private final ContentFeatureQuery features = mock(ContentFeatureQuery.class);
    private final ListContentByIdsUseCase cards = mock(ListContentByIdsUseCase.class);
    private final ContentTagQuery tags = mock(ContentTagQuery.class);
    private final IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
    private final List<Long> evicted = new ArrayList<>();
    private final RecommendationFeedbackService service = new RecommendationFeedbackService(
            port, features, cards, tags, accounts, evicted::add, clock());

    @BeforeEach
    void knownTags() {
        when(tags.canonicalTags(anyCollection())).thenAnswer(call -> {
            Map<Long, TagRef> found = new HashMap<>();
            for (Object id : call.<Collection<?>>getArgument(0)) {
                if (id.equals(20L) || id.equals(21L)) found.put((Long) id, PONY);
                if (id.equals(30L)) found.put(30L, FUNNY);
            }
            return found;
        });
    }

    @Test
    void onlyAWorkTheViewerCanSeeCanBeDismissedAndTheListStaysBounded() {
        when(features.features(List.of(5L), ContentRating.GENERAL))
                .thenReturn(Map.of(5L, new ContentFeatures(5, 1, ArticleType.VIDEO, NOW, List.of())));

        service.dismissArticle(USER, 5, ContentRating.GENERAL);
        assertThatThrownBy(() -> service.dismissArticle(USER, 6, ContentRating.GENERAL))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(404));

        verify(port).dismissArticle(USER, 5, NOW);
        verify(port).trimDismissedArticles(USER, MAX_DISMISSED_ARTICLES);
        verify(port, never()).dismissArticle(eq(USER), eq(6L), any());
        assertThat(evicted).containsExactly(USER);
    }

    @Test
    void worksTheViewerCanNoLongerSeeLeaveTheListButKeepCounting() {
        when(port.findDismissedArticles(USER, new PageWindow(0, 20)))
                .thenReturn(PageResult.of(List.of(new Entry(5, NOW), new Entry(6, NOW.minusSeconds(60))), new PageWindow(0, 20), 2));
        when(cards.listVisible(List.of(5L, 6L), ContentRating.GENERAL)).thenReturn(List.of(card(5)));

        PageResult<RecommendationFeedbackView.DismissedArticle> page =
                service.dismissedArticles(USER, 1, 20, ContentRating.GENERAL);

        assertThat(page.content()).extracting(item -> item.content().id()).containsExactly("5");
        assertThat(page.totalElements()).isEqualTo(2);
    }

    @Test
    void anAuthorCanBeMutedOnlyIfTheyExistAndAreSomeoneElse() {
        when(accounts.exists(9L)).thenReturn(true);

        service.muteAuthor(USER, 9);
        assertThatThrownBy(() -> service.muteAuthor(USER, USER))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.muteAuthor(USER, 10))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(404));

        verify(port).muteAuthor(USER, 9, NOW);
        assertThat(evicted).containsExactly(USER);
    }

    @Test
    void mutingAnAliasStoresItsCanonicalTagAndAMergedPairCountsOnce() {
        when(port.findMutedTags(USER)).thenReturn(List.of());
        service.muteTag(USER, 21);
        verify(port).muteTag(USER, 20, NOW);

        // 已经满额，其中一条是别名 21：再屏蔽它的规范标签不算新增，放行；换一个新标签就超了
        List<Entry> full = new ArrayList<>(List.of(new Entry(21, NOW)));
        for (long id = 1_000; full.size() < MAX_MUTED_TAGS; id++) full.add(new Entry(id, NOW));
        when(port.findMutedTags(USER)).thenReturn(full);
        service.muteTag(USER, 20);
        assertThatThrownBy(() -> service.muteTag(USER, 30))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.muteTag(USER, 99))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(404));
    }

    @Test
    void restoringACanonicalTagAlsoRestoresTheAliasMutedBeforeTheMerge() {
        when(port.findMutedTags(USER)).thenReturn(List.of(new Entry(21, NOW), new Entry(30, NOW)));

        service.unmuteTag(USER, 20);

        verify(port).unmuteTags(USER, List.of(21L));
        assertThat(evicted).containsExactly(USER);
    }

    @Test
    void restoringATagThatWasNeverMutedChangesNothing() {
        when(port.findMutedTags(USER)).thenReturn(List.of(new Entry(30, NOW)));

        service.unmuteTag(USER, 20);

        verify(port, never()).unmuteTags(anyLong(), anyCollection());
        assertThat(evicted).isEmpty();
    }

    @Test
    void mutedTagsAreListedAndAppliedAsCanonicalTagsOnce() {
        // 「紫悦」和「暮光闪闪」都屏蔽过，合并后是同一个：只列一次，时间取较新的
        when(port.findMutedTags(USER)).thenReturn(List.of(
                new Entry(21, NOW), new Entry(20, NOW.minusSeconds(60)), new Entry(30, NOW.minusSeconds(120))));
        when(port.recentDismissedArticleIds(USER, MAX_DISMISSED_ARTICLES)).thenReturn(List.of(5L));
        when(port.findMutedAuthors(USER)).thenReturn(List.of(new Entry(9, NOW)));

        assertThat(service.mutedTags(USER)).containsExactly(
                new RecommendationFeedbackView.MutedTag(20, "暮光闪闪", NOW),
                new RecommendationFeedbackView.MutedTag(30, "搞笑", NOW.minusSeconds(120)));
        assertThat(service.feedbackOf(USER)).isEqualTo(new NegativeFeedback(Set.of(5L), Set.of(9L), Set.of(20L, 30L)));
    }

    private static ContentFeedView.Item card(long id) {
        return new ContentFeedView.Item(Long.toString(id), "1", ArticleType.VIDEO, "作品 " + id, "",
                null, null, new ContentFeedView.StatisticsView(0, 0, 0, 0), NOW, List.of(), null);
    }

    private static BusinessClock clock() {
        return new BusinessClock() {
            @Override public Instant now() { return NOW; }
            @Override public LocalDate today() { return LocalDate.of(2026, 9, 25); }
            @Override public Instant startOfDay(LocalDate date) { return NOW; }
        };
    }
}
