package com.eypasoft.euframe.search.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.SearchContentUseCase;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.forum.application.port.in.SearchForumUseCase;
import com.eypasoft.euframe.search.dto.SearchResponse;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;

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

    public SearchResponse searchOverview(String keyword, ContentRating viewerRating) {
        SearchResponse response = new SearchResponse();
        var videos = content.search(keyword, ArticleType.VIDEO, 1, OVERVIEW_SIZE, true, viewerRating);
        var musics = content.search(keyword, ArticleType.MUSIC, 1, OVERVIEW_SIZE, true, viewerRating);
        var galleries = content.search(keyword, ArticleType.GALLERY, 1, OVERVIEW_SIZE, true, viewerRating);
        response.setVideos(toContentViews(videos).content());
        response.setVideoCount(videos.totalElements());
        response.setMusics(toContentViews(musics).content());
        response.setMusicCount(musics.totalElements());
        response.setGalleries(toContentViews(galleries).content());
        response.setGalleryCount(galleries.totalElements());

        var topics = forum.search(keyword, 1, OVERVIEW_SIZE);
        response.setTopics(topics.content());
        response.setTopicCount(topics.totalElements());

        PageResult<IdentityAccountView> matchedUsers = accounts.searchPublic(keyword, 0, OVERVIEW_SIZE);
        response.setUsers(toSearchUserViews(matchedUsers).content());
        response.setUserCount(matchedUsers.totalElements());
        return response;
    }

    public PageResult<?> searchByType(String keyword, String type, int page, int size, ContentRating viewerRating) {
        if ("USER".equalsIgnoreCase(type)) {
            return toSearchUserViews(accounts.searchPublic(keyword, Math.max(0, page - 1),
                    Math.min(Math.max(1, size), 50)));
        }
        if ("TOPIC".equalsIgnoreCase(type) || "FORUM".equalsIgnoreCase(type)) {
            return forum.search(keyword, page, size);
        }
        return toContentViews(content.search(keyword, parseType(type), page, size, false, viewerRating));
    }

    private ArticleType parseType(String value) {
        try {
            return ArticleType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException exception) {
            throw new BusinessException("不支持的搜索内容类型");
        }
    }

    private PageResult<SearchResponse.SearchUserView> toSearchUserViews(PageResult<IdentityAccountView> page) {
        return page.map(user -> new SearchResponse.SearchUserView(
                user.id(), user.nickname(), user.username(), user.avatar(), user.bio(), user.level()
        ));
    }

    private PageResult<SearchResponse.ContentItemView> toContentViews(
            PageResult<com.eypasoft.euframe.content.application.query.ContentSearchView.Item> page
    ) {
        Map<Long, IdentityAccountView> authors = accounts.findByIds(
                page.content().stream().map(item -> item.authorId()).distinct().toList()
        );
        return page.map(item -> {
            IdentityAccountView author = authors.get(item.authorId());
            String name = author == null ? null : author.nickname();
            if (name == null || name.isBlank()) name = author == null ? null : author.username();
            return new SearchResponse.ContentItemView(
                    item.id(), item.authorId(), name, author == null ? null : author.avatar(),
                    item.title(), item.summary(), item.coverUrl(), item.type(), item.rating(), item.tags(),
                    item.viewCount(), item.likeCount(), item.createdAt(), item.updatedAt()
            );
        });
    }
}
