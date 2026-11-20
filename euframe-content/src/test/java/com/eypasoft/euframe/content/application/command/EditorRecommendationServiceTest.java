package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.EditorRecommendationStore;
import com.eypasoft.euframe.content.application.query.EditorRecommendationView;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EditorRecommendationServiceTest {
    private final EditorRecommendationStore store = mock(EditorRecommendationStore.class);
    private final EditorRecommendationService service = new EditorRecommendationService(store);

    @Test
    void normalizesEditorialTextAndReturnsTheNewVersion() {
        when(store.find(9L)).thenReturn(Optional.of(new EditorRecommendationView("9", "", 2)));
        when(store.update(9L, "编辑推荐 值得收藏", 2, 7)).thenReturn(1);
        assertThat(service.update(9L, "  编辑推荐\n值得收藏  ", 2, 7))
                .isEqualTo(new EditorRecommendationView("9", "编辑推荐 值得收藏", 3));
    }

    @Test
    void rejectsStaleWritesInsteadOfOverwritingAnotherEditor() {
        when(store.find(9L)).thenReturn(Optional.of(new EditorRecommendationView("9", "newer", 3)));
        assertThatThrownBy(() -> service.update(9L, "stale", 2, 7))
                .isInstanceOf(BusinessException.class).hasMessageContaining("作品已更新");
    }

    @Test
    void missingOrDeletedArticlesCannotAcquireEditorialText() {
        when(store.find(9L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(9L, "note", 0, 7)).isInstanceOf(BusinessException.class);
        verify(store, never()).update(anyLong(), anyString(), anyLong(), anyLong());
    }

    @Test
    void rejectsOversizedTextAndMissingEditorIdentityBeforeWriting() {
        assertThatThrownBy(() -> service.update(9L, "a".repeat(301), 0, 7)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.update(9L, "note", 0, 0)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(store);
    }
}
