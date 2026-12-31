CREATE TABLE message.notification_preference (
    user_id bigint PRIMARY KEY,
    mute_replies boolean NOT NULL DEFAULT false,
    mute_mentions boolean NOT NULL DEFAULT false,
    mute_likes boolean NOT NULL DEFAULT false,
    mute_system boolean NOT NULL DEFAULT false,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_notification_preference_user FOREIGN KEY (user_id)
        REFERENCES identity.user_account(id) ON DELETE CASCADE
);

COMMENT ON TABLE message.notification_preference IS '用户站内通知免打扰偏好。默认全部不静音；关键治理、处罚与交易订单通知始终不可静音。';

CREATE INDEX idx_message_notification_user_type ON message.notification (user_id, type, id DESC);
