package com.eypasoft.euframe.discovery.search.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.SearchContentUseCase;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.ContentSearchCriteria;
import com.eypasoft.euframe.content.api.query.ContentSearchView;
import com.eypasoft.euframe.forum.api.SearchForumUseCase;
import com.eypasoft.euframe.forum.application.query.ForumSearchView;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.discovery.search.dto.SearchResponse;
import com.eypasoft.euframe.discovery.search.dto.TrendingTermView;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

@Service
public class SearchService {
    public static final int DEFAULT_TRENDING_LIMIT = 10;
    public static final int MAX_TRENDING_LIMIT = 10;
    private static final int OVERVIEW_SIZE = 8;

    private final SearchContentUseCase content;
    private final SearchForumUseCase forum;
    private final IdentityAccountDirectory accounts;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Executor readExecutor;

    public SearchService(SearchContentUseCase content, SearchForumUseCase forum, IdentityAccountDirectory accounts) {
        this(content, forum, accounts, RuntimeSettingsProvider.DEFAULTS, Runnable::run);
    }

    public SearchService(
            SearchContentUseCase content,
            SearchForumUseCase forum,
            IdentityAccountDirectory accounts,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this(content, forum, accounts, runtimeSettings, Runnable::run);
    }

    @Autowired
    public SearchService(
            SearchContentUseCase content,
            SearchForumUseCase forum,
            IdentityAccountDirectory accounts,
            RuntimeSettingsProvider runtimeSettings,
            @Qualifier(SearchReadExecutorConfig.BEAN_NAME) Executor readExecutor
    ) {
        this.content = content;
        this.forum = forum;
        this.accounts = accounts;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.readExecutor = Objects.requireNonNull(readExecutor, "readExecutor");
    }

    public List<String> getSuggestions(String keyword, ContentRating viewerRating) {
        RuntimeSettingsProvider.FeatureModules modules = requireSearchEnabled();
        if ("00000".equals(modules.contentMask())) {
            return List.of();
        }
        return content.suggestions(keyword, OVERVIEW_SIZE, viewerRating);
    }

    /**
     * 获取当前查看者分级可见的热门搜索词，按「条数 + 分级上限 + 启用分区掩码」做短期共享缓存，
     * 防止高分级标签泄露给游客或未持有通行证的普通用户。
     */
    @Cacheable(
            cacheNames = "search-trending",
            key = "#root.target.trendingCacheKey(#limit, #viewerRating)",
            condition = "#root.target.isSearchEnabled()",
            sync = true
    )
    public List<TrendingTermView> getTrendingTerms(int limit, ContentRating viewerRating) {
        RuntimeSettingsProvider.FeatureModules modules = requireSearchEnabled();
        if ("00000".equals(modules.contentMask())) {
            return List.of();
        }
        int effectiveLimit = normalizeTrendingLimit(limit);
        ContentRating effectiveRating = effectiveRating(viewerRating);
        List<ContentSearchView.TrendingTag> tags = content.trendingTags(effectiveLimit, effectiveRating);
        if (tags == null || tags.isEmpty()) {
            return List.of();
        }
        List<TrendingTermView> result = new ArrayList<>(Math.min(tags.size(), effectiveLimit));
        for (ContentSearchView.TrendingTag tag : tags) {
            if (tag == null || tag.name() == null || tag.name().isBlank()) {
                continue;
            }
            result.add(new TrendingTermView(tag.name().trim(), tag.tagId(), tag.articleCount(), tag.score()));
            if (result.size() >= effectiveLimit) {
                break;
            }
        }
        return List.copyOf(result);
    }

    public boolean isSearchEnabled() {
        return RuntimeSettingsProvider.FeatureModules.of(runtimeSettings).search();
    }

