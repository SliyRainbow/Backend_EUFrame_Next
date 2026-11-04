package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiBusinessCode;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.in.ReadLiteratureChapterUseCase;
import com.eypasoft.euframe.content.application.query.LiteratureChapterView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LiteratureChapterControllerTest {

    private static final GetViewerContentRatingUseCase GENERAL = viewer -> ContentRating.GENERAL;

    private final ReadLiteratureChapterUseCase chapters = mock(ReadLiteratureChapterUseCase.class);
    private final LiteratureChapterController controller = new LiteratureChapterController(chapters, GENERAL);

    @Test
    void servesAReadableChapterWithStringIdsAndItsNeighbours() throws Exception {
        Instant now = Instant.parse("2026-09-27T00:00:00Z");
        when(chapters.read(70, 700, null, ContentRating.GENERAL)).thenReturn(new ReadLiteratureChapterUseCase.Readable(
                new LiteratureChapterView.ReadableChapter("700", "70", 0, "第一章", "<p>正文</p>", 2, now, now, null, "701")));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).setCustomArgumentResolvers(new GuestPrincipalResolver()).build();

        mvc.perform(get("/api/content/articles/70/chapters/700"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("700"))
                .andExpect(jsonPath("$.data.articleId").value("70"))
                .andExpect(jsonPath("$.data.nextChapterId").value("701"))
                .andExpect(jsonPath("$.data.bodyHtml").value("<p>正文</p>"));
    }

    /** 分级不足与作品详情同一个业务码，响应里不带正文 */
    @Test
    void restrictedChaptersRevealNothingButTheRatingCode() throws Exception {
        when(chapters.read(70, 700, null, ContentRating.GENERAL)).thenReturn(new ReadLiteratureChapterUseCase.RatingRestricted());
        when(chapters.read(70, 799, null, ContentRating.GENERAL)).thenReturn(new ReadLiteratureChapterUseCase.NotFound());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).setCustomArgumentResolvers(new GuestPrincipalResolver()).build();

        mvc.perform(get("/api/content/articles/70/chapters/700"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiBusinessCode.RATING_RESTRICTED))
                .andExpect(jsonPath("$.data").doesNotExist());
        mvc.perform(get("/api/content/articles/70/chapters/799"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    void servesTheAuthorTheChapterBodyTheyAreEditing() {
        when(chapters.editable(70, 700, 9)).thenReturn(Optional.of(
                new LiteratureChapterView.ChapterBody("700", "第一章", "<p>正文</p>", 2)));

        var found = controller.editable(70, 700, user(9L));
        assertEquals(HttpStatus.OK, found.getStatusCode());
        assertEquals("<p>正文</p>", found.getBody().getData().bodyHtml());
        assertEquals(HttpStatus.NOT_FOUND, controller.editable(70, 701, user(9L)).getStatusCode());
    }

    @Test
    void loadingAChapterForEditingRequiresASignedInUser() {
        assertEquals(401, assertThrows(BusinessException.class, () -> controller.editable(70, 700, null)).getCode());
    }

    private static AuthenticatedUser user(long id) {
        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(id);
        return user;
    }

    /** standalone MockMvc 没有 Spring Security 的 resolver，@AuthenticationPrincipal 解析为 null（游客）。 */
    private record GuestPrincipalResolver() implements org.springframework.web.method.support.HandlerMethodArgumentResolver {
        @Override
        public boolean supportsParameter(org.springframework.core.MethodParameter parameter) {
            return parameter.hasParameterAnnotation(org.springframework.security.core.annotation.AuthenticationPrincipal.class);
        }

        @Override
        public Object resolveArgument(
                org.springframework.core.MethodParameter parameter,
                org.springframework.web.method.support.ModelAndViewContainer mavContainer,
                org.springframework.web.context.request.NativeWebRequest webRequest,
                org.springframework.web.bind.support.WebDataBinderFactory binderFactory
        ) {
            return null;
        }
    }
}
