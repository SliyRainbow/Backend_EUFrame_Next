-- Existing browser sessions retain their original refresh and revocation contract.
ALTER TABLE identity.auth_session ADD COLUMN client_channel varchar(16) NOT NULL DEFAULT 'WEB'
    CHECK (client_channel IN ('WEB', 'NATIVE'));

CREATE TABLE identity.api_application (
    id uuid PRIMARY KEY,
    owner_id bigint NOT NULL REFERENCES identity.user_account(id) ON DELETE CASCADE,
    name varchar(80) NOT NULL CHECK (length(btrim(name)) > 0),
    secret_hash bytea NOT NULL CHECK (octet_length(secret_hash) = 32),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_api_application_owner ON identity.api_application(owner_id, created_at, id);

CREATE TABLE identity.api_access_token (
    token_hash bytea PRIMARY KEY CHECK (octet_length(token_hash) = 32),
    application_id uuid NOT NULL REFERENCES identity.api_application(id) ON DELETE CASCADE,
    expires_at timestamptz NOT NULL
);
CREATE INDEX idx_api_access_token_client ON identity.api_access_token(application_id);
CREATE INDEX idx_api_access_token_expiry ON identity.api_access_token(expires_at);

CREATE TABLE identity.native_authorization_code (
    code_hash bytea PRIMARY KEY CHECK (octet_length(code_hash) = 32),
    source_session_id bigint NOT NULL REFERENCES identity.auth_session(id) ON DELETE CASCADE,
    redirect_uri varchar(1024) NOT NULL,
    challenge bytea NOT NULL CHECK (octet_length(challenge) = 32),
    expires_at timestamptz NOT NULL
);
CREATE INDEX idx_native_code_session ON identity.native_authorization_code(source_session_id);
CREATE INDEX idx_native_code_expiry ON identity.native_authorization_code(expires_at);
