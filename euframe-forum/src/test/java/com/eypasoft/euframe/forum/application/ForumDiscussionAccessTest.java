package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ForumDiscussionAccessTest {
    private final IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
    private final ForumModeratorAuthority authority = mock(ForumModeratorAuthority.class);
    private final ForumDiscussionAccess access = new ForumDiscussionAccess(accounts, authority);

    @Test
    void anonymousCannotReadHiddenPendingOrPrivateBoardDiscussions() {
        for (String status : new String[]{"HIDDEN", "PENDING", "REJECTED", "DRAFT", "DELETED"}) {
            assertThrows(BusinessException.class, () -> access.requireReadable(topic(status, "PUBLIC"), null));
        }
        assertThrows(BusinessException.class, () -> access.requireReadable(topic("PUBLISHED", "SIGNIN"), null));
        assertThrows(BusinessException.class, () -> access.requireReadable(topic("PUBLISHED", "VIP"), null));
    }

    @Test
    void replyToUnlockDoesNotPreventReadingAPublicDiscussion() {
        assertDoesNotThrow(() -> access.requireReadable(topic("PUBLISHED", "PUBLIC"), null));
    }

    @Test
    void activeOwnerAndBoardModeratorRetainTheirReviewAccess() {
        when(accounts.findById(7L)).thenReturn(Optional.of(account(7L)));
        assertDoesNotThrow(() -> access.requireReadable(topic("PENDING", "VIP"), 7L));
        when(accounts.findById(8L)).thenReturn(Optional.of(account(8L)));
        when(authority.canModerateBoard(3L, 8L, false)).thenReturn(true);
        assertDoesNotThrow(() -> access.requireReadable(topic("HIDDEN", "VIP"), 8L));
        assertThrows(BusinessException.class, () -> access.requireReadable(topic("DRAFT", "VIP"), 8L));
    }

    /** 读者是不是本版的治理方，决定他看不看得到封禁作者楼层的原文 */
    @Test
    void tellsWhetherTheReaderModeratesTheBoard() {
        assertEquals(false, access.requireReadable(topic("PUBLISHED", "PUBLIC"), null).moderator());
        when(accounts.findById(8L)).thenReturn(Optional.of(account(8L)));
        when(authority.canModerateBoard(3L, 8L, false)).thenReturn(true);
        assertEquals(true, access.requireReadable(topic("PUBLISHED", "PUBLIC"), 8L).moderator());
        when(accounts.findById(9L)).thenReturn(Optional.of(account(9L)));
        assertEquals(false, access.requireReadable(topic("PUBLISHED", "PUBLIC"), 9L).moderator());
    }

    private static IdentityAccountView account(long id) {
        return new IdentityAccountView(id, "user", "User", null, null, "USER", 1, 0L, 1);
    }

    private static TopicRecord topic(String status, String boardAccess) {
        return new TopicRecord(42L, 3L, "chat", "Chat", 7L, "DISCUSSION", null,
                "Title", "<p>Body</p>", "", status, "REPLY", false, "NONE", false,
                0, 0, 0, 0, 0, boardAccess, Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, java.util.List.of(), true);
    }
}
