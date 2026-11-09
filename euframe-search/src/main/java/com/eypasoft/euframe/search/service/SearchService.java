package com.eypasoft.euframe.search.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.SearchContentUseCase;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.forum.application.port.in.SearchForumUseCase;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.search.dto.SearchResponse;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

@Service
public class SearchService {
    private static final int OVERVIEW_SIZE = 8;

    private final SearchContentUseCase content;
    private final SearchForumUseCase forum;
    private final IdentityAccountDirectory accounts;

    public SearchService(SearchContentUseCase content, SearchForumUseCase forum, IdentityAccountDirectory accounts) {
        this.content = content;
        this.forum = forum;
        this.accounts = accounts;
    }

    public List<String> getSuggestions(String keyword, ContentRating viewerRating) {
        return content.suggestions(keyword, OVERVIEW_SIZE, viewerRating);
    }

    public SearchResponse searchOverview(String keyword, ContentRating viewerRating, ForumSearchViewer viewer) {
        SearchResponse response = new SearchResponse();
        var grouped = content.overview(keyword, OVERVIEW_SIZE, viewerRating);
        var videos = grouped.getOrDefault(ArticleType.VIDEO, PageResult.empty(0, OVERVIEW_SIZE));
        var musics = grouped.getOrDefault(ArticleType.MUSIC, PageResult.empty(0, OVERVIEW_SIZE));
        var galleries = grouped.getOrDefault(ArticleType.GALLERY, PageResult.empty(0, OVERVIEW_SIZE));
        var literatures = grouped.getOrDefault(ArticleType.LITERATURE, PageResult.empty(0, OVERVIEW_SIZE));
        var games = grouped.getOrDefault(ArticleType.GAME, PageResult.empty(0, OVERVIEW_SIZE));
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

        var topics = forum.search(keyword, 1, OVERVIEW_SIZE, viewer);
        response.setTopics(topics.content());
        response.setTopicCount(topics.totalElements());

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
        if (tag != null && !tag.isBlank()) {
            return toContentViews(content.byTag(tag, keyword, parseType(type), page, size, viewerRating));
        }
        if ("USER".equalsIgnoreCase(type)) {
            return toSearchUserViews(accounts.searchPublic(keyword, Math.max(0, page - 1),
                    Math.min(Math.max(1, size), 50)));
        }
        if ("TOPIC".equalsIgnoreCase(type) || "FORUM".equalsIgnoreCase(type)) {
            return forum.search(keyword, page, size, viewer);
        }
        return toContentViews(content.search(keyword, parseType(type), page, size, false, viewerRating));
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
