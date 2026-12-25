package com.eypasoft.euframe;

import com.eypasoft.euframe.admin.dto.AdminForumDTO;
import com.eypasoft.euframe.admin.service.AdminForumService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.ForumImageCatalog.Scope;
import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForumParticipationIntegrationTest extends ApplicationHttpTestSupport {
    @Test
    void revisionReusesTopicImagesAndOnlyAddsReadyPublicImagesFromTheOperator(
            @Autowired AdminForumService admin, @Autowired JdbcTemplate jdbc) {
        long author = 827011L;
        long operator = 827012L;
        jdbc.update("""
                INSERT INTO identity.user_account (id, username, password, role, status, created_at, updated_at)
                VALUES (?, 'image-author','fixture','USER',1,now(),now()),
                       (?, 'image-editor','fixture','EDITOR',1,now(),now())
                """, author, operator);
        long board = jdbc.queryForObject("INSERT INTO forum.board(slug,name) VALUES ('image-test','Images') RETURNING id", Long.class);
        jdbc.update("""
                INSERT INTO content.media_asset(id,owner_id,storage_location_code,bucket_name,storage_key,
                        original_filename,media_kind,mime_type,byte_size,status,publicly_readable)
                VALUES (827021,?,'local','','forum/original','original.jpg','IMAGE','image/jpeg',1024,'READY',true),
                       (827022,?,'local','','forum/other','other.jpg','IMAGE','image/jpeg',1024,'READY',true),
                       (827023,?,'local','','forum/pick','pick.jpg','IMAGE','image/jpeg',1024,'READY',true),
                       (827024,?,'local','','forum/private','private.jpg','IMAGE','image/jpeg',1024,'READY',false),
                       (827025,?,'local','','forum/failed','failed.jpg','IMAGE','image/jpeg',1024,'FAILED',true)
                """, author, author, operator, operator, operator);
        long topic = jdbc.queryForObject("""
                INSERT INTO forum.topic(board_id,author_id,title,content_html,cover_image,status,published_at)
                VALUES (?,?,'Illustrations','<p>Intro</p>','/api/v1/media/827021/content','PUBLISHED',now()) RETURNING id
                """, Long.class, board, author);

        assertThat(admin.topicMedia(topic, operator, Scope.TOPIC, null, null, 10).items())
                .extracting(MediaAssetCatalogView.Summary::id).containsExactly("827021");
        assertThat(admin.topicMedia(topic, operator, Scope.SELF, null, null, 10).items())
                .extracting(MediaAssetCatalogView.Summary::id).containsExactly("827023");
        var request = new AdminForumDTO.TopicRevisionRequest();
        request.setTitle("Illustrations");
        request.setNote("Update illustrations");
        request.setContent("<p>Intro<img src='/api/v1/media/827021/content'></p>");
        request.setCoverImage("/api/v1/media/827023/content");
        admin.revise(topic, request, operator);
        assertThat(admin.topicMedia(topic, operator, Scope.TOPIC, null, null, 10).items())
                .extracting(MediaAssetCatalogView.Summary::id).containsExactlyInAnyOrder("827021", "827023");

        for (long invalidId : List.of(827022L, 827024L, 827025L, 827026L)) {
            request.setContent("<p>Intro</p><div data-hide='signin'><img src='/api/v1/media/" + invalidId + "/content'></div>");
            assertThatThrownBy(() -> admin.revise(topic, request, operator)).isInstanceOf(BusinessException.class);
        }
        assertThat(jdbc.queryForObject("SELECT content_html FROM forum.topic WHERE id = ?", String.class, topic))
                .contains("/api/v1/media/827021/content");
        request.setCoverImage("");
        request.setContent("<p>Intro<img src='https://example.org/picture.jpg'></p>");
        admin.revise(topic, request, operator);
        assertThat(admin.topicMedia(topic, operator, Scope.TOPIC, null, null, 10).items()).isEmpty();
    }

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
