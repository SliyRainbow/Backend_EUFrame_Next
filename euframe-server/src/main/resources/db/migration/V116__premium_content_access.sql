-- Content ratings remain descriptive. Only ADULT requires a premium pass.
UPDATE system.configuration
SET config_value = (config_value::jsonb - 'guestViewerRating' - 'defaultViewerRating')::text
WHERE config_key = 'content_policy';

-- Existing purchases and granted expiry dates are immutable business facts.
UPDATE identity.content_access_pass_plan
SET listed=false,updated_at=CURRENT_TIMESTAMP,version=version+1
WHERE listed AND (max_rating <> 'ADULT' OR duration_days IS NULL OR duration_days NOT IN (15,30));

WITH duplicates AS (
    SELECT id,row_number() OVER (PARTITION BY duration_days ORDER BY sort_order,id) AS position
    FROM identity.content_access_pass_plan WHERE listed
)
UPDATE identity.content_access_pass_plan p SET listed=false,updated_at=CURRENT_TIMESTAMP,version=version+1
FROM duplicates d WHERE p.id=d.id AND d.position>1;

ALTER TABLE identity.content_access_pass_plan
    ADD CONSTRAINT ck_content_access_pass_plan_catalogue
    CHECK (NOT listed OR (max_rating='ADULT' AND duration_days IS NOT NULL AND duration_days IN (15,30)));
CREATE UNIQUE INDEX uk_content_access_pass_plan_listed_duration
    ON identity.content_access_pass_plan(duration_days) WHERE listed;

UPDATE identity.content_access_pass_plan
SET name=CASE WHEN duration_days=15 THEN '临时高级通行证' ELSE '高级通行证' END,
    updated_at=CURRENT_TIMESTAMP,version=version+1
WHERE max_rating='ADULT' AND duration_days IN (15,30);

COMMENT ON TABLE identity.content_access_pass_plan IS
    'Premium access plans: identical ADULT access, sold for 30 or 15 days. Retired plans remain for purchase references.';
