-- 补齐站内通知的两个缺口：点赞通知与 @ 提及通知。
-- 两者都是"同一 actor 对同一目标"的一次性事件，需要去重键兜底：
-- 点赞反复取消再点不得刷屏，帖子编辑后重复 @ 同一人也只提醒一次。

-- ========== 通知去重键 ==========
-- 业务不需要去重时留 NULL（回帖/采纳/审核结果每次都应产生新通知）。
ALTER TABLE message.notification ADD COLUMN dedupe_key character varying(120);
CREATE UNIQUE INDEX uk_message_notification_dedupe
    ON message.notification (dedupe_key) WHERE dedupe_key IS NOT NULL;

COMMENT ON COLUMN message.notification.dedupe_key IS
    '一次性通知的幂等键（形如 FORUM_TOPIC_LIKE:42:21）。NULL 表示该类通知不去重。';
