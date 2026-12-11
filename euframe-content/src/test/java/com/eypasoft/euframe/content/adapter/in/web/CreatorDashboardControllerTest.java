package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import org.springframework.http.ProblemDetail;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

class CreatorDashboardControllerTest {

    @Test
    void anonymousDashboardReturns401() throws Exception {
        GetCreatorDashboardUseCase useCase = mock(GetCreatorDashboardUseCase.class);
        MockMvc mvc = mvc(useCase);

        mvc.perform(get("/api/v1/content/creator/dashboard"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void dashboardSerializesArticleIdsAsStrings() throws Exception {
        GetCreatorDashboardUseCase useCase = mock(GetCreatorDashboardUseCase.class);
        Instant now = Instant.parse("2026-08-06T00:00:00Z");
        var item = new CreatorDashboardView.Item(
                "9007199254740993", "VIDEO", "PUBLISHED", "Title", "Summary",
                "/api/v1/media/9001/content", now, now,
                10, 5, 2, 1, 3, null);
        when(useCase.dashboard(7L)).thenReturn(new CreatorDashboardView.Dashboard(
                Map.of("PUBLISHED", 1L), Map.of("VIDEO", 1L),
                new CreatorDashboardView.Totals(10, 5, 2, 1, 1),
                List.of(), List.of(item), List.of(item), now));
        AuthenticatedUser user = user(7L);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new CreatorDashboardController(useCase))
                .setCustomArgumentResolvers(new AuthenticationPrincipalResolver(user))
                .build();

        mvc.perform(get("/api/v1/content/creator/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recentItems[0].id").value("9007199254740993"))
                .andExpect(jsonPath("$.data.recentItems[0].coverUrl").value("/api/v1/media/9001/content"));
    }

    @Test
    void worksForwardsAuthenticatedOwnerAndFilters() throws Exception {
        GetCreatorDashboardUseCase useCase = mock(GetCreatorDashboardUseCase.class);
        when(useCase.works(anyLong(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(PageResult.empty(0, 10));
        AuthenticatedUser user = user(11L);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new CreatorDashboardController(useCase))
                .setCustomArgumentResolvers(new AuthenticationPrincipalResolver(user))
                .build();

        mvc.perform(get("/api/v1/content/creator/works")
                        .param("type", "VIDEO")
                        .param("status", "DRAFT")
                        .param("sort", "LIKES")
                        .param("page", "2")
                        .param("size", "10"))
                .andExpect(status().isOk());

        verify(useCase).works(11L, ArticleType.VIDEO, ArticleStatus.DRAFT,
                GetCreatorDashboardUseCase.WorkSort.LIKES, 2, 10);
    }

    private static MockMvc mvc(GetCreatorDashboardUseCase useCase) {
        return MockMvcBuilders.standaloneSetup(new CreatorDashboardController(useCase))
                .setCustomArgumentResolvers(new AuthenticationPrincipalResolver(null))
                .setControllerAdvice(new UnauthorizedAdvice())
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(
                        new ObjectMapper().findAndRegisterModules()))
                .build();
    }

    @RestControllerAdvice
    private static final class UnauthorizedAdvice {
        @ExceptionHandler(BusinessException.class)
        ResponseEntity<ProblemDetail> handle(BusinessException exception) {
            return ResponseEntity.status(exception.getStatus())
                    .body(ProblemDetail.forStatusAndDetail(org.springframework.http.HttpStatusCode.valueOf(exception.getStatus()), exception.getMessage()));
        }
    }

    private static AuthenticatedUser user(long id) {
        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(id);
        return user;
    }

    private record AuthenticationPrincipalResolver(AuthenticatedUser user)
            implements org.springframework.web.method.support.HandlerMethodArgumentResolver {
        @Override
        public boolean supportsParameter(org.springframework.core.MethodParameter parameter) {
            return parameter.hasParameterAnnotation(
                    org.springframework.security.core.annotation.AuthenticationPrincipal.class);
        }

        @Override
        public Object resolveArgument(
                org.springframework.core.MethodParameter parameter,
                org.springframework.web.method.support.ModelAndViewContainer mavContainer,
                org.springframework.web.context.request.NativeWebRequest webRequest,
                org.springframework.web.bind.support.WebDataBinderFactory binderFactory
        ) {
            return user;
        }
    }
}
