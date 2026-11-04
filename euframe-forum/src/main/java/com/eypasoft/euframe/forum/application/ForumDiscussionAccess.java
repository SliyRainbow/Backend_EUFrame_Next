package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.stereotype.Component;

/** Discussion visibility is independent of the topic body's reply-to-unlock gate. */
@Component
public class ForumDiscussionAccess {
    /** 读得了这个讨论区的人；moderator 决定他看不看得到封禁作者被屏蔽的楼层原文 */
    public record Reader(boolean moderator) { }

    private final IdentityAccountDirectory accounts;
    private final ForumModeratorAuthority authority;

    public ForumDiscussionAccess(IdentityAccountDirectory accounts, ForumModeratorAuthority authority) {
        this.accounts = accounts;
        this.authority = authority;
    }

    public Reader requireReadable(TopicRecord topic, Long viewerId) {
        var account = viewerId == null ? null : accounts.findById(viewerId).filter(value -> value.active()).orElse(null);
        boolean present = account != null;
        boolean owner = present && viewerId == topic.authorId();
        boolean moderator = present && authority.canModerateBoard(topic.boardId(), viewerId,
                "ADMIN".equals(account.role()) || "EDITOR".equals(account.role()));
        boolean statusVisible = switch (topic.status()) {
            case "PUBLISHED" -> true;
            case "PENDING", "REJECTED" -> owner || moderator;
            case "HIDDEN" -> moderator;
            case "DRAFT" -> owner;
            default -> false;
        };
        boolean boardVisible = owner || moderator || switch (topic.boardViewAccess() == null ? "PUBLIC" : topic.boardViewAccess()) {
            case "SIGNIN" -> present;
            case "VIP" -> present && "VIP".equals(account.role());
            default -> true;
        };
        if (!statusVisible || !boardVisible) throw new BusinessException(404, "帖子不存在");
        return new Reader(moderator);
    }
}
