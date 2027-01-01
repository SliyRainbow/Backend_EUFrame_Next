package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.GetContentTaxonomyUseCase;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContentTaxonomyControllerTest {

    @Test
    void parsesOptionalTypeAndPreserves400ErrorMessage() {
        GetContentTaxonomyUseCase useCase = mock(GetContentTaxonomyUseCase.class);
        ContentTaxonomyController controller = new ContentTaxonomyController(useCase);
        var term = new ContentTaxonomyView.Term(
                10L, ArticleType.VIDEO, "animation", "动画短片", "Animation", "", null, true, 10
        );
        when(useCase.getCatalog(null, true)).thenReturn(new ContentTaxonomyView.Catalog(List.of(term)));
        when(useCase.getCatalog(ArticleType.VIDEO, false)).thenReturn(new ContentTaxonomyView.Catalog(List.of(term)));

        assertThat(controller.catalog(null, true).data().terms()).containsExactly(term);
        assertThat(controller.catalog("   ", true).data().terms()).containsExactly(term);
        assertThat(controller.catalog("  video ", false).data().terms()).containsExactly(term);

        assertThatThrownBy(() -> controller.catalog("unknown", true))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getMessageKey()).isNull();
                    assertThat(ex.getMessage()).isEqualTo("不支持的内容类型");
                });
    }
}
