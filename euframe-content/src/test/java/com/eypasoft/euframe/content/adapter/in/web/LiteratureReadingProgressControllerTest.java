package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.api.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.application.port.in.LiteratureReadingProgressUseCase;
import com.eypasoft.euframe.content.application.query.LiteratureReadingProgressView;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.time.Instant;
import java.util.Optional;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LiteratureReadingProgressControllerTest {

    private static final GetViewerContentRatingUseCase TEEN = viewer -> ContentRating.TEEN;
    private static final Instant NOW = Instant.parse("2026-09-27T12:00:00Z");

    private final LiteratureReadingProgressUseCase useCase = mock(LiteratureReadingProgressUseCase.class);
    private final LiteratureReadingProgressController controller = new LiteratureReadingProgressController(useCase, TEEN);

    @Test
    void returnsSavedProgressWithStringIdsAndNoStoreCacheHeader() throws Exception {
        when(useCase.find(70L, 10L, ContentRating.TEEN))
                .thenReturn(Optional.of(new LiteratureReadingProgressView("70", "700", 0.45, NOW)));
        MockMvc mvc = mvcWithUser(user(10L));

        mvc.perform(get("/api/v1/content/articles/70/reading/progress"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.articleId").value("70"))
                .andExpect(jsonPath("$.data.chapterId").value("700"))
                .andExpect(jsonPath("$.data.scrollRatio").value(0.45))
                .andExpect(jsonPath("$.data.updatedAt").exists());
    }

    @Test
    void returnsNullDataWhenNoProgressExists() throws Exception {
        when(useCase.find(70L, 10L, ContentRating.TEEN)).thenReturn(Optional.empty());
        MockMvc mvc = mvcWithUser(user(10L));

        mvc.perform(get("/api/v1/content/articles/70/reading/progress"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @Test
    void upsertsProgressAcceptingStringChapterIdAndOptionalUpdatedAt() throws Exception {
        when(useCase.upsert(70L, 10L, ContentRating.TEEN, 701L, 0.85, NOW))
                .thenReturn(new LiteratureReadingProgressView("70", "701", 0.85, NOW));
        MockMvc mvc = mvcWithUser(user(10L));

        mvc.perform(put("/api/v1/content/articles/70/reading/progress")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"chapterId":"701","scrollRatio":0.85,"updatedAt":"2026-09-27T12:00:00Z"}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.articleId").value("70"))
                .andExpect(jsonPath("$.data.chapterId").value("701"))
                .andExpect(jsonPath("$.data.scrollRatio").value(0.85));
    }

    @Test
    void rejectsUnauthenticatedRequestsWith401() {
        assertEquals(401, assertThrows(BusinessException.class,
                () -> controller.get(70L, null)).getStatus());
        assertEquals(401, assertThrows(BusinessException.class,
                () -> controller.upsert(70L, null, new UpsertLiteratureReadingProgressRequest(700L, 0.5, NOW))).getStatus());
    }

    @Test
    void propagatesRatingRestrictedErrorFromUseCase() {
        when(useCase.upsert(70L, 10L, ContentRating.TEEN, 700L, 0.5, NOW))
                .thenThrow(new BusinessException(FailureReason.RATING_RESTRICTED, "该内容受内容分级限制"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.upsert(70L, user(10L), new UpsertLiteratureReadingProgressRequest(700L, 0.5, NOW)));
        assertEquals(FailureReason.RATING_RESTRICTED, ex.getReason());
    }

    private MockMvc mvcWithUser(AuthenticatedAccount principal) {
        return MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new StaticPrincipalResolver(principal))
                .build();
    }

    private static AuthenticatedAccount user(long id) {
        AuthenticatedAccount user = mock(AuthenticatedAccount.class);
        when(user.getId()).thenReturn(id);
        return user;
    }

    private record StaticPrincipalResolver(AuthenticatedAccount principal) implements HandlerMethodArgumentResolver {
        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return parameter.hasParameterAnnotation(AuthenticationPrincipal.class);
        }

        @Override
        public Object resolveArgument(
                MethodParameter parameter,
                ModelAndViewContainer mavContainer,
                NativeWebRequest webRequest,
                WebDataBinderFactory binderFactory
        ) {
            return principal;
        }
    }
}
