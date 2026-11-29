# API 接入

网站和官方 App 以用户身份操作业务资源。第三方服务以应用身份读取公开目录。接入前先按使用方选择契约。

| 使用方 | 身份与入口 | 接口范围 |
| --- | --- | --- |
| Nuxt 网页、SSR | `POST /api/v1/auth/login` 建立 Web 会话，浏览器通过 HttpOnly Cookie 访问 | 站内业务、本人资源和已授权的后台操作 |
| 官方原生 App | `POST /api/v1/auth/native/sessions` 建立原生会话，后续使用 Bearer | 支持原生通道的用户业务 |
| 已登记的第三方服务 | `POST /api/oauth/token`，HTTP Basic 与 client credentials，scope 为 `catalog:read` | 公开分类、作品列表和作品元数据 |
| QQ、支付渠道、媒体存储 | QQ OAuth 回调、易支付通知和媒体字节交付各自使用协议入口 | [支付](payments.md) · [文件](media.md) |

[HTTP 操作台账](operations.tsv) 登记方法、路径、使用方、授权规则、处理器、成功状态和正文类型。开发与预览实例的 `/v3/api-docs/site`、`/v3/api-docs/operations`、`/v3/api-docs/protocols` 提供第一方分组描述。第三方目录的 [OpenAPI 文件](public-v1.openapi.json) 随 JAR 打包，线上地址为 `GET /api/v1/openapi.json`。

## 请求、响应与重试

- JSON 资源使用 `{"data":…}`。独立资源创建通常返回 201，重放已有创建可返回 200。无返回值的命令使用 204 和空正文。结算可能一次返回多张订单收据。客户端按台账的 `success_status` 和 `success_body` 解码。
- 错误返回对应 HTTP 状态及 `application/problem+json`，包含 `type`、`title`、`status`、`detail`、稳定业务 `code` 和 `requestId`。日志按 `X-Request-ID` 关联。客户端依据状态码与业务码决定刷新、重试或展示提示。
- 资源 ID 在 JavaScript 中始终使用十进制字符串。带 `Idempotency-Key` 的创建或结算，同一用户重试相同载荷时复用原键。冲突按 409 处理，遇到 429 按响应中的退避时间重试。
- 页码、游标和大小限制由具体操作声明。持续翻页须保留原有的筛选、排序及服务端游标。空的分页结果仍可包含请求页码和页大小。

## 网页、原生会话与 QQ

网页凭据由 `euframe_token` 和 `euframe_refresh` 两个 HttpOnly Cookie 承载，刷新 Cookie 的路径为 `/api/v1/auth`。浏览器写请求携带 `X-EUFrame-CSRF: 1`。SSR 只向配置的后端转发当前请求的凭据。收到 401 `auth.access_expired` 时可串行刷新一次，`auth.refresh_rejected` 进入重新登录。注销调用 `POST /api/v1/auth/logout`。实时连接先用 `POST /api/v1/auth/socket/ticket` 取得短期票据，再连接 `/api/ws`。

原生登录提交 `account` 和 `password`，获得 `accessToken`、`refreshToken`、`tokenType`、`expiresIn`。客户端将凭据留在系统安全存储中。续期调用 `POST /api/v1/auth/native/sessions/refresh` 并保存新令牌对，退出调用 `POST /api/v1/auth/native/sessions/revoke`。同一次请求只使用一种身份和对应的传输通道，重用旧刷新令牌会撤销该会话族。

网页 QQ 登录由 `GET /api/v1/auth/qq/start` 发起，平台登记的回调为 `GET /oauth/qq/callback`。授权和交换阶段使用相同的 `redirect_uri`。服务端核验浏览器绑定的 state、一次性票据、上游身份和应用 ID。账号关联使用当前已登录会话。域名或 QQ 应用配置变更后，在登记的域名分别验收授权、取消、登录和绑定。[QQ 授权码协议](https://wiki.connect.qq.com/使用Authorization_Code获取Access_Token) · [OpenID 协议](https://wiki.connect.qq.com/获取用户OpenID_OAuth2-0)

## 第三方目录

用户通过 `/api/v1/me/applications` 创建和管理自己的应用，通过 `POST /api/v1/me/applications/{clientId}/secret` 轮换密钥。密钥仅在创建或轮换时返回，保存在第三方服务端。取得令牌的请求使用表单编码。

```sh
curl --user "$CLIENT_ID:$CLIENT_SECRET" --data-urlencode grant_type=client_credentials \
  --data-urlencode scope=catalog:read "$BASE_URL/api/oauth/token"
curl --header "Authorization: Bearer $ACCESS_TOKEN" \
  "$BASE_URL/api/v1/articles?type=VIDEO&pageSize=20"
```

Token 使用标准 OAuth 字段，撤销入口为 `POST /api/oauth/revoke`。目录列表的 `pageSize` 默认 20、上限 50，下一页使用 `nextPageToken`。服务端检查作品发布与删除状态、作者状态、可见性、内容分级、分区及站点政策。公开目录只返回可公开索引的元数据。受限正文、会员权益和媒体许可分别使用自己的用户授权入口。

## 维护契约

静态业务路径段使用小写资源名和层级。已退役路径的迁移对照保存在 [退役路径表](retired-routes.tsv)，供旧客户端升级和调用方审计使用。正常接入从现行操作台账选择路径。变更台账和运行 HTTP、OpenAPI 及 Nuxt 调用方校验的方法见[开发与验证](../development.md)。
