package com.eypasoft.euframe;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.Viewer;
import com.eypasoft.euframe.forum.application.port.in.ScoreTopicUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ForumParticipationIntegrationTest extends ApplicationHttpTestSupport {
    @Test
    void simultaneousBallotsAndRatingsKeepDetailRowsAndCountersConsistent(
            @Autowired ForumTopicUseCase topics, @Autowired ScoreTopicUseCase scores,
            @Autowired JdbcTemplate jdbc) throws Exception {
        long author = 827001L;
        var viewer = new Viewer(827002L, false, false);
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at)
                VALUES (?, 'poll-author','fixture','USER',1,now(),now()),
                       (?, 'poll-voter','fixture','USER',1,now(),now())
                """, author, viewer.id());
        long board = jdbc.queryForObject("INSERT INTO forum.board(slug,name) VALUES ('poll-test','Poll') RETURNING id", Long.class);
        long topic = jdbc.queryForObject("""
                INSERT INTO forum.topic(board_id, author_id, title, content_html, status, published_at)
                VALUES (?, ?, 'Poll', '<p>Poll</p>', 'PUBLISHED', now()) RETURNING id
                """, Long.class, board, author);
        long poll = jdbc.queryForObject("INSERT INTO forum.poll(topic_id,kind) VALUES (?,'MULTIPLE') RETURNING id", Long.class, topic);
        List<Long> options = jdbc.queryForList("""
                INSERT INTO forum.poll_option(poll_id,label,sort)
                VALUES (?, 'First', 0), (?, 'Second', 1) RETURNING id
                """, Long.class, poll, poll);

        Callable<Boolean> ballot = () -> {
            try {
                topics.votePoll(topic, viewer, options);
                return true;
            } catch (BusinessException duplicate) {
                assertThat(duplicate.getMessage()).isEqualTo("你已经投过票了");
                return false;
            }
        };
        assertThat(concurrently(ballot)).containsExactlyInAnyOrder(true, false);
        var voted = topics.getTopic(topic, viewer, null).poll();
        assertThat(voted.voterCount()).isEqualTo(1);
        assertThat(voted.options()).allSatisfy(option -> assertThat(option.voteCount()).isEqualTo(1));
        assertThat(voted.votedOptionIds()).hasSize(2);

        concurrently(() -> scores.rate(topic, viewer, 1));
        var detail = topics.getTopic(topic, viewer, null);
        assertThat(detail.myScore()).isEqualTo(2);
        assertThat(detail.scoreTotal()).isEqualTo(2);
    }

    private static <T> List<T> concurrently(Callable<T> action) throws Exception {
        var start = new CyclicBarrier(2);
        Callable<T> participant = () -> {
            start.await(10, TimeUnit.SECONDS);
            return action.call();
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(participant);
            var second = pool.submit(participant);
            return List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        }
    }
}
