package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.UserBlockDirectory;
import com.eypasoft.euframe.user.identity.application.port.out.FollowPersistencePort;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FollowRelationServiceTest {
    private static final long ME = 1L;
    private static final long CREATOR = 2L;
    private static final long NOBODY = 404L;

    private final InMemoryFollows follows = new InMemoryFollows(Set.of(ME, CREATOR));
    private final List<Long> changed = new ArrayList<>();
    private final FollowRelationService service = new FollowRelationService(follows, changed::add);

    @Test
    void followAndUnfollowStateTheIntentSoRepeatingThemChangesNothing() {
        service.follow(ME, CREATOR);
        service.follow(ME, CREATOR);
        assertThat(follows.pairs).containsExactly(List.of(ME, CREATOR));

        service.unfollow(ME, CREATOR);
        service.unfollow(ME, CREATOR);
        assertThat(follows.pairs).isEmpty();
    }

    @Test
    void theRecommendationHearsAboutFollowsAndAboutUnfollowsThatRemovedSomething() {
        service.follow(ME, CREATOR);
        service.unfollow(ME, CREATOR);
        service.unfollow(ME, CREATOR);

        assertThat(changed).containsExactly(ME, ME);
    }

    @Test
    void rejectsFollowingOneselfAndAccountsThatDoNotExist() {
        assertThatThrownBy(() -> service.follow(ME, ME)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.follow(ME, NOBODY))
                .isInstanceOfSatisfying(BusinessException.class, failure -> assertThat(failure.getStatus()).isEqualTo(404));
        assertThat(follows.pairs).isEmpty();
        assertThat(changed).isEmpty();
    }

    @Test
    void rejectsFollowWith403WhenBlockedInEitherDirectionAndAllowsExemptStaff() {
        UserBlockDirectory userBlocks = mock(UserBlockDirectory.class);
        FollowRelationService blockAware = new FollowRelationService(follows, changed::add, userBlocks);
        when(userBlocks.isBlockedBetween(ME, CREATOR)).thenReturn(true);
        when(userBlocks.isBlockedBetween(CREATOR, ME)).thenReturn(true);

        assertThatThrownBy(() -> blockAware.follow(ME, CREATOR))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(403);
                    assertThat(ex.getMessageKey()).isEqualTo("user.follow_blocked");
                });
        assertThatThrownBy(() -> blockAware.follow(CREATOR, ME))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(403));
        assertThat(follows.pairs).isEmpty();
        assertThat(changed).isEmpty();

        // Staff exemption: isBlockedBetween returns false for ADMIN/EDITOR actors
        when(userBlocks.isBlockedBetween(ME, CREATOR)).thenReturn(false);
        blockAware.follow(ME, CREATOR);
        assertThat(follows.pairs).containsExactly(List.of(ME, CREATOR));
    }

    /** 与 JdbcFollowStorageAdapter 同语义：目标不存在时不建关系，写操作幂等。 */
    private static final class InMemoryFollows implements FollowPersistencePort {
        private final Set<Long> accounts;
        final Set<List<Long>> pairs = new HashSet<>();

        InMemoryFollows(Set<Long> accounts) {
            this.accounts = accounts;
        }

        @Override
        public List<Long> findFollowedActiveAccountIds(long followerId, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean follow(long followerId, long followingId) {
            if (!accounts.contains(followingId)) return false;
            pairs.add(List.of(followerId, followingId));
            return true;
        }

        @Override
        public boolean unfollow(long followerId, long followingId) {
            return pairs.remove(List.of(followerId, followingId));
        }
    }
}
