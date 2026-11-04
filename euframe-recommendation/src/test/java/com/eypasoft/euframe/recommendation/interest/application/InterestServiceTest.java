package com.eypasoft.euframe.recommendation.interest.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.application.port.in.ContentTagQuery;
import com.eypasoft.euframe.content.application.query.ContentTagView.TagRef;
import com.eypasoft.euframe.recommendation.feedback.application.port.in.ManageRecommendationFeedbackUseCase;
import com.eypasoft.euframe.recommendation.feedback.application.query.RecommendationFeedbackView;
import com.eypasoft.euframe.recommendation.interest.application.port.in.ManageInterestsUseCase;
import com.eypasoft.euframe.recommendation.interest.application.port.out.InterestPort;
import com.eypasoft.euframe.recommendation.interest.application.query.InterestView;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InterestServiceTest {
    private static final long USER = 7;
    private static final Instant NOW = Instant.parse("2026-09-25T06:00:00Z");

    private final InterestPort port = mock(InterestPort.class);
    private final ContentTagQuery tags = mock(ContentTagQuery.class);
    private final ManagePrivacySettingUseCase privacy = mock(ManagePrivacySettingUseCase.class);
    private final ManageRecommendationFeedbackUseCase feedback = mock(ManageRecommendationFeedbackUseCase.class);
    private final List<Long> evicted = new ArrayList<>();
    private final InterestService service = new InterestService(
            port, new CanonicalTags(tags), privacy, feedback, evicted::add, clock());

    /** 21 是 20 的别名；其余存在的标签（20、30、40、50 与 1000 起的一批）都是规范标签；99 不存在 */
    @BeforeEach
    void knownTags() {
        when(tags.canonicalTags(anyCollection())).thenAnswer(call -> {
            Map<Long, TagRef> found = new HashMap<>();
            for (Object value : call.<Collection<?>>getArgument(0)) {
                long id = (Long) value;
                if (id == 21) found.put(id, new TagRef(20, "tag-20"));
                else if (id == 20 || id == 30 || id == 40 || id == 50 || id >= 1_000) found.put(id, new TagRef(id, "tag-" + id));
            }
            return found;
        });
        when(privacy.settingOf(USER)).thenReturn(PrivacySetting.DEFAULT);
    }

    @Test
    void declaringKeepsOnlyOfferedOrAlreadyChosenTagsAsCanonicalOnes() {
        // 选项是 20、30；他早先选过 40（后来不在选项里了）；50 存在但不是选项
        when(port.findOptionTagIds()).thenReturn(List.of(20L, 30L));
        when(port.findDeclaredTagIds(USER)).thenReturn(List.of(40L));

        service.declare(USER, List.of(21L, 40L, 50L, 30L, 20L, 99L));

        // 21 换成 20、与后面的 20 合并；50 与 99 忽略
        verify(port).replaceDeclared(USER, List.of(20L, 40L, 30L), NOW);
        verify(port).markOnboardingAnswered(USER, NOW);
        // 新选上的才解除屏蔽：40 本来就选着
        verify(feedback).unmuteTags(USER, List.of(20L, 30L));
        assertThat(evicted).containsExactly(USER);
    }

    @Test
    void atMostTheLimitOfInterestsIsKept() {
        List<Long> offered = LongStream.range(1_000, 1_000 + ManageInterestsUseCase.MAX_DECLARED + 5).boxed().toList();
        when(port.findOptionTagIds()).thenReturn(offered);
        when(port.findDeclaredTagIds(USER)).thenReturn(List.of());

        service.declare(USER, offered);

        verify(port).replaceDeclared(USER, offered.subList(0, ManageInterestsUseCase.MAX_DECLARED), NOW);
    }

    @Test
    void theOnboardingShowsOnlyToPersonalizedUsersWhoHaveNotAnsweredWhileThereAreOptions() {
        when(port.findOptionTagIds()).thenReturn(List.of(20L, 30L));
        when(port.findDeclaredTagIds(USER)).thenReturn(List.of(21L));

        InterestView.Overview overview = service.overview(USER);
        assertThat(overview.onboardingPending()).isTrue();
        assertThat(overview.options()).containsExactly(
                new InterestView.Option(20, "tag-20", true), new InterestView.Option(30, "tag-30", false));
        assertThat(overview.declared()).containsExactly(new TagRef(20, "tag-20"));

        when(privacy.settingOf(USER)).thenReturn(new PrivacySetting(true, false));
        assertThat(service.overview(USER).onboardingPending()).isFalse();

        when(privacy.settingOf(USER)).thenReturn(PrivacySetting.DEFAULT);
        when(port.isOnboardingAnswered(USER)).thenReturn(true);
        assertThat(service.overview(USER).onboardingPending()).isFalse();

        when(port.isOnboardingAnswered(USER)).thenReturn(false);
        when(port.findOptionTagIds()).thenReturn(List.of());
        assertThat(service.overview(USER).onboardingPending()).isFalse();
    }

    @Test
    void anInterestMutedAfterwardsCountsAsUnpickedUntilPickedAgain() {
        // 选过 20、30，之后在首页卡片上对 20 点了「不想看」（屏蔽）
        when(port.findOptionTagIds()).thenReturn(List.of(20L, 30L));
        when(port.findDeclaredTagIds(USER)).thenReturn(List.of(20L, 30L));
        when(feedback.mutedTags(USER)).thenReturn(List.of(new RecommendationFeedbackView.MutedTag(20, "tag-20", NOW)));

        InterestView.Overview overview = service.overview(USER);
        assertThat(overview.declared()).containsExactly(new TagRef(30, "tag-30"));
        assertThat(overview.options()).extracting(InterestView.Option::selected).containsExactly(false, true);

        // 再点选 20：算新选上，解除屏蔽
        service.declare(USER, List.of(30L, 20L));
        verify(port).replaceDeclared(USER, List.of(30L, 20L), NOW);
        verify(feedback).unmuteTags(USER, List.of(20L));
    }

    @Test
    void skippingTheOnboardingChangesNoInterest() {
        service.skipOnboarding(USER);

        verify(port).markOnboardingAnswered(USER, NOW);
        verify(port, never()).replaceDeclared(anyLong(), anyCollection(), any());
        assertThat(evicted).isEmpty();
    }

    @Test
    void removingAnInterestAlsoRemovesTheAliasStoredBeforeTheMerge() {
        when(port.findDeclaredTagIds(USER)).thenReturn(List.of(21L, 30L));

        service.removeDeclared(USER, 20);
        verify(port).deleteDeclared(USER, List.of(21L));
        assertThat(evicted).containsExactly(USER);

        service.removeDeclared(USER, 99);
        verify(port, times(1)).deleteDeclared(anyLong(), anyCollection());
        assertThat(evicted).containsExactly(USER);
    }

    private static BusinessClock clock() {
        return new BusinessClock() {
            @Override public Instant now() { return NOW; }
            @Override public LocalDate today() { return LocalDate.of(2026, 9, 25); }
            @Override public Instant startOfDay(LocalDate date) { return NOW; }
        };
    }
}
