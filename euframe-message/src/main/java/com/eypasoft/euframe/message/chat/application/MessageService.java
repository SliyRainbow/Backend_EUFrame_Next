package com.eypasoft.euframe.message.chat.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.HtmlEscapeUtil;
import com.eypasoft.euframe.common.utils.SensitiveWordMatcher;
import com.eypasoft.euframe.message.chat.application.command.SendPrivateMessage;
import com.eypasoft.euframe.message.chat.application.port.in.ChatMessageUseCase;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessageEventPort;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessageMediaPort;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessagePersistencePort;
import com.eypasoft.euframe.message.chat.application.port.out.PrivateMessagePolicyPort;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.message.chat.application.query.ConversationView;
import com.eypasoft.euframe.moderation.application.port.in.SpeechGuard;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class MessageService implements ChatMessageUseCase {
    private static final int DEFAULT_HISTORY_PAGE_SIZE = 30;
    private static final int MAX_HISTORY_PAGE_SIZE = 100;
    private static final int MAX_MESSAGE_LENGTH = 2000;
    private static final int MAX_CONVERSATION_KEYWORD_LENGTH = 64;
    private static final int MAX_MATCHING_PEER_IDS = 100;
    private static final int MESSAGE_TYPE_TEXT = 1;
    private static final int MESSAGE_TYPE_IMAGE = 2;
    private static final Duration RECALL_WINDOW = Duration.ofSeconds(120);
    private static final Pattern CLIENT_ID = Pattern.compile("[A-Za-z0-9:_-]{1,64}");

    private final ChatMessagePersistencePort messages;
    private final IdentityAccountDirectory accounts;
    private final ChatMessageEventPort events;
    private final UserSanctionQuery sanctions;
    private final RuntimeSettingsProvider runtimeSettings;
    private final PrivateMessagePolicyPort messagePolicy;
    private final ChatMessageMediaPort messageMedia;
    private final Clock clock;

    public MessageService(ChatMessagePersistencePort messages, IdentityAccountDirectory accounts, ChatMessageEventPort events) {
        this(messages, accounts, events, null, RuntimeSettingsProvider.DEFAULTS,
                PrivateMessagePolicyPort.ALLOW_ALL, ChatMessageMediaPort.ALLOW_ALL, Clock.systemUTC());
    }

    public MessageService(ChatMessagePersistencePort messages,
                          IdentityAccountDirectory accounts,
                          ChatMessageEventPort events,
                          ChatMessageMediaPort messageMedia,
                          Clock clock) {
        this(messages, accounts, events, null, RuntimeSettingsProvider.DEFAULTS,
                PrivateMessagePolicyPort.ALLOW_ALL, messageMedia, clock);
    }

    @Autowired
    public MessageService(ChatMessagePersistencePort messages,
                          IdentityAccountDirectory accounts,
                          ChatMessageEventPort events,
                          UserSanctionQuery sanctions,
                          RuntimeSettingsProvider runtimeSettings,
                          Optional<PrivateMessagePolicyPort> messagePolicy,
                          Optional<ChatMessageMediaPort> messageMedia) {
        this(messages, accounts, events, sanctions, runtimeSettings,
                messagePolicy == null ? PrivateMessagePolicyPort.ALLOW_ALL
                        : messagePolicy.orElse(PrivateMessagePolicyPort.ALLOW_ALL),
                messageMedia == null ? ChatMessageMediaPort.ALLOW_ALL
                        : messageMedia.orElse(ChatMessageMediaPort.ALLOW_ALL),
                Clock.systemUTC());
    }

    private MessageService(ChatMessagePersistencePort messages,
                           IdentityAccountDirectory accounts,
                           ChatMessageEventPort events,
                           UserSanctionQuery sanctions,
                           RuntimeSettingsProvider runtimeSettings,
                           PrivateMessagePolicyPort messagePolicy,
                           ChatMessageMediaPort messageMedia,
                           Clock clock) {
        this.messages = messages;
        this.accounts = accounts;
        this.events = events;
        this.sanctions = sanctions;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.messagePolicy = messagePolicy == null ? PrivateMessagePolicyPort.ALLOW_ALL : messagePolicy;
        this.messageMedia = messageMedia == null ? ChatMessageMediaPort.ALLOW_ALL : messageMedia;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ConversationView> listConversations(Long currentUserId, int page, int size) {
        return listConversations(currentUserId, page, size, null, false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ConversationView> listConversations(Long currentUserId, int page, int size,
                                                    String keyword, boolean unreadOnly) {
        requireMessagesEnabled();
        AuthenticatedPrincipals.requireActorId(currentUserId, "api.authentication_required", "请先登录");
        String normalizedKeyword = normalizeConversationKeyword(keyword);
        PageWindow window = new PageWindow(Math.max(0, page), Math.clamp(size, 1, 100));
        List<ChatMessageView> latest;
        if (normalizedKeyword == null && !unreadOnly) {
            latest = messages.recentConversations(currentUserId, window);
        } else {
            List<Long> matchingPeerIds = List.of();
            if (normalizedKeyword != null) {
                PageResult<IdentityAccountView> matched = accounts.searchPublic(
                        normalizedKeyword, 0, MAX_MATCHING_PEER_IDS);
                if (matched != null && matched.content() != null && !matched.content().isEmpty()) {
                    matchingPeerIds = matched.content().stream()
                            .map(IdentityAccountView::id)
                            .filter(Objects::nonNull)
                            .distinct()
                            .toList();
                }
            }
            latest = messages.recentConversations(currentUserId, normalizedKeyword, matchingPeerIds, unreadOnly, window);
        }
        if (latest.isEmpty()) return List.of();
        Set<Long> otherIds = new LinkedHashSet<>();
        for (ChatMessageView message : latest) {
            if (message == null) continue;
            otherIds.add(otherId(message, currentUserId));
        }
        if (otherIds.isEmpty()) return List.of();
        var users = accounts.findByIds(otherIds);
        var unreadCounts = messages.unreadBySender(currentUserId, otherIds);
        List<ConversationView> result = new ArrayList<>(latest.size());
        for (ChatMessageView message : latest) {
            if (message == null) continue;
            Long otherId = otherId(message, currentUserId);
            var other = users.get(otherId);
            result.add(toConversationView(
                    otherId,
                    other == null ? "用户 " + otherId : other.displayName(),
                    other == null ? "" : other.avatar(),
                    message,
                    currentUserId,
                    unreadCounts.getOrDefault(otherId, 0L).intValue()
            ));
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public long countUnreadTotal(Long currentUserId) {
        requireMessagesEnabled();
        AuthenticatedPrincipals.requireActorId(currentUserId, "api.authentication_required", "请先登录");
        return messages.unreadTotal(currentUserId);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ChatMessageView> historyWithUser(Long currentUserId, Long otherUserId, int page, int size, Long beforeId) {
        requireMessagesEnabled();
        AuthenticatedPrincipals.requireActorId(currentUserId, "api.authentication_required", "请先登录");
        requireTarget(otherUserId);
        return messages.history(currentUserId, otherUserId, beforeId,
                new PageWindow(Math.max(0, page), size <= 0 ? DEFAULT_HISTORY_PAGE_SIZE : Math.min(size, MAX_HISTORY_PAGE_SIZE)));
    }

    @Override
    @Transactional
    public Optional<ChatMessageView> sendPrivateMessage(Long senderId, SendPrivateMessage command) {
        requireMessagesEnabled();
        AuthenticatedPrincipals.requireActorId(senderId, "api.authentication_required", "请先登录");
        SpeechGuard.requireCanSpeak(sanctions, senderId);
        if (command == null) throw new BusinessException(400, "api.invalid_request", "缺少私信内容");
        requireTarget(command.receiverId());
        Long mediaAssetId = command.mediaAssetId();
        if (mediaAssetId != null && mediaAssetId <= 0) {
            throw new BusinessException(400, "message.media_invalid", "图片附件参数无效");
        }
        String content = command.content() == null ? "" : command.content().trim();
        if (mediaAssetId == null && content.isEmpty()) {
            throw new BusinessException(400, "消息内容长度必须为 1 到 2000 个字符");
        }
        if (content.length() > MAX_MESSAGE_LENGTH) {
            throw new BusinessException(400, "消息内容长度必须为 1 到 2000 个字符");
        }
        if (command.clientId() != null && !CLIENT_ID.matcher(command.clientId()).matches()) {
            throw new BusinessException(400, "api.invalid_request", "clientId 格式不合法");
        }
        if (senderId.equals(command.receiverId())) throw new BusinessException(400, "不能向自己发送私信");
        if (!content.isEmpty()) {
            SensitiveWordMatcher.of(runtimeSettings).requireClean(content, "私信内容");
        }
        if (!accounts.isActive(command.receiverId())) throw new BusinessException(404, "接收用户不存在");
        messagePolicy.checkAllowed(senderId, command.receiverId());
        if (mediaAssetId != null) {
            messageMedia.requireUsablePrivateImage(senderId, mediaAssetId);
        }
        // The shared conversation lock precedes ID allocation and is also acquired by read transitions.
        messages.lockConversation(senderId, command.receiverId());
        String encoded = content.isEmpty() ? "" : HtmlEscapeUtil.escape(content);
        String clientId = command.clientId();
        if (clientId != null) {
            var existing = messages.findByClientId(senderId, command.receiverId(), clientId);
            if (existing.isPresent()) {
                if (!encoded.equals(existing.get().content())
                        || !Objects.equals(mediaAssetId, existing.get().mediaAssetId())) {
                    throw new BusinessException(409, "消息标识已用于其他内容");
                }
                return existing;
            }
        }
        int type = mediaAssetId != null ? MESSAGE_TYPE_IMAGE : MESSAGE_TYPE_TEXT;
        ChatMessageView saved = messages.append(senderId, command.receiverId(), encoded, clientId, type, mediaAssetId);
        events.created(saved, senderId, clientId);
        return Optional.empty();
    }

    @Override
    @Transactional
    public void markMessageAsRead(Long currentUserId, Long messageId) {
        requireMessagesEnabled();
        AuthenticatedPrincipals.requireActorId(currentUserId, "api.authentication_required", "请先登录");
        if (messageId == null || messageId <= 0) return;
        int updated = messages.markRead(messageId, currentUserId);
        if (updated == 0) return;
        messages.find(messageId).ifPresent(message -> events.read(message.senderId(), message.id()));
    }

    @Override
    @Transactional
    public int markConversationAsRead(Long currentUserId, Long otherUserId, long throughId) {
        requireMessagesEnabled();
        AuthenticatedPrincipals.requireActorId(currentUserId, "api.authentication_required", "请先登录");
        requireTarget(otherUserId);
        messages.lockConversation(currentUserId, otherUserId);
        var result = messages.markConversationRead(otherUserId, currentUserId, throughId);
        if (result.affected() > 0) events.conversationRead(otherUserId, currentUserId, result.readThroughId());
        return result.affected();
    }

    @Override
    @Transactional
    public ChatMessageView recallMessage(Long currentUserId, Long messageId) {
        requireMessagesEnabled();
        AuthenticatedPrincipals.requireActorId(currentUserId, "api.authentication_required", "请先登录");
        if (messageId == null || messageId <= 0) {
            throw new BusinessException(400, "api.invalid_request", "消息 ID 无效");
        }
        ChatMessageView initial = messages.find(messageId)
                .orElseThrow(() -> new BusinessException(404, "message.not_found", "消息不存在"));
        if (!currentUserId.equals(initial.senderId())) {
            throw new BusinessException(403, "message.recall_forbidden", "只能撤回自己发送的消息");
        }
        messages.lockConversation(initial.senderId(), initial.receiverId());
        ChatMessageView current = messages.find(messageId)
                .orElseThrow(() -> new BusinessException(404, "message.not_found", "消息不存在"));
        if (current.recalledAt() != null) {
            return current;
        }
        Instant now = clock.instant();
        if (current.createdAt() == null || Duration.between(current.createdAt(), now).compareTo(RECALL_WINDOW) > 0) {
            throw new BusinessException(400, "message.recall_expired", "发送超过 2 分钟的消息无法撤回");
        }
        ChatMessageView recalled = messages.recall(messageId, now);
        events.recalled(recalled);
        return recalled;
    }

    @Override
    @Transactional
    public void hideConversation(Long currentUserId, Long otherUserId) {
        requireMessagesEnabled();
        AuthenticatedPrincipals.requireActorId(currentUserId, "api.authentication_required", "请先登录");
        requireTarget(otherUserId);
        if (currentUserId.equals(otherUserId)) {
            throw new BusinessException(400, "api.invalid_request", "不能隐藏与自己的会话");
        }
        messages.lockConversation(currentUserId, otherUserId);
        messages.hideConversation(currentUserId, otherUserId, clock.instant());
    }

    static ConversationView toConversationView(Long otherId,
                                               String otherUserName,
                                               String otherUserAvatar,
                                               ChatMessageView latestMessage,
                                               Long currentUserId,
                                               int unreadCount) {
        if (latestMessage == null) {
            return new ConversationView(otherId, otherUserName, otherUserAvatar,
                    null, null, unreadCount, null, null, null, null);
        }
        return new ConversationView(
                otherId,
                otherUserName,
                otherUserAvatar,
                formatConversationPreview(latestMessage, currentUserId),
                latestMessage.createdAt(),
                unreadCount,
                latestMessage.id(),
                resolveLastMessageType(latestMessage),
                latestMessage.recalledAt() != null,
                latestMessage.senderId()
        );
    }

    private static Integer resolveLastMessageType(ChatMessageView message) {
        if (message.mediaAssetId() != null) {
            return MESSAGE_TYPE_IMAGE;
        }
        return message.type();
    }

    private static String formatConversationPreview(ChatMessageView message, Long currentUserId) {
        if (message.recalledAt() != null) {
            return Objects.equals(message.senderId(), currentUserId) ? "你撤回了一条消息" : "对方撤回了一条消息";
        }
        if (message.mediaAssetId() != null || Integer.valueOf(MESSAGE_TYPE_IMAGE).equals(message.type())) {
            if (message.content() == null || message.content().isBlank()) {
                return "[图片]";
            }
            return "[图片] " + message.content();
        }
        return message.content();
    }

    private static Long otherId(ChatMessageView message, Long viewerId) {
        return Objects.equals(message.senderId(), viewerId) ? message.receiverId() : message.senderId();
    }

    private void requireMessagesEnabled() {
        if (!RuntimeSettingsProvider.FeatureModules.of(runtimeSettings).messages()) {
            throw new BusinessException(FailureReason.MODULE_DISABLED, "message.module_disabled", "站内私信功能暂未开放");
        }
    }

    private static String normalizeConversationKeyword(String keyword) {
        if (keyword == null) return null;
        String trimmed = keyword.trim();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > MAX_CONVERSATION_KEYWORD_LENGTH) {
            throw new BusinessException(400, "api.invalid_request",
                    "搜索关键词不能超过 " + MAX_CONVERSATION_KEYWORD_LENGTH + " 个字符");
        }
        return trimmed;
    }

    private static void requireTarget(Long id) {
        if (id == null || id <= 0) throw new BusinessException(400, "api.invalid_request", "用户 ID 无效");
    }
}
