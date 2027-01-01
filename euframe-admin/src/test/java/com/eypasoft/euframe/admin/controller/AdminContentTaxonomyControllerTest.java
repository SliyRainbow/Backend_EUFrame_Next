package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.admin.service.AdminContentTaxonomyService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.GetContentTaxonomyUseCase;
import com.eypasoft.euframe.content.api.ManageContentTaxonomyUseCase;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminContentTaxonomyControllerTest {

    @Test
    void supportsFullAndFilteredCatalogAndTermLifecycle() {
        GetContentTaxonomyUseCase catalogQuery = mock(GetContentTaxonomyUseCase.class);
        ManageContentTaxonomyUseCase management = mock(ManageContentTaxonomyUseCase.class);
        AdminContentTaxonomyController controller = new AdminContentTaxonomyController(
                new AdminContentTaxonomyService(catalogQuery, management)
        );
        var animation = new ContentTaxonomyView.Term(
                10L, ArticleType.VIDEO, "animation", "动画短片", "Animation", "", null, true, 10
        );
        when(catalogQuery.getCatalog(null, false)).thenReturn(new ContentTaxonomyView.Catalog(List.of(animation)));
        when(catalogQuery.getCatalog(ArticleType.VIDEO, false))
                .thenReturn(new ContentTaxonomyView.Catalog(List.of(animation)));
        when(management.createTerm(ArticleType.VIDEO, new ManageContentTaxonomyUseCase.TermCommand(
                "pmv", "PMV 剪辑", "PMV", "", 10L, true, 20
        ))).thenReturn(new ContentTaxonomyView.Term(
                11L, ArticleType.VIDEO, "pmv", "PMV 剪辑", "PMV", "", 10L, true, 20
        ));

        assertThat(controller.catalog(null).data().terms()).containsExactly(animation);
        assertThat(controller.catalog("video").data().terms()).containsExactly(animation);

        var created = controller.createTerm("VIDEO", new AdminContentTaxonomyController.TermRequest(
                "pmv", "PMV 剪辑", "PMV", "", 10L, true, 20
        ));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getHeaders().getLocation()).hasToString("/api/v1/admin/content/taxonomy/terms/11");
        assertThat(created.getBody().data().parentId()).isEqualTo(10L);

        controller.deleteTerm(11L);
        verify(management).deleteTerm(11L);

        assertThatThrownBy(() -> controller.catalog("unknown"))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getMessageKey()).isNull();
                    assertThat(ex.getMessage()).isEqualTo("不支持的内容主分区");
                });

        var sampleRequest = new AdminContentTaxonomyController.TermRequest(
                "pmv", "PMV 剪辑", "PMV", "", 10L, true, 20
        );
        assertThatThrownBy(() -> controller.createTerm("   ", sampleRequest))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getMessageKey()).isNull();
                    assertThat(ex.getMessage()).isEqualTo("必须指定内容主分区");
                });
        assertThatThrownBy(() -> controller.createTerm("unknown", sampleRequest))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getMessageKey()).isNull();
                    assertThat(ex.getMessage()).isEqualTo("不支持的内容主分区");
                });
    }
}
