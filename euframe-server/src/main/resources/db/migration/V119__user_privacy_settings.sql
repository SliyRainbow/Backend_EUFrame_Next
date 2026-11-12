-- List visibility retains the existing public behavior; birthdays remain private by default.
-- Preferences are independent from credentials and use one row per account.
CREATE TABLE identity.user_privacy_settings (
    user_id bigint PRIMARY KEY REFERENCES identity.user_account(id) ON DELETE CASCADE,
    following_list_public boolean NOT NULL DEFAULT true,
    follower_list_public boolean NOT NULL DEFAULT true,
    birthday_public boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE identity.user_privacy_settings IS 'Public profile and social-list preferences; absent rows use the declared defaults';
COMMENT ON COLUMN identity.user_privacy_settings.birthday_public IS 'Expose birthday month and day only; never the birth year';
