# API 资源命名与直接切换记录

HTTP API 静态路径段采用小写简洁资源名，用层级表达归属。连字符原本符合通行 URI 习惯，
本项目选择不使用它，以统一团队的命名偏好；动态 ID、业务键和标准文件名不受此约束。
Java 类型、数据库表与前端模块文件仍按各自开发规范命名。

存储能力由 ObjectStorageProviderFactory、StorageAdapterRegistry 和 Spring Boot 自动配置提供；
内置仅保留本地磁盘和 S3 兼容适配器。独立测试插件在未修改业务服务的情况下完成注册和授权交付，
用于持续验证扩展边界。未使用的 123 云盘实现及专属依赖已删除，作品中的普通网盘外链仍属于用户内容。

该次更名时台账包含 429 项方法/路径。现行契约见[操作台账](operations.tsv)。110 项操作更名，授权等级和方法权限与调整前一致。
旧推荐点击端点已移除，新点击按服务器签发的推荐批次和作用范围验证。
契约测试检查 Spring 实际映射、单一路径、命名规则、公开 API 清单及授权策略。

## 文件鉴权

媒体管理、上传、授权及字节读取均在 /api/v1/media 下。
grants 只描述某次读取许可；content 返回真实文件或授权后的存储/CDN 地址。
更改 URI 不改变归属、分级、发布状态、隐藏正文、会员条件、下载限制及速率限制。
第三方 catalog:read 不具备媒体授权能力。APP 本地票据只用于指定文件、用途及会话，
云端预签名在到期前可能继续有效，具体边界见 [存储契约](storage.md)。

V139 在同一事务更新持久媒体地址、引用提取函数和数据库约束，并推进缓存版本。
V140 将未发布的旧会话已读消息一次性转换为当前水位格式；不修改聊天消息或支付数据。
部署前处理完已投递到 RabbitMQ 的旧回执，并协调后端、前端和相关任务的切换。
当前仓库没有旧业务 API 路由别名或将旧响应改装成新响应的中间层。

已执行的 Flyway 历史脚本不重写；迁入账号的密码校验、历史订单与统计、原作品外链继续按业务处理。
这些是已有业务数据的读取和迁移，不构成旧 API 入口。
旧分页游标、内容类型别名、无批次点击上报、数组式会话已读回执与无随机数网关下载签名均不再接受。

## 路径对照

以下为发布核对用的静态清单，不被运行时加载，也不提供旧路径转发。

