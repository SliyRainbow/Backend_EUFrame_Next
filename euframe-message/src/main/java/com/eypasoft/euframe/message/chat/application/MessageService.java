package com.eypasoft.euframe.message.chat.application;

import java.util.Optional;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.HtmlEscapeUtil;
import com.eypasoft.euframe.common.utils.SensitiveWordMatcher;
import com.eypasoft.euframe.message.chat.application.command.SendPrivateMessage;
import com.eypasoft.euframe.message.chat.application.port.in.ChatMessageUseCase;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessageEventPort;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessagePersistencePort;
import com.eypasoft.euframe.message.chat.application.port.out.PrivateMessagePolicyPort;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.message.chat.application.query.ConversationView;
import com.eypasoft.euframe.moderation.application.port.in.SpeechGuard;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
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
    private static final Pattern CLIENT_ID = Pattern.compile("[A-Za-z0-9:_-]{1,64}");

    private final ChatMessagePersistencePort messages;
    private final IdentityAccountDirectory accounts;
    private final ChatMessageEventPort events;
    private final UserSanctionQuery sanctions;
    private final RuntimeSettingsProvider runtimeSettings;
    private final PrivateMessagePolicyPort messagePolicy;

    public MessageService(ChatMessagePersistencePort messages, IdentityAccountDirectory accounts, ChatMessageEventPort events) {
        this(messages, accounts, events, null, RuntimeSettingsProvider.DEFAULTS, PrivateMessagePolicyPort.ALLOW_ALL);
    }

    public MessageService(ChatMessagePersistencePort messages,
                          IdentityAccountDirectory accounts,
                          ChatMessageEventPort events,
                          UserSanctionQuery sanctions,
                          RuntimeSettingsProvider runtimeSettings) {
        this(messages, accounts, events, sanctions, runtimeSettings, PrivateMessagePolicyPort.ALLOW_ALL);
    }

    @Autowired
    public MessageService(ChatMessagePersistencePort messages,
                          IdentityAccountDirectory accounts,
                          ChatMessageEventPort events,
                          UserSanctionQuery sanctions,
                          RuntimeSettingsProvider runtimeSettings,
                          Optional<PrivateMessagePolicyPort> messagePolicy) {
        this(messages, accounts, events, sanctions, runtimeSettings,
                messagePolicy == null ? PrivateMessagePolicyPort.ALLOW_ALL
                        : messagePolicy.orElse(PrivateMessagePolicyPort.ALLOW_ALL));
    }

    private MessageService(ChatMessagePersistencePort messages,
                           IdentityAccountDirectory accounts,
                           ChatMessageEventPort events,
                           UserSanctionQuery sanctions,
                           RuntimeSettingsProvider runtimeSettings,
                           PrivateMessagePolicyPort messagePolicy) {
        this.messages = messages;
        this.accounts = accounts;
        this.events = events;
        this.sanctions = sanctions;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.messagePolicy = messagePolicy == null ? PrivateMessagePolicyPort.ALLOW_ALL : messagePolicy;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ConversationView> listConversations(Long currentUserId, int page, int size) {
        requireActor(currentUserId);
        List<ChatMessageView> latest = messages.recentConversations(currentUserId,
                new PageWindow(Math.max(0, page), Math.max(1, Math.min(size, 100))));
        if (latest.isEmpty()) return List.of();
        Set<Long> otherIds = new LinkedHashSet<>();
        for (ChatMessageView message : latest) otherIds.add(otherId(message, currentUserId));
        var users = accounts.findByIds(otherIds);
        var unreadCounts = messages.unreadBySender(currentUserId, otherIds);
        List<ConversationView> result = new ArrayList<>(latest.size());
        for (ChatMessageView message : latest) {
            Long otherId = otherId(message, currentUserId);
            var other = users.get(otherId);
            result.add(new ConversationView(otherId, other == null ? "用户 " + otherId : other.displayName(),
                    other == null ? "" : other.avatar(), message.content(), message.createdAt(),
                    unreadCounts.getOrDefault(otherId, 0L).intValue(), message.id()));
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public long countUnreadTotal(Long currentUserId) {
        requireActor(currentUserId);
        return messages.unreadTotal(currentUserId);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ChatMessageView> historyWithUser(Long currentUserId, Long otherUserId, int page, int size, Long beforeId) {
        requireActor(currentUserId);
        requireTarget(otherUserId);
        return messages.history(currentUserId, otherUserId, beforeId,
                new PageWindow(Math.max(0, page), size <= 0 ? DEFAULT_HISTORY_PAGE_SIZE : Math.min(size, MAX_HISTORY_PAGE_SIZE)));
    }

    @Override
    @Transactional
    public Optional<ChatMessageView> sendPrivateMessage(Long senderId, SendPrivateMessage command) {
        requireActor(senderId);
        SpeechGuard.requireCanSpeak(sanctions, senderId);
        if (command == null) throw new BusinessException(400, "api.invalid_request", "缺少私信内容");
        requireTarget(command.receiverId());
        String content = command.content() == null ? "" : command.content().trim();
        if (content.isEmpty() || content.length() > MAX_MESSAGE_LENGTH) {
            throw new BusinessException(400, "消息内容长度必须为 1 到 2000 个字符");
        }
        if (command.clientId() != null && !CLIENT_ID.matcher(command.clientId()).matches()) {
            throw new BusinessException(400, "api.invalid_request", "clientId 格式不合法");
        }
        if (senderId.equals(command.receiverId())) throw new BusinessException(400, "不能向自己发送私信");
        SensitiveWordMatcher.of(runtimeSettings).requireClean(content, "私信内容");
        if (!accounts.isActive(command.receiverId())) throw new BusinessException(404, "接收用户不存在");
        messagePolicy.checkAllowed(senderId, command.receiverId());
        // The shared conversation lock precedes ID allocation and is also acquired by read transitions.
        messages.lockConversation(senderId, command.receiverId());
        String encoded = HtmlEscapeUtil.escape(content);
        String clientId = command.clientId();
        if (clientId != null) {
            var existing = messages.findByClientId(senderId, command.receiverId(), clientId);
            if (existing.isPresent()) {
                if (!encoded.equals(existing.get().content())) throw new BusinessException(409, "消息标识已用于其他内容");
                return existing;
            }
        }
        ChatMessageView saved = messages.append(senderId, command.receiverId(), encoded, clientId);
        events.created(saved, senderId, clientId);
        return Optional.empty();
    }

    @Override
    @Transactional
    public void markMessageAsRead(Long currentUserId, Long messageId) {
        requireActor(currentUserId);
        if (messageId == null || messageId <= 0) return;
        int updated = messages.markRead(messageId, currentUserId);
        if (updated == 0) return;
        messages.find(messageId).ifPresent(message -> events.read(message.senderId(), message.id()));
    }

    @Override
    @Transactional
    public int markConversationAsRead(Long currentUserId, Long otherUserId, long throughId) {
        requireActor(currentUserId);
        requireTarget(otherUserId);
        messages.lockConversation(currentUserId, otherUserId);
        var result = messages.markConversationRead(otherUserId, currentUserId, throughId);
        if (result.affected() > 0) events.conversationRead(otherUserId, currentUserId, result.readThroughId());
        return result.affected();
    }

    private static Long otherId(ChatMessageView message, Long viewerId) {
        return message.senderId().equals(viewerId) ? message.receiverId() : message.senderId();
    }

    private static void requireActor(Long id) {
        if (id == null || id <= 0) throw new BusinessException(401, "api.authentication_required", "请先登录");
    }

    private static void requireTarget(Long id) {
        if (id == null || id <= 0) throw new BusinessException(400, "api.invalid_request", "用户 ID 无效");
    }
}