    public String trendingCacheKey(int limit, ContentRating viewerRating) {
        RuntimeSettingsProvider.FeatureModules modules = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings);
        return normalizeTrendingLimit(limit) + ":" + effectiveRating(viewerRating).name() + ":" + modules.contentMask();
    }

    private static int normalizeTrendingLimit(int limit) {
        if (limit < 1) {
            return 1;
        }
        return Math.min(limit, MAX_TRENDING_LIMIT);
    }

    private static ContentRating effectiveRating(ContentRating viewerRating) {
        return viewerRating == null ? ContentRating.GENERAL : viewerRating;
    }

    public SearchResponse searchOverview(String keyword, ContentRating viewerRating, ForumSearchViewer viewer) {
        RuntimeSettingsProvider.FeatureModules modules = requireSearchEnabled();
        boolean contentEnabled = !"00000".equals(modules.contentMask());
        boolean canViewForum = modules.community()
                && (isAuthenticated(viewer) || RuntimeSettingsProvider.CommunityPolicy.of(runtimeSettings).allowGuestView());

        List<CompletableFuture<?>> submitted = new ArrayList<>(3);
        CompletableFuture<Map<ArticleType, PageResult<ContentSearchView.Item>>> contentFuture = null;
        CompletableFuture<PageResult<ForumSearchView.Item>> forumFuture = null;
        CompletableFuture<PageResult<IdentityAccountView>> usersFuture;
        try {
            if (contentEnabled) {
                contentFuture = CompletableFuture.supplyAsync(
                        () -> content.overview(keyword, OVERVIEW_SIZE, viewerRating), readExecutor);
                submitted.add(contentFuture);
            }
            if (canViewForum) {
                forumFuture = CompletableFuture.supplyAsync(
                        () -> forum.search(keyword, 1, OVERVIEW_SIZE, viewer), readExecutor);
                submitted.add(forumFuture);
            }
            usersFuture = CompletableFuture.supplyAsync(
                    () -> accounts.searchPublic(keyword, 0, OVERVIEW_SIZE), readExecutor);
            submitted.add(usersFuture);
        } catch (RuntimeException | Error ex) {
            cancelAll(submitted.toArray(CompletableFuture[]::new));
            throw ex;
        }

        awaitAll(submitted.toArray(CompletableFuture[]::new));

        SearchResponse response = new SearchResponse();
        var grouped = contentFuture != null
                ? contentFuture.join()
                : Map.<ArticleType, PageResult<ContentSearchView.Item>>of();
        PageResult<ContentSearchView.Item> emptyContent = PageResult.empty(0, OVERVIEW_SIZE);
        var videos = modules.video() ? grouped.getOrDefault(ArticleType.VIDEO, emptyContent) : emptyContent;
        var musics = modules.music() ? grouped.getOrDefault(ArticleType.MUSIC, emptyContent) : emptyContent;
        var galleries = modules.gallery() ? grouped.getOrDefault(ArticleType.GALLERY, emptyContent) : emptyContent;
        var literatures = modules.literature() ? grouped.getOrDefault(ArticleType.LITERATURE, emptyContent) : emptyContent;
        var games = modules.games() ? grouped.getOrDefault(ArticleType.GAME, emptyContent) : emptyContent;
        // 作者信息由 content 的查询服务批量补齐，这里不再重查一遍
        response.setVideos(toContentViews(videos).content());
        response.setVideoCount(videos.totalElements());
        response.setMusics(toContentViews(musics).content());
        response.setMusicCount(musics.totalElements());
        response.setGalleries(toContentViews(galleries).content());
        response.setGalleryCount(galleries.totalElements());
        response.setLiteratures(toContentViews(literatures).content());
        response.setLiteratureCount(literatures.totalElements());
        response.setGames(toContentViews(games).content());
        response.setGameCount(games.totalElements());

        if (forumFuture != null) {
            var topics = forumFuture.join();
            response.setTopics(topics.content());
            response.setTopicCount(topics.totalElements());
        } else {
            response.setTopics(List.of());
            response.setTopicCount(0L);
        }

        PageResult<IdentityAccountView> matchedUsers = usersFuture.join();
        response.setUsers(toSearchUserViews(matchedUsers).content());
        response.setUserCount(matchedUsers.totalElements());
        return response;
    }

    public PageResult<?> searchByType(String keyword, String type, int page, int size, ContentRating viewerRating,
                                     ForumSearchViewer viewer) {
        return searchByType(keyword, type, page, size, viewerRating, viewer, null);
    }

    public PageResult<?> searchByType(String keyword, String type, int page, int size, ContentRating viewerRating,
                                     ForumSearchViewer viewer, String tag) {
        RuntimeSettingsProvider.FeatureModules modules = requireSearchEnabled();
        var window = PageSizePolicy.PUBLIC.fromOneBased(page, size);
        if (tag != null && !tag.isBlank()) {
            ArticleType parsed = parseType(type);
            requireContentTypeAllowed(modules, parsed);
            if (parsed == null && "00000".equals(modules.contentMask())) {
                return PageResult.empty(window.number(), window.size());
            }
            return toContentViews(content.byTag(tag, keyword, parsed, page, size, viewerRating));
        }
        if ("USER".equalsIgnoreCase(type)) {
            return toSearchUserViews(accounts.searchPublic(keyword, window.number(), window.size()));
        }
        if ("TOPIC".equalsIgnoreCase(type) || "FORUM".equalsIgnoreCase(type)) {
            if (!modules.community()) {
                throw new BusinessException(FailureReason.MODULE_DISABLED, "forum.module_disabled", "社区论坛暂未开放");
            }
            if (!isAuthenticated(viewer) && !RuntimeSettingsProvider.CommunityPolicy.of(runtimeSettings).allowGuestView()) {
                throw new BusinessException(401, "api.authentication_required", "请先登录");
            }
            return forum.search(keyword, page, size, viewer);
        }
        ArticleType parsed = parseType(type);
        requireContentTypeAllowed(modules, parsed);
        if (parsed == null && "00000".equals(modules.contentMask())) {
            return PageResult.empty(window.number(), window.size());
        }
        return toContentViews(content.search(keyword, parsed, page, size, false, viewerRating));
    }

    public PageResult<?> searchByType(
            String keyword,
            String type,
            int page,
            int size,
            ContentRating viewerRating,
            ForumSearchViewer viewer,
            String tag,
            List<String> tags,
            List<String> excludeTags,
            String sort,
            String publishedWithin
    ) {
        RuntimeSettingsProvider.FeatureModules modules = requireSearchEnabled();
        var window = PageSizePolicy.PUBLIC.fromOneBased(page, size);
        boolean hasExtendedParams = (sort != null && !sort.isBlank())
                || (publishedWithin != null && !publishedWithin.isBlank())
                || (tags != null && !tags.isEmpty())
                || (excludeTags != null && !excludeTags.isEmpty());
        if (!hasExtendedParams) {
            return searchByType(keyword, type, page, size, viewerRating, viewer, tag);
        }
        ContentSearchCriteria validated = ContentSearchCriteria.of(
                keyword, null, sort, publishedWithin, tag, tags, excludeTags);
        if (validated.isEmpty()) {
            return PageResult.empty(window.number(), window.size());
        }
        if (validated.tags().isEmpty() && validated.excludeTags().isEmpty()) {
            if ("USER".equalsIgnoreCase(type)) {
                return toSearchUserViews(accounts.searchPublic(keyword, window.number(), window.size()));
            }
            if ("TOPIC".equalsIgnoreCase(type) || "FORUM".equalsIgnoreCase(type)) {
                if (!modules.community()) {
                    throw new BusinessException(FailureReason.MODULE_DISABLED, "forum.module_disabled", "社区论坛暂未开放");
                }
                if (!isAuthenticated(viewer) && !RuntimeSettingsProvider.CommunityPolicy.of(runtimeSettings).allowGuestView()) {
                    throw new BusinessException(401, "api.authentication_required", "请先登录");
                }
                return forum.search(keyword, page, size, viewer);
            }
        }
        ArticleType parsed = parseType(type);
        requireContentTypeAllowed(modules, parsed);
        if (parsed == null && "00000".equals(modules.contentMask())) {
            return PageResult.empty(window.number(), window.size());
        }
        ContentSearchCriteria criteria = new ContentSearchCriteria(
                validated.keyword(),
                parsed,
                validated.sort(),
                validated.publishedWithin(),
                validated.tags(),
                validated.excludeTags()
        );
        return toContentViews(content.search(criteria, page, size, viewerRating));
    }

    private RuntimeSettingsProvider.FeatureModules requireSearchEnabled() {
        RuntimeSettingsProvider.FeatureModules modules = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings);
        if (!modules.search()) {
            throw new BusinessException(FailureReason.MODULE_DISABLED, "search.module_disabled", "搜索功能暂未开放");
        }
        return modules;
    }

    private static void requireContentTypeAllowed(RuntimeSettingsProvider.FeatureModules modules, ArticleType type) {
        if (type != null && !modules.allowsArticleType(type.name())) {
            throw new BusinessException(FailureReason.MODULE_DISABLED, "content.module_disabled", "该内容分区暂未开放");
        }
    }

    private static boolean isAuthenticated(ForumSearchViewer viewer) {
        return viewer != null && viewer.userId() != null && viewer.userId() > 0;
    }

    private ArticleType parseType(String value) {
        try {
            String normalized = value.trim().toUpperCase(Locale.ROOT);
            // The content query already supports an unfiltered, globally ordered article page.
            return "ALL".equals(normalized) ? null : ArticleType.valueOf(normalized);
        } catch (RuntimeException exception) {
            throw new BusinessException("不支持的搜索内容类型");
        }
    }

    private PageResult<SearchResponse.SearchUserView> toSearchUserViews(PageResult<IdentityAccountView> page) {
        return page.map(user -> new SearchResponse.SearchUserView(
                user.id(), user.nickname(), user.username(), user.avatar(), user.bio(), user.level()
        ));
    }

    /**
     * 作者昵称与头像已由内容域查询服务按当前页作者集合单次批量解析并完成缺省值回退，此处直接做传输结构映射。
     */
    private PageResult<SearchResponse.ContentItemView> toContentViews(
            PageResult<ContentSearchView.Item> page
    ) {
        return page.map(item -> new SearchResponse.ContentItemView(
                item.id(), item.authorId(), item.authorNickname(), item.authorAvatar(),
                item.title(), item.summary(), item.coverUrl(), item.type(), item.rating(), item.tags(),
                item.viewCount(), item.likeCount(), item.createdAt(), item.updatedAt(),
                item.coverWidth(), item.coverHeight(), item.preview(), item.commentCount(), item.favoriteCount(), item.publishedAt()
        ));
    }

    static void awaitAll(CompletableFuture<?>... futures) {
        if (futures.length == 0) {
            return;
        }
        CompletableFuture<Void> all = CompletableFuture.allOf(futures);
        CompletableFuture<Void> failFast = new CompletableFuture<>();
        for (CompletableFuture<?> future : futures) {
            future.whenComplete((value, error) -> {
                if (error != null && failFast.completeExceptionally(error)) {
                    cancelAll(futures);
                }
            });
        }
        all.whenComplete((ignored, error) -> {
            if (error == null) {
                failFast.complete(null);
            } else if (failFast.completeExceptionally(error)) {
                cancelAll(futures);
            }
        });
        try {
            failFast.join();
        } catch (CompletionException ex) {
            cancelAll(futures);
            throw unwrap(ex);
        } catch (RuntimeException | Error ex) {
            cancelAll(futures);
            throw ex;
        }
    }

    private static void cancelAll(CompletableFuture<?>... futures) {
        for (CompletableFuture<?> future : futures) {
            if (future != null && !future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private static RuntimeException unwrap(Throwable ex) {
        Throwable current = ex;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        if (current instanceof RuntimeException runtime) {
            return runtime;
        }
        if (current instanceof Error error) {
            throw error;
        }
        return new CompletionException(current);
    }
}
