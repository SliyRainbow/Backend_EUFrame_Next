package com.eypasoft.euframe;

import com.eypasoft.euframe.engagement.interaction.application.port.in.ArticleInteractionUseCase;
import com.eypasoft.euframe.message.notification.application.NotificationCategory;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** End-to-end verification of work like and article comment like notifications through the real composition root. */
class ArticleLikeNotificationIntegrationTest extends ApplicationHttpTestSupport {

    @Test
    void workAndCommentLikesDeliverNotificationsSuppressSelfLikesAndRespectMuteLikes(
            @Autowired AuthService auth,
            @Autowired JdbcTemplate jdbc,
            @Autowired ArticleInteractionUseCase interactions,
            @Autowired NotificationService notifications
    ) {
        long authorId = register(auth, "likeauthor");
        long commenterId = register(auth, "likecommenter");
        long likerId = register(auth, "likeliker");
        long mutedLikerId = register(auth, "likemutedliker");

        long articleId = jdbc.queryForObject("""
                INSERT INTO content.article(
                    author_id, article_type, status, visibility, title, body_html, content_rating, published_at
                )
                VALUES (?, 'LITERATURE', 'PUBLISHED', 'PUBLIC', 'Like Notification Work', '', 'GENERAL', CURRENT_TIMESTAMP)
                RETURNING id
                """, Long.class, authorId);
        jdbc.update("INSERT INTO content.literature_article(article_id) VALUES (?)", articleId);

        long commentId = jdbc.queryForObject("""
                INSERT INTO interaction.comment(article_id, user_id, content_text, content_html, status)
                VALUES (?, ?, '写得真好', '<p>写得真好</p>', 'VISIBLE')
                RETURNING id
                """, Long.class, articleId, commenterId);

        // Self-likes do not generate notifications.
        interactions.addArticleLike(articleId, authorId);
        interactions.addCommentLike(articleId, commentId, commenterId);
        assertThat(notifications.list(authorId, null, 20, NotificationCategory.LIKES).list()).isEmpty();
        assertThat(notifications.list(commenterId, null, 20, NotificationCategory.LIKES).list()).isEmpty();

        // Another user liking the work notifies the work author under LIKES.
        interactions.addArticleLike(articleId, likerId);
        var authorLikes = notifications.list(authorId, null, 20, NotificationCategory.LIKES);
        assertThat(authorLikes.list()).hasSize(1);
        assertThat(authorLikes.list().getFirst().type()).isEqualTo("ARTICLE_LIKE");
        assertThat(authorLikes.list().getFirst().actorId()).isEqualTo(Long.toString(likerId));
        assertThat(authorLikes.list().getFirst().targetType()).isEqualTo("ARTICLE");
        assertThat(authorLikes.list().getFirst().targetId()).isEqualTo(Long.toString(articleId));
        assertThat(authorLikes.list().getFirst().payload()).containsEntry("articleTitle", "Like Notification Work");
        assertThat(authorLikes.list().getFirst().payload()).containsEntry("articleType", "LITERATURE");
        assertThat(authorLikes.likesUnreadCount()).isEqualTo(1);

        // Unlike + re-like is deduplicated.
        interactions.removeArticleLike(articleId, likerId);
        interactions.addArticleLike(articleId, likerId);
        assertThat(notifications.list(authorId, null, 20, NotificationCategory.LIKES).list()).hasSize(1);

        // Another user liking the comment notifies the comment author under LIKES.
        interactions.addCommentLike(articleId, commentId, likerId);
        var commenterLikes = notifications.list(commenterId, null, 20, NotificationCategory.LIKES);
        assertThat(commenterLikes.list()).hasSize(1);
        assertThat(commenterLikes.list().getFirst().type()).isEqualTo("ARTICLE_COMMENT_LIKE");
        assertThat(commenterLikes.list().getFirst().actorId()).isEqualTo(Long.toString(likerId));
        assertThat(commenterLikes.list().getFirst().targetType()).isEqualTo("ARTICLE");
        assertThat(commenterLikes.list().getFirst().targetId()).isEqualTo(Long.toString(articleId));
        assertThat(commenterLikes.list().getFirst().payload()).containsEntry("commentId", Long.toString(commentId));
        assertThat(commenterLikes.list().getFirst().payload()).containsEntry("excerpt", "写得真好");
        assertThat(commenterLikes.likesUnreadCount()).isEqualTo(1);

        // Enabling muteLikes suppresses subsequent ARTICLE_LIKE and ARTICLE_COMMENT_LIKE notifications.
        notifications.updatePreferences(authorId, null, null, true, null);
        notifications.updatePreferences(commenterId, null, null, true, null);
        interactions.addArticleLike(articleId, mutedLikerId);
        interactions.addCommentLike(articleId, commentId, mutedLikerId);
        assertThat(notifications.list(authorId, null, 20, NotificationCategory.LIKES).list()).hasSize(1);
        assertThat(notifications.list(commenterId, null, 20, NotificationCategory.LIKES).list()).hasSize(1);
    }

    private static long register(AuthService auth, String username) {
        var registration = new RegisterRequest();
        registration.setUsername(username);
        registration.setEmail(username + "@example.test");
        registration.setPassword("Password1234");
        return auth.register(registration.toCommand()).id();
    }
}
