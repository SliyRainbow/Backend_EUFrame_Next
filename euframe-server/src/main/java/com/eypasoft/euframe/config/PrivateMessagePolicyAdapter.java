package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.message.chat.application.port.out.PrivateMessagePolicyPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 组合根私信发送准入适配器：桥接 {@code identity} 域的用户黑名单与陌生人私信隐私策略。
 *
 * <p>站点工作人员（{@code ADMIN} / {@code EDITOR}）因审核与客服联络职责不受陌生人策略拦截。</p>
 */
@Component
public class PrivateMessagePolicyAdapter implements PrivateMessagePolicyPort {

    private final JdbcTemplate jdbc;

    public PrivateMessagePolicyAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void checkAllowed(long senderId, long receiverId) {
        if (senderId == receiverId) {
            return;
        }
        List<PolicySnapshot> rows = jdbc.query("""
                SELECT
                    COALESCE((SELECT u.role FROM identity.user_account u WHERE u.id = ?), 'USER') AS sender_role,
                    COALESCE((SELECT p.direct_message_policy FROM identity.user_privacy_settings p WHERE p.user_id = ?), 'ALL') AS dm_policy,
                    EXISTS (
                        SELECT 1 FROM identity.user_block b
                        WHERE (b.blocker_id = ? AND b.blocked_id = ?)
                           OR (b.blocker_id = ? AND b.blocked_id = ?)
                    ) AS blocked,
                    EXISTS (
                        SELECT 1 FROM identity.user_follow f
                        WHERE f.follower_id = ? AND f.following_id = ?
                    ) AS receiver_follows_sender,
                    EXISTS (
                        SELECT 1 FROM identity.user_follow f
                        WHERE f.follower_id = ? AND f.following_id = ?
                    ) AS sender_follows_receiver,
                    EXISTS (
                        SELECT 1 FROM message.chat_message m
                        WHERE (m.sender_id = ? AND m.receiver_id = ?)
                           OR (m.sender_id = ? AND m.receiver_id = ?)
                        LIMIT 1
                    ) AS has_history
                """, (rs, rowNum) -> new PolicySnapshot(
                rs.getString("sender_role"),
                rs.getString("dm_policy"),
                rs.getBoolean("blocked"),
                rs.getBoolean("receiver_follows_sender"),
                rs.getBoolean("sender_follows_receiver"),
                rs.getBoolean("has_history")
        ), senderId, receiverId, senderId, receiverId, receiverId, senderId,
                receiverId, senderId, senderId, receiverId, senderId, receiverId, receiverId, senderId);

        if (rows.isEmpty()) {
            return;
        }
        PolicySnapshot s = rows.getFirst();
        if ("ADMIN".equals(s.senderRole()) || "EDITOR".equals(s.senderRole())) {
            return;
        }
        if (s.blocked()) {
            throw new BusinessException(403, "message.blocked", "无法向该用户发送私信");
        }
        switch (s.dmPolicy() == null ? "ALL" : s.dmPolicy()) {
            case "NONE" -> throw new BusinessException(403, "message.stranger_disabled", "对方已关闭私信接收");
            case "FOLLOWING_ONLY" -> {
                if (!s.receiverFollowsSender() && !s.hasHistory()) {
                    throw new BusinessException(403, "message.following_only", "对方仅接收其关注用户的私信");
                }
            }
            case "MUTUAL_FOLLOW" -> {
                if (!(s.receiverFollowsSender() && s.senderFollowsReceiver())) {
                    throw new BusinessException(403, "message.mutual_follow_only", "对方仅接收互相关注好友的私信");
                }
            }
            default -> {
            }
        }
    }

    private record PolicySnapshot(
            String senderRole,
            String dmPolicy,
            boolean blocked,
            boolean receiverFollowsSender,
            boolean senderFollowsReceiver,
            boolean hasHistory
    ) {
    }
}
