-- Persist event and audit timestamps as absolute instants.
-- Historical timestamp-without-time-zone values were written in Asia/Shanghai.

ALTER TABLE identity.user_account
    ALTER COLUMN created_at TYPE timestamptz USING created_at AT TIME ZONE 'Asia/Shanghai',
    ALTER COLUMN updated_at TYPE timestamptz USING updated_at AT TIME ZONE 'Asia/Shanghai';

ALTER TABLE identity.external_account
    ALTER COLUMN created_at TYPE timestamptz USING created_at AT TIME ZONE 'Asia/Shanghai',
    ALTER COLUMN updated_at TYPE timestamptz USING updated_at AT TIME ZONE 'Asia/Shanghai';

ALTER TABLE identity.user_follow
    ALTER COLUMN create_time TYPE timestamptz USING create_time AT TIME ZONE 'Asia/Shanghai';
ALTER TABLE identity.user_follow RENAME COLUMN create_time TO created_at;

ALTER TABLE growth.experience_entry
    ALTER COLUMN created_at TYPE timestamptz USING created_at AT TIME ZONE 'Asia/Shanghai';
ALTER TABLE growth.reward_fact
    ALTER COLUMN created_at TYPE timestamptz USING created_at AT TIME ZONE 'Asia/Shanghai';
ALTER TABLE growth.sign_in_record
    ALTER COLUMN created_at TYPE timestamptz USING created_at AT TIME ZONE 'Asia/Shanghai';
ALTER TABLE growth.sign_in_state
    ALTER COLUMN updated_at TYPE timestamptz USING updated_at AT TIME ZONE 'Asia/Shanghai';
ALTER TABLE growth.user_growth_account
    ALTER COLUMN updated_at TYPE timestamptz USING updated_at AT TIME ZONE 'Asia/Shanghai';

ALTER TABLE ledger.user_wallet
    ALTER COLUMN updated_at TYPE timestamptz USING updated_at AT TIME ZONE 'Asia/Shanghai';
ALTER TABLE ledger.wallet_entry
    ALTER COLUMN created_at TYPE timestamptz USING created_at AT TIME ZONE 'Asia/Shanghai';

ALTER TABLE message.chat_message
    ALTER COLUMN created_at TYPE timestamptz USING created_at AT TIME ZONE 'Asia/Shanghai';

ALTER TABLE system.theme
    ALTER COLUMN create_time DROP DEFAULT,
    ALTER COLUMN update_time DROP DEFAULT,
    ALTER COLUMN create_time TYPE timestamptz USING to_timestamp(create_time / 1000.0),
    ALTER COLUMN update_time TYPE timestamptz USING to_timestamp(update_time / 1000.0),
    ALTER COLUMN create_time SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN update_time SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE system.theme RENAME COLUMN create_time TO created_at;
ALTER TABLE system.theme RENAME COLUMN update_time TO updated_at;
