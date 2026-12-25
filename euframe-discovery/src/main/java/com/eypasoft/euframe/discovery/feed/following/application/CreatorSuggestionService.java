package com.eypasoft.euframe.discovery.feed.following.application;

import com.eypasoft.euframe.content.api.RankContentCreatorsUseCase;
import com.eypasoft.euframe.content.api.query.ContentCreatorView;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingViewer;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.SuggestCreatorsUseCase;
import com.eypasoft.euframe.discovery.feed.following.application.query.SuggestedCreatorView;
import com.eypasoft.euframe.user.api.FollowDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 推荐关注：从创作者热度榜里挑，扣掉自己、已经关注的人和被封禁的账号。 */
@Service
public class CreatorSuggestionService implements SuggestCreatorsUseCase {
    static final int MAX_SIZE = 24;
    /** 从榜单前这么多人里挑：扣掉已关注的、自己和被封禁的之后，仍够填满一屏。 */
    static final int CANDIDATE_POOL = 60;

    private final FollowDirectory follows;
    private final RankContentCreatorsUseCase creators;
    private final IdentityAccountDirectory accounts;

    public CreatorSuggestionService(FollowDirectory follows,
                                    RankContentCreatorsUseCase creators,
                                    IdentityAccountDirectory accounts) {
        this.follows = follows;
        this.creators = creators;
        this.accounts = accounts;
    }

    @Override
    public List<SuggestedCreatorView> suggest(FollowingViewer viewer, int size) {
        int limit = Math.clamp(size, 1, MAX_SIZE);
        Set<Long> excluded = new HashSet<>(
                follows.followedAccountIds(viewer.userId(), FollowingTimelineService.MAX_FOLLOWED_AUTHORS));
        excluded.add(viewer.userId());
        List<ContentCreatorView> candidates = creators.topCreators(CANDIDATE_POOL, viewer.contentRating()).stream()
                .filter(creator -> !excluded.contains(creator.authorId()))
                .toList();
        if (candidates.isEmpty()) return List.of();

        Map<Long, IdentityAccountView> profiles = accounts.findByIds(
                candidates.stream().map(ContentCreatorView::authorId).toList());
        return candidates.stream()
                .filter(creator -> {
                    IdentityAccountView profile = profiles.get(creator.authorId());
                    return profile != null && profile.active();
                })
                .limit(limit)
                .map(creator -> view(creator, profiles.get(creator.authorId())))
                .toList();
    }

    private static SuggestedCreatorView view(ContentCreatorView creator, IdentityAccountView profile) {
        return new SuggestedCreatorView(
                Long.toString(creator.authorId()),
                profile.displayName(),
                profile.avatar() == null ? "" : profile.avatar(),
                profile.bio() == null ? "" : profile.bio(),
                profile.level() == null ? 1 : profile.level(),
                creator.works(),
                creator.likes());
    }
}
