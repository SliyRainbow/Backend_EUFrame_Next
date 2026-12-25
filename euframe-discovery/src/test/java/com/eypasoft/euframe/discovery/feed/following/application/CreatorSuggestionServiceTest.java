package com.eypasoft.euframe.discovery.feed.following.application;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.api.RankContentCreatorsUseCase;
import com.eypasoft.euframe.content.api.query.ContentCreatorView;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingViewer;
import com.eypasoft.euframe.discovery.feed.following.application.query.SuggestedCreatorView;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class CreatorSuggestionServiceTest {
    private static final long VIEWER = 1L;
    private static final FollowingViewer VIEWER_TEEN = new FollowingViewer(
            VIEWER, ContentRating.TEEN, ForumSearchViewer.ofAccount(VIEWER, "USER"));

    private final Map<Long, IdentityAccountView> accounts = new LinkedHashMap<>();

    @Test
    void skipsTheViewerTheirFollowsBannedAndVanishedAccountsInRankingOrder() {
        account(1, 1);   // 查看者自己
        account(20, 1);  // 已关注
        account(30, 0);  // 已封禁
        account(40, 1);
        account(50, 1);
        // 60 的账号已不存在
        var ranking = ranking(List.of(creator(40), creator(1), creator(20), creator(30), creator(60), creator(50)));
        var service = new CreatorSuggestionService((follower, limit) -> List.of(20L), ranking, directory());

        List<SuggestedCreatorView> suggestions = service.suggest(VIEWER_TEEN, 8);

        assertThat(suggestions).extracting(SuggestedCreatorView::id).containsExactly("40", "50");
        assertThat(ranking.lastRating).isEqualTo(ContentRating.TEEN);
        assertThat(ranking.lastLimit).isEqualTo(CreatorSuggestionService.CANDIDATE_POOL);
    }

    @Test
    void mapsProfileAndWorkStatisticsAndFillsBlanksForMissingProfileFields() {
        accounts.put(40L, new IdentityAccountView(40L, "painter", "画师", null, null, "USER", 1, 0L, null));
        var service = new CreatorSuggestionService((follower, limit) -> List.of(),
                ranking(List.of(new ContentCreatorView(40, 12, 3400, 210))), directory());

        SuggestedCreatorView view = service.suggest(VIEWER_TEEN, 8).getFirst();

        assertThat(view).isEqualTo(new SuggestedCreatorView("40", "画师", "", "", 1, 12, 210));
    }

    @Test
    void clampsTheRequestedSizeIntoItsBounds() {
        for (long id = 100; id < 140; id++) account(id, 1);
        List<ContentCreatorView> forty = java.util.stream.LongStream.range(100, 140).mapToObj(this::creator).toList();
        var service = new CreatorSuggestionService((follower, limit) -> List.of(), ranking(forty), directory());

        assertThat(service.suggest(VIEWER_TEEN, 0)).hasSize(1);
        assertThat(service.suggest(VIEWER_TEEN, 500)).hasSize(CreatorSuggestionService.MAX_SIZE);
    }

    private void account(long id, int status) {
        accounts.put(id, new IdentityAccountView(id, "user" + id, "用户" + id, "/a/" + id + ".png", "简介", "USER",
                status, 0L, 3));
    }

    private ContentCreatorView creator(long id) {
        return new ContentCreatorView(id, 1, 10, 1);
    }

    private static FakeRanking ranking(List<ContentCreatorView> creators) {
        return new FakeRanking(creators);
    }

    private IdentityAccountDirectory directory() {
        return new IdentityAccountDirectory() {
            @Override public Optional<IdentityAccountView> findById(Long userId) { return Optional.ofNullable(accounts.get(userId)); }
            @Override public Map<Long, IdentityAccountView> findByIds(Collection<Long> userIds) {
                Map<Long, IdentityAccountView> found = new LinkedHashMap<>();
                userIds.forEach(id -> { if (accounts.containsKey(id)) found.put(id, accounts.get(id)); });
                return found;
            }
            @Override public boolean exists(Long userId) { return accounts.containsKey(userId); }
            @Override public PageResult<IdentityAccountView> searchPublic(String keyword, int page, int size) {
                throw new UnsupportedOperationException();
            }
            @Override public long count() { return accounts.size(); }
        };
    }

    private static final class FakeRanking implements RankContentCreatorsUseCase {
        private final List<ContentCreatorView> creators;
        private int lastLimit;
        private ContentRating lastRating;

        private FakeRanking(List<ContentCreatorView> creators) {
            this.creators = creators;
        }

        @Override
        public List<ContentCreatorView> topCreators(int limit, ContentRating viewerRating) {
            lastLimit = limit;
            lastRating = viewerRating;
            return creators.stream().limit(limit).toList();
        }
    }
}
