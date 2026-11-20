-- Convert literal descriptions once. Escape before adding markup so text cannot grant image access.
UPDATE commerce.product
SET description = CASE
    WHEN description = '' THEN NULL
    ELSE '<p>' || replace(
        replace(replace(replace(replace(replace(description,
            '&', '&amp;'), '<', '&lt;'), '>', '&gt;'),
            chr(13) || chr(10), chr(10)), chr(13), chr(10)),
        chr(10), '<br>') || '</p>'
    END
WHERE description_format = 'PLAIN_TEXT' AND description IS NOT NULL;

ALTER TABLE commerce.product DROP COLUMN description_format;
COMMENT ON COLUMN commerce.product.description IS
    'Canonical sanitized HTML. Importers must convert source data before writing.';
