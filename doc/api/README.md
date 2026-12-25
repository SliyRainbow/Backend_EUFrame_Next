# API 接入

官网浏览器通过同域 `HttpOnly Cookie` 访问第一方完整会话。官方客户端、第三方自定义网页前端与开发者脚本统一通过用户级 `Authorization: Bearer <token>` 调用全站非管理后台开放业务接口（`/api/v1/**`），不再重复维护独立的受限子集目录接口。

| 使用方 | 身份与入口 | 接口范围 |
| --- | --- | --- |
| Nuxt 网页、SSR | `POST /api/v1/auth/login` 或 QQ OAuth 建立 Web 会话，浏览器通过 `HttpOnly Cookie` 访问 | 全站业务、账号主权设置（改密/换绑邮箱/开发者凭证管理）及已授权的管理后台操作 |
| 官方客户端、第三方网页/应用 | 浏览器跳转 `/oauth/authorize` 走 OAuth 2.0 授权码 + PKCE（`S256`），经 `POST /api/oauth/token` 换取 `Bearer` 令牌对 | 除 `/api/v1/admin/**` 与账号主权禁区外的全量公开及用户业务接口 |
| 开发者自用脚本、机器人 | 在 `/account/applications` 签发 `efp_` 前缀的个人访问令牌（PAT），直接携带 `Authorization: Bearer` 访问 | 与 OAuth 用户令牌一致的非管理后台、非账号主权开放接口 |
| QQ、支付渠道、媒体存储 | QQ OAuth 回调、易支付通知和媒体字节交付各自使用协议入口 | [支付](payments.md) · [文件](media.md) |

[HTTP 操作台账](operations.tsv) 登记方法、路径、使用方、授权规则、处理器、成功状态和正文类型。开发与测试实例的 `/v3/api-docs/site`、`/v3/api-docs/operations`、`/v3/api-docs/protocols` 提供内部 Springdoc 分组描述。面向外部开发者的全量非管理后台 [OpenAPI 文件](public-v1.openapi.json) 由契约测试自动同步并随 JAR 打包，线上地址为 `GET /api/v1/openapi.json`。

## 请求、响应与重试

- JSON 资源使用 `{"data":…}`。独立资源创建通常返回 `201 Created` 并附 `Location` 响应头，重放已有幂等创建可返回 `200 OK`。无返回值的命令使用 `204 No Content` 和空正文。结算可能一次返回多张订单收据。客户端按台账的 `success_status` 和 `success_body` 解码。
- 错误返回对应 HTTP 状态及 `application/problem+json`（RFC 9457），包含 `type`、`title`、`status`、`detail`、稳定业务 `code` 和 `requestId`。日志按 `X-Request-ID` 关联。客户端依据状态码与业务码决定刷新、重试或展示提示。
- 资源 ID 在 JavaScript 中始终按十进制字符串处理。带 `Idempotency-Key` 的创建或结算，同一用户重试相同载荷时复用原键。冲突按 `409` 处理，遇到 `429` 按响应头 `Retry-After` 的退避时间重试。
- 页码、游标和大小限制由具体操作声明。持续翻页须保留原有的筛选、排序及服务端游标。空的分页结果仍可包含请求页码和页大小。

## 官网网页会话与 QQ 登录

网页凭据由 `euframe_token` 和 `euframe_refresh` 两个 `HttpOnly Cookie` 承载，刷新 Cookie 的路径限定为 `/api/v1/auth`。浏览器写请求携带 `X-EUFrame-CSRF: 1`。SSR 只向配置的后端转发当前请求的凭据。收到 `401` `auth.access_expired` 时串行刷新一次，`auth.refresh_rejected` 进入重新登录。注销调用 `POST /api/v1/auth/logout`。实时连接先用 `POST /api/v1/auth/socket/ticket` 取得 5 分钟短期票据，再连接 `/api/ws`。

网页 QQ 登录由 `GET /api/v1/auth/qq/start` 发起，平台登记的回调为 `GET /oauth/qq/callback`。服务端核验浏览器绑定的 `state`、一次性票据、上游身份和应用 ID，最终写入与密码登录相同的官网 `HttpOnly Cookie` 会话。

## OAuth 2.0（PKCE）与个人访问令牌（PAT）

用户仅可在官网网页会话（`WEB_USER`）下通过 `/api/v1/me/applications`、`/api/v1/me/authorizations` 与 `/api/v1/me/tokens` 管理 OAuth 应用、授权同意及个人访问令牌；外部 `Bearer` 令牌无法访问上述入口，也无法调用 `/api/v1/me/password` 与 `/api/v1/me/email/**`。

- **OAuth 2.0 授权码 + PKCE（`S256`）：**公开客户端（纯前端网页或原生应用）通过表单 `client_id` + `code_verifier` 调用 `POST /api/oauth/token`；机密客户端通过 HTTP Basic `client_id:client_secret` + `code_verifier` 调用。`grant_type=refresh_token` 执行单次刷新令牌轮换与重放盗用整族吊销，退出调用 `POST /api/oauth/revoke`。
- **个人访问令牌（PAT）：**以 `efp_` 开头，服务端仅保留 SHA-256 摘要并关联底层 `NATIVE` 会话，可直接调用业务接口、`POST /api/v1/media/{assetId}/grants` 与 `POST /api/v1/auth/socket/ticket`。涉及商户资金流向变更的 `PUT /api/v1/commerce/merchant/payout` 统一强制校验 `currentPassword` 完成步进重认证与频次风控。
- **双轨 CORS：**开放 API 与 `/api/oauth/*` 对外部 Origin 开放无凭据跨域（`Access-Control-Allow-Origin: *`，无 `Allow-Credentials`），官网白名单 Origin 保持凭据跨域；严禁单次请求同时携带官网 Cookie 与 `Authorization: Bearer`。

## 维护契约

静态业务路径段使用小写字母与数字（`[a-z][a-z0-9]*`）。已退役路径的迁移对照保存在 [退役路径表](retired-routes.tsv)，供旧客户端升级和调用方审计使用。正常接入从现行操作台账与 `GET /api/v1/openapi.json` 选择路径。变更台账和运行 HTTP、OpenAPI 及 Nuxt 调用方校验的方法见[开发与验证](../development.md)。
