package com.eypasoft.euframe.search.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.in.SearchContentUseCase;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.forum.application.port.in.SearchForumUseCase;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.search.dto.SearchResponse;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

@Service
public class SearchService {
    private static final int OVERVIEW_SIZE = 8;

    private final SearchContentUseCase content;
    private final SearchForumUseCase forum;
    private final IdentityAccountDirectory accounts;
    private final RuntimeSettingsProvider runtimeSettings;

    public SearchService(SearchContentUseCase content, SearchForumUseCase forum, IdentityAccountDirectory accounts) {
        this(content, forum, accounts, RuntimeSettingsProvider.DEFAULTS);
    }

    @Autowired
    public SearchService(
            SearchContentUseCase content,
            SearchForumUseCase forum,
            IdentityAccountDirectory accounts,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this.content = content;
        this.forum = forum;
        this.accounts = accounts;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    public List<String> getSuggestions(String keyword, ContentRating viewerRating) {
        RuntimeSettingsProvider.FeatureModules modules = requireSearchEnabled();
        if ("00000".equals(modules.contentMask())) {
            return List.of();
        }
        return content.suggestions(keyword, OVERVIEW_SIZE, viewerRating);
    }

    public SearchResponse searchOverview(String keyword, ContentRating viewerRating, ForumSearchViewer viewer) {
        RuntimeSettingsProvider.FeatureModules modules = requireSearchEnabled();
        SearchResponse response = new SearchResponse();
        var grouped = "00000".equals(modules.contentMask())
                ? java.util.Map.<ArticleType, PageResult<com.eypasoft.euframe.content.application.query.ContentSearchView.Item>>of()
                : content.overview(keyword, OVERVIEW_SIZE, viewerRating);
        PageResult<com.eypasoft.euframe.content.application.query.ContentSearchView.Item> emptyContent =
                PageResult.empty(0, OVERVIEW_SIZE);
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

        boolean canViewForum = modules.community()
                && (isAuthenticated(viewer) || RuntimeSettingsProvider.CommunityPolicy.of(runtimeSettings).allowGuestView());
        if (canViewForum) {
            var topics = forum.search(keyword, 1, OVERVIEW_SIZE, viewer);
            response.setTopics(topics.content());
            response.setTopicCount(topics.totalElements());
        } else {
            response.setTopics(List.of());
            response.setTopicCount(0L);
        }

        PageResult<IdentityAccountView> matchedUsers = accounts.searchPublic(keyword, 0, OVERVIEW_SIZE);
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
     * 作者昵称/头像已经由 content 的查询服务批量补齐（昵称走 昵称→用户名→用户{id} 兜底），
     * 这里直接透传即可——原先在这里再查一次 accounts，等于每次搜索多一趟批量查询。
     */
    private PageResult<SearchResponse.ContentItemView> toContentViews(
            PageResult<com.eypasoft.euframe.content.application.query.ContentSearchView.Item> page
    ) {
        return page.map(item -> new SearchResponse.ContentItemView(
                item.id(), item.authorId(), item.authorNickname(), item.authorAvatar(),
                item.title(), item.summary(), item.coverUrl(), item.type(), item.rating(), item.tags(),
                item.viewCount(), item.likeCount(), item.createdAt(), item.updatedAt(),
                item.coverWidth(), item.coverHeight(), item.preview(), item.commentCount(), item.favoriteCount(), item.publishedAt()
        ));
    }
}
