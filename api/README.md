# EUFrame API 接入

Spring MVC 直接提供 `/api/v1` 业务资源。Nuxt、官方 App 和获准的服务端应用共用同一资源契约，各自以对应的身份访问。当前操作、所属处理器、使用方和授权规则以 [操作台账](operations.tsv) 为准。开发与预览环境可以在 `/v3/api-docs/site`、`/v3/api-docs/operations`、`/v3/api-docs/protocols` 读取第一方完整规范。外部应用使用 [公开 OpenAPI 规范](../euframe-server/src/main/resources/api/public-v1.openapi.json)，部署后可通过 `GET /api/v1/openapi.json` 获取。

## HTTP 和数据格式

- JSON 资源返回 `{"data":…}`。可选资源没有匹配结果时可以返回 `200 {"data":null}`。删除、修改、撤销等操作若没有业务结果，返回 HTTP 204 和零字节正文。返回计数、状态、修改后的资源等业务结果的操作使用台账声明的表示。
- 新建独立资源返回 201。有成员 URI 的创建接口在 Location 中返回相对地址。文章和上传会话首次创建返回 201，同一幂等键重试返回 200。批量结算返回订单收据集合。报价、登录、查单及状态转换按各自的操作契约返回。
- 操作台账的 `success_status` 列列出成功与条件响应状态，`success_body` 列标记表示类型。前端用 `requestNoContent` 处理无正文命令，用 `unwrap` 或 `requestResource` 读取资源。两种调用共享 CSRF、会话续期、取消和错误处理。OAuth、媒体字节、开放规范及渠道回执保持各自的协议表示。
- 失败采用实际 HTTP 状态和 `application/problem+json`，包含 type、title、status、detail、稳定字符串 code、requestId。用 status 和 code 决定行为，detail 用于展示。X-Request-ID 关联响应和日志。
- HTTP 401 的 `auth.access_expired` 表示访问令牌可以尝试刷新一次；`auth.refresh_rejected` 表示应重新登录。客户端按会话串行刷新，避免并发轮换。HTTP 403 表示权限或访问政策拒绝。目录对象不可见时返回 404；幂等冲突返回 409；429 按 Retry-After 退避。
- 资源 ID 在客户端作为字符串处理。个人资料字段用 `PATCH /api/v1/me/profile`，修改密码用 `PUT /api/v1/me/password`，邮箱验证走独立流程。论坛收藏与回复点赞用 PUT 设置、DELETE 取消，重试表达相同的目标状态。
- 结算先从 `POST /api/v1/commerce/orders/quote` 取得报价，再向 `POST /api/v1/checkouts` 提交每个商户的 confirmedTotals 及 Idempotency-Key。直购商品 items 和购物车条目 cartItemIds 必须且只能提交一种非空来源。商品来源、数量、地址和确认金额共同确定购买意图。同一买家的键和载荷重试返回原订单，载荷冲突返回 409。库存、拆单和幂等收据在同一事务提交。收据使用字符串标识、精确十进制金额、币种和积分，完整收货信息按订单详情权限读取。

## 网站

站内账号密码登录使用 `POST /api/v1/auth/login`。浏览器只从响应读取当前用户的显示信息。后端通过 HttpOnly Cookie 建立 Web 会话；`euframe_refresh` 限于 `/api/v1/auth`。浏览器写操作发送 `X-EUFrame-CSRF: 1`，SSR 只转发当前请求的凭据。Nuxt 的业务请求统一使用 `app/services/http.ts`。

## 官方 App 的站内账号登录

在 App 原生登录页收集用户输入的站内账号或邮箱和密码，通过 HTTPS 直接调用 EUFrame。网站与 App 共用密码校验、账号状态检查、登录奖励以及同一组 IP 与账号限流。App 获取独立的 NATIVE 会话族，整个流程无需浏览器、授权回跳地址或安装包内置密钥。

| 操作 | 请求 | 成功响应 |
| :-- | :-- | :-- |
| 登录 | `POST /api/v1/auth/native/sessions`，JSON `{"account":"…","password":"…"}` | 200，data 含 accessToken、refreshToken、tokenType、expiresIn |
| 使用会话 | 例如 `GET /api/v1/me/profile`，发送 `Authorization: Bearer <accessToken>` | 同一业务接口的资源响应 |
| 刷新 | `POST /api/v1/auth/native/sessions/refresh`，JSON `{"refreshToken":"…"}` | 200，原子替换一对令牌 |
| 退出 | `POST /api/v1/auth/native/sessions/revoke`，同上提交 refreshToken | 204，撤销原生会话族 |

访问令牌有效期 900 秒。刷新凭据应放在 iOS Keychain 或 Android 的系统安全存储。令牌不写 URL、日志或崩溃报告。一次请求使用单一身份；同时提交会话 Cookie 和 Bearer 会被拒绝。Web 访问令牌只接受 Cookie 传输，原生访问令牌只接受 Bearer 传输。Web 和原生刷新凭据限定各自通道；旧刷新凭据重用会撤销同一族的后续令牌。普通 App 会话按真实用户和对象授权，运营后台、后台实时事件与开发者密钥管理具有独立边界。

## 第三方开发者

用户在「账号设置 → 开发者应用」登记应用。每个账号最多 10 个应用，密钥仅在登记或轮换时显示一次。后端存储高熵凭据的摘要。第三方服务使用 HTTP Basic 和 OAuth client credentials 换取 `catalog:read`，其身份代表应用自身。

```sh
curl --user "$CLIENT_ID:$CLIENT_SECRET" \
  --data-urlencode grant_type=client_credentials \
  --data-urlencode scope=catalog:read "$BASE_URL/api/oauth/token"
curl --header "Authorization: Bearer $ACCESS_TOKEN" \
  "$BASE_URL/api/v1/articles?type=VIDEO&pageSize=20"
```

