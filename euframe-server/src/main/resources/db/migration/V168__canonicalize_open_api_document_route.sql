-- Keep the documentation route stable after the public reference page was renamed.
UPDATE content.document
SET body_html = replace(body_html, '/docs/api-reference', '/docs/reference'),
    search_text = replace(search_text, '/docs/api-reference', '/docs/reference'),
    updated_at = CURRENT_TIMESTAMP
WHERE body_html LIKE '%/docs/api-reference%'
   OR search_text LIKE '%/docs/api-reference%';
