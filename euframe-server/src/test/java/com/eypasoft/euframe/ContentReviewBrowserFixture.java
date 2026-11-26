package com.eypasoft.euframe;

import com.eypasoft.euframe.system.service.SysConfigService;
import com.eypasoft.euframe.user.identity.application.AuthService;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

/** 仅为隔离浏览器验收创建合成作品、账号与评论。 */
final class ContentReviewBrowserFixture {
    ContentReviewBrowserFixture(AuthService auth, SysConfigService settings, JdbcTemplate jdbc) {
        settings.saveConfig("content_policy", null, Map.of("allowComments", true, "commentRequireReview", false), null);
        for (String device : List.of("desktop", "mobile")) {
            RegisterRequest request = new RegisterRequest();
            request.setUsername("review_reader_" + device);
            request.setEmail("review_reader_" + device + "@example.test");
            request.setPassword("FixturePassword1234");
            auth.register(request.toCommand());
            long base = device.equals("desktop") ? 986000 : 987000;
            for (int index = 1; index <= 3; index++) {
                long article = base + index;
                jdbc.update("""
                        INSERT INTO content.article(id,author_id,article_type,status,visibility,title,body_html,content_rating,published_at)
                        VALUES(?,975001,'LITERATURE','PUBLISHED',?,'Review regression work',?, ?,now())
                        """, article, index == 2 ? "MEMBERS_ONLY" : "PUBLIC",
                        "<p>Public introduction</p><div data-hide=\"reply\"><p>Unlocked regression passage</p></div>",
                        index == 3 ? "ADULT" : "GENERAL");
                jdbc.update("INSERT INTO content.literature_article(article_id) VALUES(?)", article);
                jdbc.update("INSERT INTO content.literature_chapter(article_id,position,title,body_html,published_at)"
                        + " VALUES(?,0,'Regression chapter','<p>Readable chapter text</p>',now())", article);
            }
            jdbc.update("""
                    INSERT INTO interaction.comment(id,article_id,user_id,content_text,content_html,status)
                    VALUES(?,?,975001,'Existing root','<p>Existing root</p>','VISIBLE')
                    """, base + 101, base + 1);
            for (int index = 1; index <= 25; index++) {
                jdbc.update("""
                        INSERT INTO interaction.comment(article_id,user_id,parent_id,content_text,content_html,status)
                        VALUES(?,975001,?,?,?,'VISIBLE')
                        """, base + 1, base + 101, "Existing reply " + index, "<p>Existing reply " + index + "</p>");
            }
            jdbc.update("INSERT INTO content.article_stat(article_id,comment_count) VALUES(?,26)", base + 1);
        }
    }
}
