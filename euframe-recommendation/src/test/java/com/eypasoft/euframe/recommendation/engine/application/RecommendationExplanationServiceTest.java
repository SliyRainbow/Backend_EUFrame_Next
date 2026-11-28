package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.port.in.ContentFeatureQuery;
import com.eypasoft.euframe.content.application.port.in.ContentTagQuery;
import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.content.application.query.ContentTagView.TagRef;
import com.eypasoft.euframe.content.application.query.TagStatistics;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationExplanationView;
import com.eypasoft.euframe.recommendation.engine.domain.Interaction;
import com.eypasoft.euframe.recommendation.engine.domain.InteractionKind;
import com.eypasoft.euframe.recommendation.engine.domain.UserSignals;
import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecommendationExplanationServiceTest {
    private static final long USER = 7;
    private static final Instant NOW = Instant.parse("2026-09-25T06:00:00Z");
    /** 全站 1000 部：「暮光」80 部、「治愈」40 部、「搬运」450 部 */
    private static final long PONY = 2, HEALING = 3, REPOST = 1;
    private static final Map<Long, String> NAMES = Map.of(PONY, "暮光", HEALING, "治愈", REPOST, "搬运");

    private final SignalCollector signals = mock(SignalCollector.class);
    private final ContentFeatureQuery features = mock(ContentFeatureQuery.class);
    private final ListContentByIdsUseCase cards = mock(ListContentByIdsUseCase.class);
    private final ContentTagQuery tags = mock(ContentTagQuery.class);
    private final ManagePrivacySettingUseCase privacy = mock(ManagePrivacySettingUseCase.class);
    private final RecommendationExplanationService service =
            new RecommendationExplanationService(signals, features, cards, tags, privacy, clock());

    @BeforeEach
    void setUp() {
        // 他选了「暮光」；赞过的两部都是「治愈」
        when(signals.collect(USER)).thenReturn(new UserSignals(USER,
                List.of(Interaction.of(11, InteractionKind.LIKE, NOW), Interaction.of(12, InteractionKind.LIKE, NOW)),
                Set.of(), Set.of(PONY), NegativeFeedback.NONE));
        when(features.features(anyCollection(), eq(ContentRating.GENERAL))).thenAnswer(call -> {
            Map<Long, ContentFeatures> found = new HashMap<>();
            for (Object id : call.<Collection<?>>getArgument(0)) {
                if (id.equals(11L) || id.equals(12L)) found.put((Long) id, work((Long) id, 100, HEALING));
                if (id.equals(5L)) found.put(5L, work(5, USER, REPOST, PONY, HEALING));
                if (id.equals(6L)) found.put(6L, work(6, 100, REPOST));
            }
            return found;
        });
        when(features.tagStatistics()).thenReturn(new TagStatistics(1000, Map.of(PONY, 80, HEALING, 40, REPOST, 450)));
        when(tags.canonicalTags(anyCollection())).thenAnswer(call -> {
            Map<Long, TagRef> found = new HashMap<>();
            for (Object id : call.<Collection<?>>getArgument(0)) found.put((Long) id, new TagRef((Long) id, NAMES.get(id)));
            return found;
        });
        when(privacy.settingOf(USER)).thenReturn(PrivacySetting.DEFAULT);
    }

    @Test
    void theProfileShowsWhereEachInterestComesFromRelativeToTheStrongest() {
        RecommendationExplanationView.InterestProfile profile = service.interestProfile(USER, ContentRating.GENERAL);

        // 治愈：行为推断，6 × ln((6 + 5 × 0.04) / 11 / 0.04)；暮光：自己选的，取它的一半
        assertThat(profile.personalized()).isTrue();
        assertThat(profile.tags()).containsExactly(
                new RecommendationExplanationView.InterestTag(HEALING, "治愈", 1.0, false, true),
                new RecommendationExplanationView.InterestTag(PONY, "暮光", 0.5, true, false));
    }

    @Test
    void nothingIsInferredForSomeoneWhoTurnedPersonalizationOff() {
        when(privacy.settingOf(USER)).thenReturn(new PrivacySetting(true, false));

        assertThat(service.interestProfile(USER, ContentRating.GENERAL))
                .isEqualTo(new RecommendationExplanationView.InterestProfile(false, List.of()));
        verify(signals, never()).collect(anyLong());
    }

    @Test
    void aCardOffersOnlyTagsThatMatchTheInterestsAndNeverTheViewerHimself() {
        when(cards.listVisible(List.of(5L), ContentRating.GENERAL)).thenReturn(List.of(card(5, USER)));
        when(cards.listVisible(List.of(6L), ContentRating.GENERAL)).thenReturn(List.of(card(6, 100)));

        // 5 号是他自己发的：不给作者一项；「搬运」不是他的兴趣，不给
        assertThat(service.feedbackTargets(USER, 5, ContentRating.GENERAL)).isEqualTo(
                new RecommendationExplanationView.FeedbackTargets(5, null,
                        List.of(new TagRef(HEALING, "治愈"), new TagRef(PONY, "暮光"))));
        assertThat(service.feedbackTargets(USER, 6, ContentRating.GENERAL)).isEqualTo(
                new RecommendationExplanationView.FeedbackTargets(6,
                        new RecommendationExplanationView.Author(100, "作者 100"), List.of()));
        assertThatThrownBy(() -> service.feedbackTargets(USER, 8, ContentRating.GENERAL))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getStatus()).isEqualTo(404));
    }

    private static ContentFeatures work(long id, long authorId, Long... tagIds) {
        return new ContentFeatures(id, authorId, ArticleType.VIDEO, NOW, List.of(tagIds));
    }

    private static ContentFeedView.Item card(long id, long authorId) {
        return new ContentFeedView.Item(Long.toString(id), Long.toString(authorId), ArticleType.VIDEO, "作品 " + id, "",
                null, new ContentFeedView.AuthorView(Long.toString(authorId), "作者 " + authorId, null),
                new ContentFeedView.StatisticsView(0, 0, 0, 0), NOW, List.of(), null);
    }

    private static BusinessClock clock() {
        return new BusinessClock() {
            @Override public Instant now() { return NOW; }
            @Override public LocalDate today() { return LocalDate.of(2026, 9, 25); }
            @Override public Instant startOfDay(LocalDate date) { return NOW; }
        };
    }
}
