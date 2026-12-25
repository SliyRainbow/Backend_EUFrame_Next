package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.api.query.ContentFeatures;
import com.eypasoft.euframe.content.api.query.ContentScope;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecommendationViewer;
import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationExposureStore;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationSessionStore;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationReason;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationSession;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.recommendation.privacy.application.port.in.ManagePrivacySettingUseCase;
import com.eypasoft.euframe.recommendation.privacy.domain.PrivacySetting;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyBoolean;

class RecommendationExposureServiceTest {
    private final RecommendationSessionStore sessions = mock(RecommendationSessionStore.class);
    private final RecommendationExposureStore exposures = mock(RecommendationExposureStore.class);
    private final HomeFeedStatPort stats = mock(HomeFeedStatPort.class);
    private final ContentFeatureQuery content = mock(ContentFeatureQuery.class);
    private final ManagePrivacySettingUseCase privacy = mock(ManagePrivacySettingUseCase.class);
    private final BusinessClock clock = mock(BusinessClock.class);
    private final ContentScope scope = new ContentScope(ArticleType.GAME, null);
    private final RecommendationViewer viewer = RecommendationViewer.member(1, ContentRating.GENERAL);
    private final RecommendationExposureService service = new RecommendationExposureService(sessions, exposures, stats, content, privacy, clock);

    @Test
    void ignoresForeignBatchesAndDisabledPersonalization() {
        when(privacy.settingOf(1)).thenReturn(new PrivacySetting(true, false));
        service.record(viewer, "foreign", scope, List.of(5L), false);
        verifyNoInteractions(sessions, exposures, stats);
        when(privacy.settingOf(1)).thenReturn(PrivacySetting.DEFAULT);
        when(sessions.find(1, scope)).thenReturn(Optional.empty());
        service.record(viewer, "foreign", scope, List.of(5L), false);
        verifyNoInteractions(exposures, stats);
    }

    @Test
    void recordsOnlyCurrentlyVisibleSessionMembersUsingTheStoredReason() {
        LocalDate day = LocalDate.of(2026, 11, 19);
        var session = new RecommendationSession(4, ContentRating.GENERAL,
                List.of(new RecommendedArticle(5, new RecommendationReason(RecallChannel.DISCOVERY, null)),
                        new RecommendedArticle(6, new RecommendationReason(RecallChannel.INTEREST, 9L))), scope);
        when(privacy.settingOf(1)).thenReturn(PrivacySetting.DEFAULT);
        when(sessions.find(1, scope)).thenReturn(Optional.of(session));
        when(clock.today()).thenReturn(day);
        when(content.features(List.of(5L, 6L), ContentRating.GENERAL, scope)).thenReturn(Map.of(5L,
                new ContentFeatures(5, 8, ArticleType.GAME, Instant.EPOCH, List.of())));
        when(exposures.record(1, scope, day, Map.of(5L, RecallChannel.DISCOVERY), true))
                .thenReturn(Map.of(5L, new RecommendationExposureStore.Receipt(true, true, RecallChannel.DISCOVERY)));
        service.record(viewer, session.batchId(), scope, List.of(5L, 6L, 999L, 5L), true);
        verify(sessions).markExposed(1, Set.of(5L));
        verify(stats).addObserved(day, "GAME", Map.of(RecallChannel.DISCOVERY, 1), Map.of(RecallChannel.DISCOVERY, 1));
        verify(exposures, times(1)).record(anyLong(), any(), any(), any(), anyBoolean());
    }

    @Test
    void attributesExposureViaBatchSnapshotEvenAfterScopedSessionWasEvicted() {
        LocalDate day = LocalDate.of(2026, 11, 19);
        var session = new RecommendationSession(4, ContentRating.GENERAL,
                List.of(new RecommendedArticle(5, new RecommendationReason(RecallChannel.DISCOVERY, null))), scope);
        when(privacy.settingOf(1)).thenReturn(PrivacySetting.DEFAULT);
        when(sessions.findBatch(1, scope, session.batchId())).thenReturn(Optional.of(session));
        when(sessions.find(1, scope)).thenReturn(Optional.empty());
        when(clock.today()).thenReturn(day);
        when(content.features(List.of(5L), ContentRating.GENERAL, scope)).thenReturn(Map.of(5L,
                new ContentFeatures(5, 8, ArticleType.GAME, Instant.EPOCH, List.of())));
        when(exposures.record(1, scope, day, Map.of(5L, RecallChannel.DISCOVERY), true))
                .thenReturn(Map.of(5L, new RecommendationExposureStore.Receipt(true, true, RecallChannel.DISCOVERY)));

        service.record(viewer, session.batchId(), scope, List.of(5L), true);

        verify(sessions).markExposed(1, Set.of(5L));
        verify(stats).addObserved(day, "GAME", Map.of(RecallChannel.DISCOVERY, 1), Map.of(RecallChannel.DISCOVERY, 1));
    }
}