| 原路径 | 当前唯一路径 |
| :-- | :-- |
| `/api/content/media-assets/{assetId}/content` | `/api/v1/media/{assetId}/content` |
| `/api/v1/admin/commerce/after-sales` | `/api/v1/admin/commerce/claims` |
| `/api/v1/admin/commerce/after-sales/{afterSaleId}` | `/api/v1/admin/commerce/claims/{afterSaleId}` |
| `/api/v1/admin/commerce/after-sales/{afterSaleId}/deny` | `/api/v1/admin/commerce/claims/{afterSaleId}/deny` |
| `/api/v1/admin/commerce/after-sales/{afterSaleId}/retry-refund` | `/api/v1/admin/commerce/claims/{afterSaleId}/refund/retry` |
| `/api/v1/admin/commerce/after-sales/{afterSaleId}/uphold` | `/api/v1/admin/commerce/claims/{afterSaleId}/uphold` |
| `/api/v1/admin/commerce/merchant-applications` | `/api/v1/admin/commerce/merchants/applications` |
| `/api/v1/admin/commerce/merchant-applications/{applicationId}` | `/api/v1/admin/commerce/merchants/applications/{applicationId}` |
| `/api/v1/admin/commerce/merchant-applications/{applicationId}/approve` | `/api/v1/admin/commerce/merchants/applications/{applicationId}/approve` |
| `/api/v1/admin/commerce/merchant-applications/{applicationId}/reject` | `/api/v1/admin/commerce/merchants/applications/{applicationId}/reject` |
| `/api/v1/admin/commerce/orders/refunds-due` | `/api/v1/admin/commerce/orders/refunds/pending` |
| `/api/v1/admin/commerce/refunds/unapplied-payments/{payNo}` | `/api/v1/admin/commerce/refunds/payments/{payNo}` |
| `/api/v1/admin/content-pass-plans` | `/api/v1/admin/passes/plans` |
| `/api/v1/admin/content-pass-plans/{planId}` | `/api/v1/admin/passes/plans/{planId}` |
| `/api/v1/admin/content/hero-picks` | `/api/v1/admin/content/highlights` |
| `/api/v1/admin/content/review-queue` | `/api/v1/admin/content/reviews` |
| `/api/v1/admin/content/{id}/editor-recommendation` | `/api/v1/admin/content/{id}/recommendation` |
| `/api/v1/admin/content/{id}/review-detail` | `/api/v1/admin/content/{id}/review` |
| `/api/v1/admin/content/{id}/take-down` | `/api/v1/admin/content/{id}/withdraw` |
| `/api/v1/admin/forum/board-categories` | `/api/v1/admin/forum/categories` |
| `/api/v1/admin/forum/board-categories/{id}` | `/api/v1/admin/forum/categories/{id}` |
| `/api/v1/admin/forum/moderator-applications` | `/api/v1/admin/forum/moderators/applications` |
| `/api/v1/admin/forum/moderator-applications/{id}/approve` | `/api/v1/admin/forum/moderators/applications/{id}/approve` |
| `/api/v1/admin/forum/moderator-applications/{id}/reject` | `/api/v1/admin/forum/moderators/applications/{id}/reject` |
| `/api/v1/admin/recommendation/interest-options` | `/api/v1/admin/recommendation/interests` |
| `/api/v1/admin/system/storage/delivery-modes` | `/api/v1/admin/system/storage/delivery` |
| `/api/v1/admin/system/upload-policy/catalog` | `/api/v1/admin/system/uploads/policy/catalog` |
| `/api/v1/admin/users/{id}/content-access-pass` | `/api/v1/admin/users/{id}/pass` |
| `/api/v1/auth/password-reset` | `/api/v1/auth/password/reset` |
| `/api/v1/auth/password-reset/email-code` | `/api/v1/auth/password/reset/code` |
| `/api/v1/auth/register/email-code` | `/api/v1/auth/register/code` |
| `/api/v1/auth/ws-ticket` | `/api/v1/auth/socket/ticket` |
| `/api/v1/commerce/after-sales` | `/api/v1/commerce/claims` |
| `/api/v1/commerce/after-sales/{afterSaleId}` | `/api/v1/commerce/claims/{afterSaleId}` |
| `/api/v1/commerce/after-sales/{afterSaleId}/escalate` | `/api/v1/commerce/claims/{afterSaleId}/escalate` |
| `/api/v1/commerce/after-sales/{afterSaleId}/return-shipment` | `/api/v1/commerce/claims/{afterSaleId}/shipment` |
| `/api/v1/commerce/after-sales/{afterSaleId}/withdraw` | `/api/v1/commerce/claims/{afterSaleId}/withdraw` |
| `/api/v1/commerce/merchant-applications` | `/api/v1/commerce/merchants/applications` |
| `/api/v1/commerce/merchant-applications/mine` | `/api/v1/commerce/merchants/applications/mine` |
| `/api/v1/commerce/merchant-applications/{applicationId}/withdraw` | `/api/v1/commerce/merchants/applications/{applicationId}/withdraw` |
| `/api/v1/commerce/merchant/after-sales` | `/api/v1/commerce/merchant/claims` |
| `/api/v1/commerce/merchant/after-sales/{afterSaleId}` | `/api/v1/commerce/merchant/claims/{afterSaleId}` |
| `/api/v1/commerce/merchant/after-sales/{afterSaleId}/approve` | `/api/v1/commerce/merchant/claims/{afterSaleId}/approve` |
| `/api/v1/commerce/merchant/after-sales/{afterSaleId}/receive-return` | `/api/v1/commerce/merchant/claims/{afterSaleId}/receipt` |
| `/api/v1/commerce/merchant/after-sales/{afterSaleId}/reject` | `/api/v1/commerce/merchant/claims/{afterSaleId}/reject` |
| `/api/v1/commerce/merchant/orders/{orderId}/after-sales` | `/api/v1/commerce/merchant/orders/{orderId}/claims` |
| `/api/v1/commerce/merchant/payout-account` | `/api/v1/commerce/merchant/payout` |
| `/api/v1/commerce/merchant/return-address` | `/api/v1/commerce/merchant/returns/address` |
| `/api/v1/commerce/merchant/shipping-policy` | `/api/v1/commerce/merchant/shipping` |
| `/api/v1/commerce/merchant/spend-discount` | `/api/v1/commerce/merchant/discount` |
| `/api/v1/commerce/orders/{orderId}/after-sales` | `/api/v1/commerce/orders/{orderId}/claims` |
| `/api/v1/commerce/orders/{orderId}/confirm-receipt` | `/api/v1/commerce/orders/{orderId}/receipt` |
| `/api/v1/commerce/orders/{orderId}/sync-payment` | `/api/v1/commerce/orders/{orderId}/payment/sync` |
| `/api/v1/commerce/payments/wallet-recharge` | `/api/v1/commerce/payments/recharges` |
| `/api/v1/commerce/payments/wallet-recharge/{payNo}/sync` | `/api/v1/commerce/payments/recharges/{payNo}/sync` |
| `/api/v1/commerce/product-favorites` | `/api/v1/commerce/favorites` |
| `/api/v1/commerce/product-favorites/contains` | `/api/v1/commerce/favorites/contains` |
| `/api/v1/commerce/product-favorites/{productId}` | `/api/v1/commerce/favorites/{productId}` |
| `/api/v1/commerce/storefront/products/{productId}/evaluation-summary` | `/api/v1/commerce/storefront/products/{productId}/evaluations/summary` |
| `/api/v1/content/game-download-links/{linkId}` | `/api/v1/content/games/links/{linkId}` |
| `/api/v1/content/media-assets` | `/api/v1/media` |
| `/api/v1/content/media-assets/lookup` | `/api/v1/media/lookup` |
| `/api/v1/content/media-assets/{assetId}` | `/api/v1/media/{assetId}` |
| `/api/v1/content/media-assets/{assetId}/access-grants` | `/api/v1/media/{assetId}/grants` |
| `/api/v1/content/media-session` | `/api/v1/media/session` |
| `/api/v1/content/media-upload-sessions` | `/api/v1/media/uploads` |
| `/api/v1/content/media-upload-sessions/{sessionId}` | `/api/v1/media/uploads/{sessionId}` |
| `/api/v1/content/media-upload-sessions/{sessionId}/complete` | `/api/v1/media/uploads/{sessionId}/complete` |
| `/api/v1/content/media-upload-sessions/{sessionId}/parts` | `/api/v1/media/uploads/{sessionId}/parts` |
| `/api/v1/content/media-upload-sessions/{sessionId}/parts/{partNumber}` | `/api/v1/media/uploads/{sessionId}/parts/{partNumber}` |
| `/api/v1/content/media-upload-sessions/{sessionId}/parts/{partNumber}/authorization` | `/api/v1/media/uploads/{sessionId}/parts/{partNumber}/authorization` |
| `/api/v1/content/video-episodes/{episodeId}/danmaku` | `/api/v1/content/videos/episodes/{episodeId}/danmaku` |
| `/api/v1/content/video-episodes/{episodeId}/watching` | `/api/v1/content/videos/episodes/{episodeId}/watching` |
| `/api/v1/feed/following/suggested-creators` | `/api/v1/feed/following/suggestions` |
| `/api/v1/me/content-pass` | `/api/v1/me/pass` |
| `/api/v1/me/content-pass/purchases` | `/api/v1/me/pass/purchases` |
| `/api/v1/me/favorite-topics/{topicId}` | `/api/v1/me/favorites/topics/{topicId}` |
| `/api/v1/messages/notifications/read-all` | `/api/v1/messages/notifications/read` |
| `/api/v1/messages/notifications/unread-count` | `/api/v1/messages/notifications/unread` |
| `/api/v1/messages/unread-total` | `/api/v1/messages/unread` |
| `/api/v1/recommendations/feedback-targets/{articleId}` | `/api/v1/recommendations/targets/{articleId}` |
| `/api/v1/recommendations/interest-profile` | `/api/v1/recommendations/profile` |
| `/api/v1/recommendations/privacy-setting` | `/api/v1/recommendations/privacy` |
| `/api/v1/system/storage/browser-origins` | `/api/v1/system/storage/origins` |
| `/api/v1/view-history` | `/api/v1/me/history` |
| `/api/v1/view-history/{articleId}` | `/api/v1/me/history/{articleId}` |

旧 POST /api/v1/recommendations/clicks 已删除，使用 /api/v1/recommendations/exposures 的批次上报契约。


## 验证结果

后端最终报告 2,594 项通过、5 项条件跳过，前端 3,359 项通过；
类型检查、Lint、构建、429 项端点台账以及 52 项桌面/手机浏览器场景通过。
全量回归中的旧支付测试路径已修正并经定向 verify 复验，详细过程见 [协议验证记录](protocol-validation.md)。
所有迁移仅在隔离测试数据库运行；实际部署需协调前后端和在途消息处理。
