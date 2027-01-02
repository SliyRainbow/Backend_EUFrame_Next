package com.eypasoft.euframe.message.chat.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ConversationDTO;
import com.eypasoft.euframe.message.chat.application.command.SendPrivateMessage;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessageEventPort;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessagePersistencePort;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.message.chat.application.query.ConversationView;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MessageServiceTest {
    private static final long CURRENT_USER = 100L;
    private static final long PEER_TEXT = 201L;
    private static final long PEER_IMAGE = 202L;
    private static final long PEER_IMAGE_CAPTION = 203L;
    private static final long PEER_RECALLED_SELF = 204L;
    private static final long PEER_RECALLED_OTHER = 205L;

    @Test
    void listConversationsPopulatesLastMessageMetadataForTextImageAndRecalledMessages() {
        var persistence = mock(ChatMessagePersistencePort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var events = mock(ChatMessageEventPort.class);
        var service = new MessageService(persistence, accounts, events);

        Instant t1 = Instant.parse("2026-12-30T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-30T10:01:00Z");
        Instant t3 = Instant.parse("2026-12-30T10:02:00Z");
        Instant t4 = Instant.parse("2026-12-30T10:03:00Z");
        Instant t5 = Instant.parse("2026-12-30T10:04:00Z");

        var textMessage = new ChatMessageView(11L, PEER_TEXT, CURRENT_USER, "hello world", 1, 1, t1, null, null, null);
        var imageOnlyMessage = new ChatMessageView(12L, PEER_IMAGE, CURRENT_USER, "", 2, 1, t2, null, 9001L, null);
        var imageCaptionMessage = new ChatMessageView(13L, CURRENT_USER, PEER_IMAGE_CAPTION, "check this", 2, 1, t3, null, 9002L, null);
        var recalledBySelf = new ChatMessageView(14L, CURRENT_USER, PEER_RECALLED_SELF, "", 1, 1, t4, null, null, t4.plusSeconds(10));
        var recalledByPeer = new ChatMessageView(15L, PEER_RECALLED_OTHER, CURRENT_USER, "", 2, 1, t5, null, null, t5.plusSeconds(15));

        when(persistence.recentConversations(CURRENT_USER, new PageWindow(0, 20)))
                .thenReturn(List.of(textMessage, imageOnlyMessage, imageCaptionMessage, recalledBySelf, recalledByPeer));
        when(accounts.findByIds(Set.of(PEER_TEXT, PEER_IMAGE, PEER_IMAGE_CAPTION, PEER_RECALLED_SELF, PEER_RECALLED_OTHER)))
                .thenReturn(Map.of(
                        PEER_TEXT, account(PEER_TEXT, "Alice"),
                        PEER_IMAGE, account(PEER_IMAGE, "Bob"),
                        PEER_IMAGE_CAPTION, account(PEER_IMAGE_CAPTION, "Carol"),
                        PEER_RECALLED_SELF, account(PEER_RECALLED_SELF, "Dave"),
                        PEER_RECALLED_OTHER, account(PEER_RECALLED_OTHER, "Eve")
                ));
        when(persistence.unreadBySender(CURRENT_USER,
                Set.of(PEER_TEXT, PEER_IMAGE, PEER_IMAGE_CAPTION, PEER_RECALLED_SELF, PEER_RECALLED_OTHER)))
                .thenReturn(Map.of(PEER_TEXT, 2L, PEER_IMAGE, 1L));

        List<ConversationView> conversations = service.listConversations(CURRENT_USER, 0, 20);
        assertThat(conversations).hasSize(5);

        ConversationView textConv = conversations.get(0);
        assertThat(textConv.otherUserId()).isEqualTo(PEER_TEXT);
        assertThat(textConv.lastMessage()).isEqualTo("hello world");
        assertThat(textConv.lastMessageId()).isEqualTo(11L);
        assertThat(textConv.lastMessageType()).isEqualTo(1);
        assertThat(textConv.lastMessageRecalled()).isFalse();
        assertThat(textConv.lastMessageSenderId()).isEqualTo(PEER_TEXT);
        assertThat(textConv.unreadCount()).isEqualTo(2);

        ConversationView imageConv = conversations.get(1);
        assertThat(imageConv.otherUserId()).isEqualTo(PEER_IMAGE);
        assertThat(imageConv.lastMessage()).isEqualTo("[图片]");
        assertThat(imageConv.lastMessageId()).isEqualTo(12L);
        assertThat(imageConv.lastMessageType()).isEqualTo(2);
        assertThat(imageConv.lastMessageRecalled()).isFalse();
        assertThat(imageConv.lastMessageSenderId()).isEqualTo(PEER_IMAGE);
        assertThat(imageConv.unreadCount()).isEqualTo(1);

        ConversationView imageCaptionConv = conversations.get(2);
        assertThat(imageCaptionConv.otherUserId()).isEqualTo(PEER_IMAGE_CAPTION);
        assertThat(imageCaptionConv.lastMessage()).isEqualTo("[图片] check this");
        assertThat(imageCaptionConv.lastMessageId()).isEqualTo(13L);
        assertThat(imageCaptionConv.lastMessageType()).isEqualTo(2);
        assertThat(imageCaptionConv.lastMessageRecalled()).isFalse();
        assertThat(imageCaptionConv.lastMessageSenderId()).isEqualTo(CURRENT_USER);
        assertThat(imageCaptionConv.unreadCount()).isZero();

        ConversationView recalledSelfConv = conversations.get(3);
        assertThat(recalledSelfConv.otherUserId()).isEqualTo(PEER_RECALLED_SELF);
        assertThat(recalledSelfConv.lastMessage()).isEqualTo("你撤回了一条消息");
        assertThat(recalledSelfConv.lastMessageId()).isEqualTo(14L);
        assertThat(recalledSelfConv.lastMessageType()).isEqualTo(1);
        assertThat(recalledSelfConv.lastMessageRecalled()).isTrue();
        assertThat(recalledSelfConv.lastMessageSenderId()).isEqualTo(CURRENT_USER);

        ConversationView recalledPeerConv = conversations.get(4);
        assertThat(recalledPeerConv.otherUserId()).isEqualTo(PEER_RECALLED_OTHER);
        assertThat(recalledPeerConv.lastMessage()).isEqualTo("对方撤回了一条消息");
        assertThat(recalledPeerConv.lastMessageId()).isEqualTo(15L);
        assertThat(recalledPeerConv.lastMessageType()).isEqualTo(2);
        assertThat(recalledPeerConv.lastMessageRecalled()).isTrue();
        assertThat(recalledPeerConv.lastMessageSenderId()).isEqualTo(PEER_RECALLED_OTHER);

        ConversationDTO dto = ConversationDTO.from(recalledPeerConv);
        assertThat(dto.getLastMessage()).isEqualTo("对方撤回了一条消息");
        assertThat(dto.getLastMessageId()).isEqualTo(15L);
        assertThat(dto.getLastMessageType()).isEqualTo(2);
        assertThat(dto.getLastMessageRecalled()).isTrue();
        assertThat(dto.getLastMessageSenderId()).isEqualTo(PEER_RECALLED_OTHER);
    }

    @Test
    void toConversationViewHandlesMissingLatestMessageNullSafely() {
        ConversationView view = MessageService.toConversationView(PEER_TEXT, "Alice", "/a.png", null, CURRENT_USER, 0);

        assertThat(view.otherUserId()).isEqualTo(PEER_TEXT);
        assertThat(view.otherUserName()).isEqualTo("Alice");
        assertThat(view.lastMessage()).isNull();
        assertThat(view.time()).isNull();
        assertThat(view.lastMessageId()).isNull();
        assertThat(view.lastMessageType()).isNull();
        assertThat(view.lastMessageRecalled()).isNull();
        assertThat(view.lastMessageSenderId()).isNull();
        assertThat(view.unreadCount()).isZero();
    }

    @Test
    void rejectsAllDirectMessageOperationsWhenMessagesModuleIsDisabled() {
        var persistence = mock(ChatMessagePersistencePort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var events = mock(ChatMessageEventPort.class);
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, true, true, true, true, true, true, true, true, false));
        var service = new MessageService(persistence, accounts, events, null, settings, Optional.empty(), Optional.empty());

        assertModuleDisabled(() -> service.sendPrivateMessage(CURRENT_USER, new SendPrivateMessage(PEER_TEXT, "hello", "cid-1")));
        assertModuleDisabled(() -> service.markMessageAsRead(CURRENT_USER, 11L));
        assertModuleDisabled(() -> service.markConversationAsRead(CURRENT_USER, PEER_TEXT, 11L));
        assertModuleDisabled(() -> service.recallMessage(CURRENT_USER, 11L));
        assertModuleDisabled(() -> service.hideConversation(CURRENT_USER, PEER_TEXT));
        assertModuleDisabled(() -> service.listConversations(CURRENT_USER, 0, 20));
        assertModuleDisabled(() -> service.countUnreadTotal(CURRENT_USER));
        assertModuleDisabled(() -> service.historyWithUser(CURRENT_USER, PEER_TEXT, 0, 20, null));

        verifyNoInteractions(persistence, accounts, events);
    }

    @Test
    void listConversationsForwardsKeywordPeerMatchesAndUnreadOnlyFilter() {
        var persistence = mock(ChatMessagePersistencePort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var events = mock(ChatMessageEventPort.class);
        var service = new MessageService(persistence, accounts, events);

        Instant t1 = Instant.parse("2026-12-30T10:00:00Z");
        var matchedMessage = new ChatMessageView(21L, PEER_TEXT, CURRENT_USER, "order #100%", 1, 1, t1, null, null, null);
        when(accounts.searchPublic("Alice", 0, 100)).thenReturn(
                com.eypasoft.euframe.common.model.PageResult.of(List.of(account(PEER_TEXT, "Alice")), new PageWindow(0, 100), 1));
        when(persistence.recentConversations(CURRENT_USER, "Alice", List.of(PEER_TEXT), true, new PageWindow(0, 20)))
                .thenReturn(List.of(matchedMessage));
        when(accounts.findByIds(Set.of(PEER_TEXT))).thenReturn(Map.of(PEER_TEXT, account(PEER_TEXT, "Alice")));
        when(persistence.unreadBySender(CURRENT_USER, Set.of(PEER_TEXT))).thenReturn(Map.of(PEER_TEXT, 1L));

        List<ConversationView> filtered = service.listConversations(CURRENT_USER, 0, 20, "  Alice  ", true);

        assertThat(filtered).singleElement().satisfies(view -> {
            assertThat(view.otherUserId()).isEqualTo(PEER_TEXT);
            assertThat(view.otherUserName()).isEqualTo("Alice");
            assertThat(view.unreadCount()).isEqualTo(1);
        });
    }

    @Test
    void listConversationsRejectsKeywordLongerThan64CharactersAndNormalizesBlankKeyword() {
        var persistence = mock(ChatMessagePersistencePort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var events = mock(ChatMessageEventPort.class);
        var service = new MessageService(persistence, accounts, events);

        assertThatThrownBy(() -> service.listConversations(CURRENT_USER, 0, 20, "k".repeat(65), false))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getStatus()).isEqualTo(400));

        when(persistence.recentConversations(CURRENT_USER, null, List.of(), true, new PageWindow(0, 20)))
                .thenReturn(List.of());
        assertThat(service.listConversations(CURRENT_USER, 0, 20, "   ", true)).isEmpty();
        verifyNoInteractions(accounts);
    }

    private static void assertModuleDisabled(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action)
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getReason()).isEqualTo(FailureReason.MODULE_DISABLED);
                    assertThat(business.getStatus()).isEqualTo(403);
                });
    }

    private static IdentityAccountView account(long id, String displayName) {
        return new IdentityAccountView(id, displayName.toLowerCase(), displayName, "/" + id + ".png", "", "USER", 1, 0L, 1);
    }
}
