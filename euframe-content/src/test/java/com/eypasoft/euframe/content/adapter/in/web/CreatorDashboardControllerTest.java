package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.application.port.in.BatchManageCreatorWorksUseCase;
import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
        when(useCase.works(anyLong(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(PageResult.empty(0, 10));
        AuthenticatedUser user = user(11L);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new CreatorDashboardController(useCase))
                .setCustomArgumentResolvers(new AuthenticationPrincipalResolver(user))
                .build();

        mvc.perform(get("/api/v1/content/creator/works")
                        .param("type", "VIDEO")
                        .param("status", "DRAFT")
                        .param("keyword", "hello")
                        .param("sort", "LIKES")
                        .param("page", "2")
                        .param("size", "10"))
                .andExpect(status().isOk());

        verify(useCase).works(11L, ArticleType.VIDEO, ArticleStatus.DRAFT, "hello",
                GetCreatorDashboardUseCase.WorkSort.LIKES, 2, 10);
    }

    @Test
    void batchEndpointsForwardAuthenticatedOwnerAndPayload() throws Exception {
        GetCreatorDashboardUseCase query = mock(GetCreatorDashboardUseCase.class);
        BatchManageCreatorWorksUseCase batch = mock(BatchManageCreatorWorksUseCase.class);
        var batchResult = new BatchManageCreatorWorksUseCase.BatchResult(
                List.of("101"),
                List.of(new BatchManageCreatorWorksUseCase.FailedItem("102", 409, "conflict")));
        when(batch.batchDelete(eq(11L), any())).thenReturn(batchResult);
        when(batch.batchUpdateStatus(eq(11L), eq(ArticleStatus.ARCHIVED), any())).thenReturn(batchResult);
        AuthenticatedUser user = user(11L);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new CreatorDashboardController(query, batch))
                .setCustomArgumentResolvers(new AuthenticationPrincipalResolver(user))
                .build();

        mvc.perform(post("/api/v1/content/creator/works/batch/delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"id\":\"101\",\"expectedVersion\":2},{\"id\":102,\"expectedVersion\":1}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.succeeded[0]").value("101"))
                .andExpect(jsonPath("$.data.failed[0].id").value("102"))
                .andExpect(jsonPath("$.data.failed[0].status").value(409));

        mvc.perform(post("/api/v1/content/creator/works/batch/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ARCHIVED\",\"items\":[{\"id\":101,\"expectedVersion\":2}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.succeeded[0]").value("101"));

        verify(batch).batchDelete(11L, List.of(
                new BatchManageCreatorWorksUseCase.WorkTarget(101L, 2L),
                new BatchManageCreatorWorksUseCase.WorkTarget(102L, 1L)));
        verify(batch).batchUpdateStatus(11L, ArticleStatus.ARCHIVED,
                List.of(new BatchManageCreatorWorksUseCase.WorkTarget(101L, 2L)));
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
