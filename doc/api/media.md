# 媒体上传、交付与恢复

业务内容引用稳定的资产 ID。资产和未完成的上传会话持有存储位置代码及对象键。更换默认位置只影响新上传。已投入使用的位置要保留原有桶、endpoint、本地根目录及有效的读取配置。新增厂商通过 `ObjectStorageProviderFactory` 注册，声明上传、范围读取、删除和交付能力。[存储契约](../../euframe-storage-contract) · [内置适配器](../../euframe-storage-adapter)

## 上传

`POST /api/v1/media/uploads` 发起会话。对象所有者可查询会话及已完成分片，按会话返回的策略上传，再调用 `POST /api/v1/media/uploads/{sessionId}/complete`。取消使用 `DELETE /api/v1/media/uploads/{sessionId}`。重试保留会话、分片号和幂等键。[各分片操作与返回状态](operations.tsv)

| 路径 | 字节与校验 |
| --- | --- |
| 本地磁盘 `PROXY_MULTIPART` | 后端接收分片并写入本地暂存区，完成时读取文件校验格式和摘要。 |
| S3 兼容存储 `DIRECT_MULTIPART` | 浏览器领取分片许可，按长度直传存储端。完成后由后端 HEAD 核实大小，再对确定的对象版本进行有界范围读取。二进制格式样本最多 4 KiB，站内图片尺寸检查最多 4 MiB，受支持的文本附件按 4 MiB 上限完整检查。 |

断点续传 TTL 由 `APP_CONTENT_MEDIA_UPLOAD_SESSION_TTL` 配置。会话完成、确认、清理通过 `content.media_upload_work` 的持久任务、租约和重试处理。分片进行中的短租约记录在 `content.media_upload_part_lease`。数据库短事务负责认领和写回，远端操作在事务外执行。恢复时核对对象身份、资产登记和仍有效的租约。

## 论坛修订图片

`GET /api/v1/admin/forum/topics/{id}/media` 仅供有后台修订权限的编辑和管理员使用。默认 `scope=SELF` 查询操作者本人的公开图片，`scope=TOPIC` 查询该帖已引用的公开图片。两者均仅返回已就绪、可预览的图片，支持文件名 `keyword`、游标 `cursor` 和每页数量 `size`（默认 30，范围 1 至 100）。切换帖子、操作者、范围或关键词时应重置游标。

封面和正文保存稳定的 `/api/v1/media/{assetId}/content` 地址。修订可沿用原帖图片，新增的站内图片须属于操作者且已公开可读。保存时服务端在同一事务内复核新增图片并更新引用记录。

## 访问许可

`POST /api/v1/media/{assetId}/grants` 接受 `{"purpose":"PREVIEW"}` 或 `{"purpose":"DOWNLOAD","articleId":"作品ID"}`。作品标识用作可选的下载上下文。服务端核验会话、来源、所有权、作品状态、阅读条件以及后台可配置的预览与下载分档限流阈值。稳定的 `GET /api/v1/media/{assetId}/content` 地址可保存在正文中。

许可的 `data` 包含 `url`、`expiresAt`、`method`、`headers` 和 `credentials`。客户端只向指定地址发送许可要求的头和凭据。在播放进度处续读或重新下载时，过期许可要重新申请。登录 Bearer、短期签名和媒体会话 Cookie 都按凭据处理。

| 交付方式 | 客户端行为 |
| --- | --- |
| `application-stream` | 具有本地字节能力的位置直接支持 GET、HEAD 与 Range。原生客户端通过单资产短期票据读取本地文件，每次访问继续核验会话及权限。 |
| `provider-presign` | 使用短期存储商签名 URL 直接读取。已发出的凭据有各自的剩余有效期。 |
| `worker-gateway` | 同域官网浏览器使用绑定 `euframe_media` 媒体会话的 `SESSION` 短期许可（`credentials: "include"`）；已认证开放 API `Bearer` 客户端及后端显式白名单内的无共享 Cookie 站点来源（如预览环境联调源）使用更短有效期的 `OPEN` 短期许可（`credentials: "omit"`）。附件许可在有效期内支持有界断点续传与多线程 `Range` 分片，超出租约上限或过期后需申请新许可。 |

资产删除先在同一事务核对所有者和作品、修订稿及站内引用，标记删除并登记 `content.media_asset_deletion`。工作进程异步回收对象，失败后退避重试。外链只移除站内登记。重命名更新显示名称，共享文件与存储键保持稳定。

## 厂商联测

常规 S3 回归使用隔离 MinIO。核对实际厂商的兼容性时，可在 `euframe-storage-adapter` 的测试类路径运行 [S3ProviderSmokeTestMain](../../euframe-storage-adapter/src/test/java/com/eypasoft/euframe/objectstorage/s3/S3ProviderSmokeTestMain.java)。该进程从环境读取 `APP_CONTENT_S3_ENDPOINT`、`APP_CONTENT_S3_BUCKET`、`APP_CONTENT_S3_ACCESS_KEY_ID` 和 `APP_CONTENT_S3_SECRET_ACCESS_KEY`，可选的 `APP_CONTENT_S3_REGION` 默认 `auto`。指定验收桶并为 `euframe-smoke/` 前缀授予测试所需的分片上传、读取和删除权限。工具使用随机对象键，结束时清理本次分片和对象。
