-- Keep installation completion independent from the current administrator status.
-- This prevents a site whose last administrator is disabled from becoming installable again.
CREATE TABLE IF NOT EXISTS system.installation_state (
    id boolean PRIMARY KEY DEFAULT TRUE CHECK (id),
    initialized_at timestamptz,
    initialized_by bigint REFERENCES identity.user_account(id) ON DELETE SET NULL,
    CONSTRAINT ck_installation_state_consistent CHECK (
        (initialized_at IS NULL AND initialized_by IS NULL)
        OR initialized_at IS NOT NULL
    )
);

CREATE INDEX IF NOT EXISTS idx_installation_state_initialized_by
    ON system.installation_state (initialized_by);

INSERT INTO system.installation_state (id, initialized_at, initialized_by)
SELECT TRUE, CURRENT_TIMESTAMP, u.id
FROM identity.user_account u
WHERE u.role = 'ADMIN' AND u.status = 1
ORDER BY u.id
LIMIT 1
ON CONFLICT (id) DO NOTHING;

INSERT INTO system.installation_state (id)
SELECT TRUE
WHERE NOT EXISTS (SELECT 1 FROM system.installation_state WHERE id = TRUE);

COMMENT ON TABLE system.installation_state IS
    'Persistent site installation marker. It remains complete when administrators are later disabled.';
