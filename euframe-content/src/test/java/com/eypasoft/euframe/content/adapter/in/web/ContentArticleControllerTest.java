package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.application.port.in.GetContentArticleDetailUseCase;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.application.port.in.CreateContentArticleUseCase;
import com.eypasoft.euframe.content.application.port.in.RecordArticleViewUseCase;
import com.eypasoft.euframe.content.application.query.ContentArticleDetailView;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.common.security.ViewerKeyResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;

class ContentArticleControllerTest {

    private static final RecordArticleViewUseCase NOOP_VIEW_RECORDER = (articleId, viewKey) -> { };

    /** 默认只信任回环地址转发头，与 app.security.trusted-proxies 的缺省值一致。 */
    private static final ViewerKeyResolver VIEWER_KEYS = new ViewerKeyResolver(new ClientIpResolver("127.0.0.1,::1"));

    /** 测试工厂：控制器构造参数变化时只需改这一处。 */
    private static ContentArticleController controller(
            GetContentArticleDetailUseCase detail,
            CreateContentArticleUseCase create,
            GetViewerContentRatingUseCase ratings,
            RecordArticleViewUseCase recorder
    ) {
        return new ContentArticleController(detail, create, ratings, recorder, VIEWER_KEYS);
    }

    @Test
    void exposesStableStringIdsAndTypedVideoContract() throws Exception {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        CreateContentArticleUseCase createUseCase = mock(CreateContentArticleUseCase.class);
        when(useCase.getPublicDetail(eq(1L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.of(detail(ContentRating.GENERAL)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                controller(useCase, createUseCase, fixedRating(ContentRating.GENERAL), NOOP_VIEW_RECORDER))
                .setCustomArgumentResolvers(new GuestPrincipalResolver())
                .build();

        mvc.perform(get("/api/content/articles/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value("1"))
                .andExpect(jsonPath("$.data.content.kind").value("VIDEO"))
                .andExpect(jsonPath("$.data.content.episodes[0].source.id").value("101"));
    }

    @Test
    void returnsBusiness404ForUnavailableArticle() throws Exception {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        CreateContentArticleUseCase createUseCase = mock(CreateContentArticleUseCase.class);
        when(useCase.getPublicDetail(eq(99L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.empty());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                controller(useCase, createUseCase, fixedRating(ContentRating.GENERAL), NOOP_VIEW_RECORDER))
                .setCustomArgumentResolvers(new GuestPrincipalResolver())
                .build();

        mvc.perform(get("/api/content/articles/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    /**
     * 分级受限走 403 + 40331（区别于「不存在」的 404）：前端要据此渲染登录/申请通行证引导页。
     * 响应体不得包含标题、封面等任何文章字段。
     */
    @Test
    void gatesHigherRatedArticleBehindDistinctBusinessCode() throws Exception {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        CreateContentArticleUseCase createUseCase = mock(CreateContentArticleUseCase.class);
        when(useCase.getPublicDetail(eq(7L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.of(detail(ContentRating.ADULT)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                controller(useCase, createUseCase, fixedRating(ContentRating.GENERAL), NOOP_VIEW_RECORDER))
                .setCustomArgumentResolvers(new GuestPrincipalResolver())
                .build();

        mvc.perform(get("/api/content/articles/7"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ContentArticleController.RATING_RESTRICTED_CODE))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void ratingUpToArticleLevelUnlocksIt() throws Exception {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        CreateContentArticleUseCase createUseCase = mock(CreateContentArticleUseCase.class);
        when(useCase.getPublicDetail(eq(7L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.of(detail(ContentRating.ADULT)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                controller(useCase, createUseCase, fixedRating(ContentRating.ADULT), NOOP_VIEW_RECORDER))
                .setCustomArgumentResolvers(new GuestPrincipalResolver())
                .build();

        mvc.perform(get("/api/content/articles/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rating").value("ADULT"));
    }

    /** 作者对自己的内容永远可见，即便自己的分级上限低于文章分级。 */
    @Test
    void authorBypassesRatingGateForOwnArticle() {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        CreateContentArticleUseCase createUseCase = mock(CreateContentArticleUseCase.class);
        when(useCase.getPublicDetail(eq(7L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.of(detail(ContentRating.ADULT)));
        AuthenticatedAccount author = mock(AuthenticatedAccount.class);
        when(author.getId()).thenReturn(9L); // detail() 的 authorId 是 "9"

        var response = controller(useCase, createUseCase, fixedRating(ContentRating.GENERAL), NOOP_VIEW_RECORDER)
                .getDetail(7, author, mock(HttpServletRequest.class));

        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    /** 详情成功返回时计一次浏览，登录用户的去重 key 是 "u{id}"。 */
    @Test
    void recordsViewWithUserKeyWhenDetailIsServed() {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        RecordArticleViewUseCase viewRecorder = mock(RecordArticleViewUseCase.class);
        when(useCase.getPublicDetail(eq(1L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.of(detail(ContentRating.GENERAL)));
        AuthenticatedAccount viewer = mock(AuthenticatedAccount.class);
        when(viewer.getId()).thenReturn(42L);

        var response = controller(
                useCase, mock(CreateContentArticleUseCase.class), fixedRating(ContentRating.GENERAL), viewRecorder)
                .getDetail(1, viewer, mock(HttpServletRequest.class));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(viewRecorder).recordView(1L, "u42");
    }

    /** 游客的去重 key 是客户端 IP 的哈希，不落明文 IP。 */
    @Test
    void recordsViewWithHashedIpKeyForGuest() throws Exception {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        RecordArticleViewUseCase viewRecorder = mock(RecordArticleViewUseCase.class);
        when(useCase.getPublicDetail(eq(1L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.of(detail(ContentRating.GENERAL)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                controller(useCase, mock(CreateContentArticleUseCase.class),
                        fixedRating(ContentRating.GENERAL), viewRecorder))
                .setCustomArgumentResolvers(new GuestPrincipalResolver())
                .build();

        mvc.perform(get("/api/content/articles/1").header("X-Forwarded-For", "203.0.113.7, 10.0.0.1"))
                .andExpect(status().isOk());

        verify(viewRecorder).recordView(eq(1L), argThat(
                key -> key != null && key.startsWith("ip:") && !key.contains("203.0.113.7")));
    }

    /**
     * 回归保护：来自非可信地址的请求，伪造的 X-Forwarded-For 不得改变去重 key。
     *
     * <p>修复前本控制器内联读取该头的第一段且不做任何来源校验，任何匿名客户端每次换一个
     * 伪造值就能拿到全新的 key，把同一篇作品的浏览量刷到任意值；论坛热度排序又直接消费
     * 浏览量，因此这个缺口可被用来操纵热榜。现在统一经 ViewerKeyResolver →
     * ClientIpResolver，只有直连地址本身在可信代理名单内时才采信转发头。</p>
     */
    @Test
    void ignoresSpoofedForwardedHeaderFromUntrustedClient() throws Exception {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        RecordArticleViewUseCase viewRecorder = mock(RecordArticleViewUseCase.class);
        when(useCase.getPublicDetail(eq(1L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.of(detail(ContentRating.GENERAL)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                controller(useCase, mock(CreateContentArticleUseCase.class),
                        fixedRating(ContentRating.GENERAL), viewRecorder))
                .setCustomArgumentResolvers(new GuestPrincipalResolver())
                .build();

        // 同一个非可信客户端，两次请求带上不同的伪造转发头
        mvc.perform(get("/api/content/articles/1")
                .with(clientAddress("198.51.100.4"))
                .header("X-Forwarded-For", "203.0.113.7")).andExpect(status().isOk());
        mvc.perform(get("/api/content/articles/1")
                .with(clientAddress("198.51.100.4"))
                .header("X-Forwarded-For", "203.0.113.8")).andExpect(status().isOk());

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(viewRecorder, times(2)).recordView(eq(1L), keys.capture());
        assertEquals(keys.getAllValues().get(0), keys.getAllValues().get(1),
                "非可信来源伪造 X-Forwarded-For 不应改变浏览去重 key");
    }

    /** 反向确认：请求确实来自可信代理时，转发头仍然生效，不同真实客户端各自计数。 */
    @Test
    void honoursForwardedHeaderFromTrustedProxy() throws Exception {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        RecordArticleViewUseCase viewRecorder = mock(RecordArticleViewUseCase.class);
        when(useCase.getPublicDetail(eq(1L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.of(detail(ContentRating.GENERAL)));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                controller(useCase, mock(CreateContentArticleUseCase.class),
                        fixedRating(ContentRating.GENERAL), viewRecorder))
                .setCustomArgumentResolvers(new GuestPrincipalResolver())
                .build();

        // 127.0.0.1 在 VIEWER_KEYS 的可信名单内（对齐 trusted-proxies 缺省值）
        mvc.perform(get("/api/content/articles/1")
                .with(clientAddress("127.0.0.1"))
                .header("X-Forwarded-For", "203.0.113.7")).andExpect(status().isOk());
        mvc.perform(get("/api/content/articles/1")
                .with(clientAddress("127.0.0.1"))
                .header("X-Forwarded-For", "203.0.113.8")).andExpect(status().isOk());

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(viewRecorder, times(2)).recordView(eq(1L), keys.capture());
        org.junit.jupiter.api.Assertions.assertNotEquals(
                keys.getAllValues().get(0), keys.getAllValues().get(1),
                "可信代理转发的不同客户端应得到不同的去重 key");
    }

    private static RequestPostProcessor clientAddress(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    /** 分级受限（403）与不存在（404）都不是有效浏览，不计数。 */
    @Test
    void doesNotRecordViewWhenDetailIsRestrictedOrMissing() {
        GetContentArticleDetailUseCase useCase = mock(GetContentArticleDetailUseCase.class);
        RecordArticleViewUseCase viewRecorder = mock(RecordArticleViewUseCase.class);
        when(useCase.getPublicDetail(eq(7L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.of(detail(ContentRating.ADULT)));
        when(useCase.getPublicDetail(eq(99L), org.mockito.ArgumentMatchers.nullable(Long.class))).thenReturn(Optional.empty());
        ContentArticleController controller = controller(
                useCase, mock(CreateContentArticleUseCase.class), fixedRating(ContentRating.GENERAL), viewRecorder);
        HttpServletRequest request = mock(HttpServletRequest.class);

        assertEquals(HttpStatus.FORBIDDEN, controller.getDetail(7, null, request).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, controller.getDetail(99, null, request).getStatusCode());
        verify(viewRecorder, never()).recordView(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void createsDraftWithAuthenticatedPrincipalAndIdempotencyKey() {
        GetContentArticleDetailUseCase detailUseCase = mock(GetContentArticleDetailUseCase.class);
        CreateContentArticleUseCase createUseCase = mock(CreateContentArticleUseCase.class);
        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(9L);
        UUID requestId = UUID.randomUUID();
        when(createUseCase.create(org.mockito.ArgumentMatchers.eq(requestId), org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new CreateContentArticleUseCase.CreatedArticle("77", 0, false));
        CreateContentArticleRequest request = new CreateContentArticleRequest();
        request.setType(ArticleType.VIDEO);
        request.setStatus(ArticleStatus.DRAFT);
        request.setTitle("Draft");
        request.setVideo(new CreateContentArticleRequest.VideoPayload());

        var response = controller(detailUseCase, createUseCase, fixedRating(ContentRating.GENERAL), NOOP_VIEW_RECORDER)
                .create(requestId, user, request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals("/api/content/articles/77", response.getHeaders().getLocation().toString());
    }

    private static GetViewerContentRatingUseCase fixedRating(ContentRating rating) {
        return viewer -> rating;
    }

    /** standalone MockMvc 没有 Spring Security 的 resolver，@AuthenticationPrincipal 解析为 null（游客）。 */
    private record GuestPrincipalResolver()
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
            return null;
        }
    }

    private ContentArticleDetailView detail(ContentRating rating) {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        var source = new ContentArticleDetailView.MediaSourceView(
                "101", "https://cdn.example/video.mp4", "video/mp4", 100, 1_000L, 1920, 1080
        );
        var content = new ContentArticleDetailView.VideoContentView(
                "VIDEO", List.of(new ContentArticleDetailView.VideoEpisodeView(
                "11", "Episode", 0, source, null, List.of()
        )));
        return new ContentArticleDetailView(
                "1", "9", ArticleType.VIDEO, ArticleStatus.PUBLISHED, ArticleVisibility.PUBLIC,
                "video", "Video", "Summary", "<p>Body</p>", rating,
                now, now, 0, List.of("tag"), List.of(), null, null,
                new ContentArticleDetailView.StatisticsView(1, 2, 3, 4), content
        );
    }
}