Token 响应采用 OAuth 标准字段 access_token、token_type、expires_in 和 scope。过期重新换取；可向 `POST /api/oauth/revoke` 以相同 Basic 身份提交表单 token。删除应用、轮换密钥或停用所有者账号后，相应凭据不能继续读取目录。服务端应用的密钥不可分发到网页或安装包。

公开操作为 `GET /api/v1/taxonomy`、`GET /api/v1/articles` 和 `GET /api/v1/articles/{articleId}`，每应用每分钟 120 次目录读取。列表和详情均检查公开可索引、已发布、未删除、作者状态、分区开关，以及 GENERAL、TEEN、MATURE 三种分级。私有、仅会员、未列出、ADULT 作品均排除。返回元数据，受限正文、用户个人资料和下载凭据不进入目录；读取不增加阅读量。pageSize 默认 20，上限 50，后续页沿用筛选和 nextPageToken。机器凭据仍受游客浏览、维护等站点政策约束。

## 媒体上传与访问

上传会话、分片许可、完成与取消继续使用版本化媒体资源；预览和下载统一调用
`POST /api/v1/media/{assetId}/grants`，提交 purpose 为 PREVIEW 或 DOWNLOAD。
服务端校验作品分级、对象权限和下载条件后返回短期许可。云端文件由客户端直接上传或读取；
本地文件才经应用传输。完整请求、原生客户端票据、格式检查字节预算、厂商扩展契约和迁移说明见
[存储接入和文件访问契约](storage.md)。

## 协议端点与上线

用户选择 QQ 登录时才执行 QQ OAuth。已向上游登记的 `GET /oauth/qq/callback`、支付渠道在途订单的 `GET/POST /api/commerce/payments/epay/notify` 保留唯一、固定的回调地址。已嵌入作品正文的 `GET /api/v1/media/{assetId}/content` 保持二进制、Range 和签名交付语义；获取许可和管理资产使用版本化资源。SockJS 握手为 `/api/ws`。这些入口均执行自己的协议，没有一组旧 JSON API 别名。

本次为直接切换。历史环境升级时先在备份副本验证 Flyway V135 至 V141。此次 HTTP 状态及响应调整不需要数据库迁移。发布时协调切换后端、Nuxt 和第一方客户端，确保客户端按新契约解析空正文。V137 只退役原生浏览器授权的临时授权码表；V138 将内置云存储的应用中转交付改为提供商预签名交付，不移动文件或修改对象 Key。部署前确认对应存储凭据、客户端 CORS 和默认上传位置符合 [存储契约](storage.md)。升级前已有浏览器的旧路径刷新 Cookie 可能需要重新登录。运维上回退应用需协同前后端版本；回到依赖临时授权码表的版本须使用相应的已核验恢复方案。部署过程不应对仍有流量的实例单独切换 JSON 协议。

```sh
mvn -B clean verify
mvn -B -Dtest=ApiContractInventoryTest -Dsurefire.failIfNoSpecifiedTests=false -Deuframe.api.update-contract=true test
```

第二条仅用于有意修改契约后的台账更新。正常构建将台账与 Spring MVC 映射、权限、公开操作及分组 OpenAPI 的成功状态码核对。两个仓库并排检出后，在后端运行 `node scripts/audit-api-callers.mjs`，可检查 Nuxt 调用的路径，并核对可静态解析的 HTTP 方法及响应类型。跨仓浏览器验证使用 `LiveBrowserSmokeIT` 和 `-Deuframe.frontend=前端仓库绝对路径`；`developer-api.spec.ts` 验证网站应用管理、外部凭据和独立无 Cookie 的原生登录客户端。

依赖真实后端的浏览器套件使用隔离数据库和消息服务，模拟 API 的页面套件独立运行。需要单独准备版务或审阅数据的场景可通过 `-Deuframe.browser-spec=forum-governance.spec.ts,content-review-regression.spec.ts` 选择。验证完整小说下载时提供实际的 Calibre 转换器，测试会检查导出文件的内容和格式。

QQ 官方协议核对、易支付通知约定及真实环境联调步骤见 [外部协议验证与联调](protocol-validation.md)。


## 资源命名与兼容边界

HTTP 路径使用小写资源名和明确的层级，不使用连字符拼接复合词。媒体统一为 /api/v1/media：
GET /{id}/content 返回文件，POST /{id}/grants 签发读取许可，/uploads 管理上传会话。
完整路径以 operations.tsv 为准，契约测试禁止同一处理器保留多个路径别名，并核对命名和授权策略。

V139 一次性迁移持久化媒体地址；V140 一次性将尚未发布的旧会话已读事件转换为水位回执。
切换前应暂停事件发布、处理完 RabbitMQ 中已投递的旧回执，再协调更新服务和前端，避免旧运行实例继续产生旧载荷。
旧内容分页游标、内容类型别名、无批次推荐点击接口和数组式会话已读回执均已退役。
推荐点击使用 /api/v1/recommendations/exposures，必须带服务端签发的 batchId 与作用范围。

历史迁移、已有用户的 WordPress 密码验证和原作品的外链数据不属于旧 API 协议；
它们不能因清理接口而删除。历史统计只供查询，新的推荐统计统一由批次验证后的曝光与点击写入。

本轮完整更名对照、扩展能力证据及迁移边界见 [资源命名与直接切换记录](naming.md)。

最新易支付 V2 配置和联调见 [支付接入](payment.md)，源码与真实数据副本检查见 [交叉审计](audit.md)。
