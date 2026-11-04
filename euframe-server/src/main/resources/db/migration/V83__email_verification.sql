-- ============================================================================
-- V83：邮箱验证码——注册、找回密码、更换邮箱都用发到邮箱里的六位验证码确认
-- ============================================================================
-- 只存验证码的摘要（带服务端密钥的 HMAC，混入用途、邮箱与账号）：库被读走也推不出码，
-- 一个用途的码也不能拿去别处用。十分钟过期、错五次作废、用过一次就失效。
--
-- 同一用途、同一邮箱、同一账号只留一行：重新获取时覆盖旧码，旧码随之失效，
-- 表的行数跟着「有多少邮箱在用」走，不随请求次数增长；过期一天以上的行在下次发码时顺手清掉。
-- 注册时还没有账号，user_id 为空；找回密码、更换邮箱都针对某个账号，账号删了验证码跟着删。

CREATE TABLE identity.email_verification (
    id bigint GENERATED ALWAYS AS IDENTITY,
    purpose character varying(16) NOT NULL,
    email_normalized character varying(254) NOT NULL,
    user_id bigint,
    code_digest character(64) NOT NULL,
    attempts smallint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone,
    CONSTRAINT pk_email_verification PRIMARY KEY (id),
    CONSTRAINT fk_email_verification_user
        FOREIGN KEY (user_id) REFERENCES identity.user_account(id) ON DELETE CASCADE,
    CONSTRAINT uk_email_verification_target UNIQUE NULLS NOT DISTINCT (purpose, email_normalized, user_id),
    CONSTRAINT ck_email_verification_purpose CHECK (purpose IN ('REGISTER', 'RESET_PASSWORD', 'CHANGE_EMAIL')),
    CONSTRAINT ck_email_verification_owner CHECK ((purpose = 'REGISTER') = (user_id IS NULL)),
    CONSTRAINT ck_email_verification_email
        CHECK (email_normalized <> '' AND email_normalized = lower(btrim(email_normalized))),
    CONSTRAINT ck_email_verification_digest CHECK (code_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_email_verification_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_email_verification_window CHECK (expires_at > created_at)
);

COMMENT ON TABLE identity.email_verification IS '发到邮箱的验证码：注册、找回密码、更换邮箱；每个用途、邮箱、账号只留最新一张';
COMMENT ON COLUMN identity.email_verification.code_digest IS 'HMAC-SHA256(服务端密钥, 用途 + 邮箱 + 账号 + 验证码) 的十六进制';
COMMENT ON COLUMN identity.email_verification.attempts IS '填错的次数，到上限后这张验证码作废';

-- 外键列要有以它开头的索引
CREATE INDEX idx_email_verification_user ON identity.email_verification (user_id) WHERE user_id IS NOT NULL;

-- 清理过期验证码
CREATE INDEX idx_email_verification_expires ON identity.email_verification (expires_at);
