package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.NegativeFeedbackQuery;
import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 缓存的候选是人人一样的；因人而异的「不感兴趣」在取出之后按查看者过滤，关掉个性化的人与游客看到的一样。 */
class RelatedContentServiceTest {
    private static final long VIEWER = 7;
    private static final Instant NOW = Instant.parse("2026-09-25T06:00:00Z");
    /** 候选作品 → 作者 */
    private static final Map<Long, String> AUTHORS = Map.of(2L, "100", 3L, "200", 4L, "100", 5L, "300");

    private final RelatedContentCandidates candidates = mock(RelatedContentCandidates.class);
    private final ListContentByIdsUseCase cards = mock(ListContentByIdsUseCase.class);
    private final ManagePrivacySettingUseCase privacy = mock(ManagePrivacySettingUseCase.class);
    private final NegativeFeedbackQuery feedback = mock(NegativeFeedbackQuery.class);
    private final RelatedContentService service = new RelatedContentService(candidates, cards, privacy, feedback);

    @BeforeEach
    void setUp() {
        when(candidates.rankedFor(1, ContentRating.GENERAL)).thenReturn(new ArrayList<>(List.of(2L, 3L, 4L, 5L)));
        when(cards.listVisible(anyList(), eq(ContentRating.GENERAL))).thenAnswer(call -> call.<List<Long>>getArgument(0)
                .stream().map(RelatedContentServiceTest::card).toList());
        // 不想看 3 号这部、不想看 300 号作者（5 号是他的）
        when(feedback.feedbackOf(VIEWER)).thenReturn(new NegativeFeedback(Set.of(3L), Set.of(300L), Set.of()));
        when(privacy.settingOf(VIEWER)).thenReturn(PrivacySetting.DEFAULT);
    }

    @Test
    void guestsGetTheSharedListCutToSize() {
        assertThat(ids(service.related(null, 1, 3, ContentRating.GENERAL))).containsExactly(2L, 3L, 4L);
        verifyNoInteractions(privacy, feedback);
    }

    @Test
    void theViewersOwnNoThanksComeOffTheSharedList() {
        assertThat(ids(service.related(VIEWER, 1, 10, ContentRating.GENERAL))).containsExactly(2L, 4L);
    }

    @Test
    void withPersonalizationOffTheViewerSeesWhatGuestsSee() {
        when(privacy.settingOf(VIEWER)).thenReturn(new PrivacySetting(true, false));

        assertThat(ids(service.related(VIEWER, 1, 10, ContentRating.GENERAL))).containsExactly(2L, 3L, 4L, 5L);
        verify(feedback, never()).feedbackOf(anyLong());
    }

    @Test
    void aWorkWithNothingRelatedNeedsNoCards() {
        when(candidates.rankedFor(9, ContentRating.GENERAL)).thenReturn(new ArrayList<>());

        assertThat(service.related(VIEWER, 9, 10, ContentRating.GENERAL)).isEmpty();
        verifyNoInteractions(cards);
    }

    private static ContentFeedView.Item card(long id) {
        return new ContentFeedView.Item(Long.toString(id), AUTHORS.get(id), ArticleType.VIDEO, "作品 " + id, "",
                null, null, new ContentFeedView.StatisticsView(0, 0, 0, 0), NOW, List.of(), null);
    }

    private static List<Long> ids(List<ContentFeedView.Item> items) {
        return items.stream().map(item -> Long.parseLong(item.id())).toList();
    }
}
