package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase.PickItem;
import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase.WritePick;
import com.eypasoft.euframe.content.application.port.out.ChannelHeroPickPort;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChannelHeroPickServiceTest {
    private final ChannelHeroPickPort store = mock(ChannelHeroPickPort.class);
    private final ChannelHeroPickService service = new ChannelHeroPickService(store);

    @Test
    void normalizesRecommendationsReplacesPicksAndClearsRemovedIds() {
        when(store.readChannelVersion(ArticleType.VIDEO, true)).thenReturn(3L);
        when(store.currentPickedIds(ArticleType.VIDEO)).thenReturn(Set.of(101L, 102L));
        when(store.existingChannelArticles(ArticleType.VIDEO, Set.of(102L, 103L))).thenReturn(Set.of(102L, 103L));
        when(store.publiclyAvailableArticles(ArticleType.VIDEO, Set.of(103L))).thenReturn(Set.of(103L));
        PickItem first = new PickItem(
                1, "102", "Video Two", "Summary", null, "7", "author", "Author",
                ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, ContentRating.GENERAL, true, "编辑推荐 二号"
        );
        PickItem second = new PickItem(
                2, "103", "Video Three", "Summary", null, "7", "author", "Author",
                ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC, ContentRating.GENERAL, true, "新入选推荐"
        );
        when(store.listPicks(ArticleType.VIDEO)).thenReturn(List.of(first, second));

        var result = service.replaceChannelPicks(
                ArticleType.VIDEO,
                List.of(
                        new WritePick(102L, "  编辑推荐\n二号  "),
                        new WritePick(103L, " 新入选推荐 ")
                ),
                3L,
                42L
        );

        verify(store).replaceChannelPicks(
                ArticleType.VIDEO,
                List.of(
                        new WritePick(102L, "编辑推荐 二号"),
                        new WritePick(103L, "新入选推荐")
                ),
                Set.of(101L),
                42L
        );
        assertThat(result.version()).isEqualTo(4L);
        assertThat(result.heroSlotCount()).isEqualTo(5);
        assertThat(result.items()).containsExactly(first, second);
    }

    @Test
    void rejectsConcurrentVersionMismatchWithConflictStatus() {
        when(store.readChannelVersion(ArticleType.GAME, true)).thenReturn(5L);

        assertThatThrownBy(() -> service.replaceChannelPicks(
                ArticleType.GAME, List.of(new WritePick(88L, "推荐语")), 4L, 42L
        )).isInstanceOf(BusinessException.class)
                .extracting("status")
                .isEqualTo(409);
    }

    @Test
    void rejectsUnpublishedNewlyAddedWorkWhileAllowingReorderOfExistingUnavailablePick() {
        when(store.readChannelVersion(ArticleType.LITERATURE, true)).thenReturn(1L);
        when(store.currentPickedIds(ArticleType.LITERATURE)).thenReturn(Set.of(200L));
        when(store.existingChannelArticles(ArticleType.LITERATURE, Set.of(200L, 201L)))
                .thenReturn(Set.of(200L, 201L));
        when(store.publiclyAvailableArticles(ArticleType.LITERATURE, Set.of(201L))).thenReturn(Set.of());

        assertThatThrownBy(() -> service.replaceChannelPicks(
                ArticleType.LITERATURE,
                List.of(new WritePick(200L, "保留"), new WritePick(201L, "未发布稿件")),
                1L,
                42L
        )).isInstanceOf(BusinessException.class)
                .hasMessageContaining("已发布、公开可见");

        when(store.existingChannelArticles(ArticleType.LITERATURE, Set.of(200L))).thenReturn(Set.of(200L));
        when(store.listPicks(ArticleType.LITERATURE)).thenReturn(List.of());
        var updated = service.replaceChannelPicks(
                ArticleType.LITERATURE, List.of(new WritePick(200L, "修订已入选作品推荐语")), 1L, 42L
        );
        assertThat(updated.version()).isEqualTo(2L);
    }

    @Test
    void rejectsDuplicatesOversizedCopyTooManyPicksAndAnonymousEditorBeforeTouchingDatabase() {
        assertThatThrownBy(() -> service.replaceChannelPicks(ArticleType.MUSIC, List.of(), 0L, 0L))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.replaceChannelPicks(
                ArticleType.MUSIC, List.of(new WritePick(9L, "a"), new WritePick(9L, "b")), 0L, 42L
        )).isInstanceOf(BusinessException.class).hasMessageContaining("重复");
        assertThatThrownBy(() -> service.replaceChannelPicks(
                ArticleType.MUSIC, List.of(new WritePick(9L, "x".repeat(301))), 0L, 42L
        )).isInstanceOf(BusinessException.class).hasMessageContaining("300");
        List<WritePick> thirteen = LongStream.rangeClosed(1, 13)
                .mapToObj(id -> new WritePick(id, "ok"))
                .toList();
        assertThatThrownBy(() -> service.replaceChannelPicks(ArticleType.MUSIC, thirteen, 0L, 42L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("12");
        verifyNoInteractions(store);
    }
}
