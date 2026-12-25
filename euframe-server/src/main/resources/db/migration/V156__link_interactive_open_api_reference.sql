-- 将开放 API 入门指南中的机器可读 JSON 裸链接升级为指向站内可视化开放接口规范目录页（/docs/api-reference），
-- 同时保留导出 OpenAPI 3 JSON 的说明。仅替换尚未被管理员自定义改写的默认链接片段，保证重复执行与人工修订兼容。

UPDATE content.document
SET body_html = REPLACE(
        body_html,
        '<blockquote data-tone="blue"><p><strong>机器可读接口规范：</strong>完整的 OpenAPI 3 规范文件可随时通过 <a href="/api/v1/openapi.json"><code>GET /api/v1/openapi.json</code></a> 获取，支持直接导入 Apifox、Postman、Insomnia 或各类代码生成器。</p></blockquote>',
        '<blockquote data-tone="blue"><p><strong>在线接口规范目录：</strong>全站开放接口的业务域分组、请求参数、鉴权级别与响应字段结构已同步至 <a href="/docs/api-reference">开放接口规范目录</a>，支持按模块与路径即时检索，也可在目录页右上角一键导出标准 OpenAPI 3 JSON（<code>/api/v1/openapi.json</code>）导入 Apifox 或 Postman。</p></blockquote>'
    ),
    updated_at = CURRENT_TIMESTAMP
WHERE slug = 'open-api-overview'
  AND body_html LIKE '%/api/v1/openapi.json%';

UPDATE content.document
SET body_html = REPLACE(
        body_html,
        '各接口的精确请求参数与返回字段 Schema 请以 <a href="/api/v1/openapi.json"><code>/api/v1/openapi.json</code></a> 为准',
        '各接口的精确请求参数与返回字段结构可随时在 <a href="/docs/api-reference">开放接口规范目录</a> 中按模块检索查阅'
    ),
    updated_at = CURRENT_TIMESTAMP
WHERE slug = 'open-api-capabilities'
  AND body_html LIKE '%/api/v1/openapi.json%';
