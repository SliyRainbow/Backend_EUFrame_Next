# Cloudflare R2 媒体网关

Worker 负责验证短期媒体许可、核销下载和从私有 R2 交付字节。路由、桶、绑定和开关以 [wrangler.toml](../../infrastructure/cloudflare/media-gateway/wrangler.toml) 为准；后端和浏览器使用[媒体契约](../api/media.md)。

## 部署边界

仓库模板以 `file.eqmemory.cn` 为主域，覆盖该主机的全部路径。Worker 仅交付允许前缀 `uploads/` 和 `content/` 的对象。`cdn.eqmemory.cn/v2/o/*` 用于已有网关入口。实际目标环境核对 DNS、Worker Route、WAF、R2 绑定 `MEDIA_BUCKET` 和 Durable Object `MEDIA_DOWNLOADS`。R2 managed public domain 保持关闭，公开访问统一经过鉴权路由。

站点后台的存储位置配置交付域名、audience、密钥编号和密钥。Worker 的 `MEDIA_GATEWAY_AUDIENCE`、`MEDIA_GATEWAY_TOKEN_KID` 和密钥与签发端对应。Worker secret `MEDIA_GATEWAY_TOKEN_SECRET` 使用至少 32 字节随机数据的标准 Base64。轮换时先让 Worker 接受新旧两个编号，再切换签发端，覆盖最长许可有效期后退役旧编号和旧密钥。`MEDIA_ALLOWED_ORIGINS` 维护实际站点来源。

## 交付与缓存

网页通过站内授权后使用绑定 HttpOnly 媒体会话 `euframe_media` 的链接。站点和网关需满足 Cookie 域与 HTTPS 要求。Worker 校验签名、到期时间、用途、会话及来源后处理 HEAD、GET、Range、If-Range 和 If-None-Match。后端签发协议和 Worker 验证器有共享测试向量。

内嵌媒体允许重复读取；附件许可包含独立随机编号，`MediaDownload` 在开始交付时原子核销。HEAD、对象不存在或鉴权失败不消耗下载许可。重启下载重新申请。当前模板的内嵌许可上限为 8 小时，附件许可上限为 1 小时，实际签发时间随内容类型及访问范围缩短。

原生缓存通过同区子请求读取 R2 的规范对象路径，缓存键按对象组织。缓存来源不传用户 Cookie 或签名参数，外层 Worker 每次先完成鉴权。配置仅 R2 binding 时使用 Cache API 处理适用的小对象。WAF 位于 Worker 之前，需要同时覆盖外部访问和受信的同区子请求。

仓库模板的 `MEDIA_DEVELOPMENT_ENABLED` 为 `true`，`MEDIA_DEVELOPMENT_ORIGIN` 为 `http://localhost:3600`。该精确来源是本地预览例外，网关仍校验签名、对象范围、有效期和下载核销。部署时核对目标环境的实际开关，结束本地联调后关闭例外。R2 直传上传的 CORS 单独配置。

## 验证

以下命令在仓库的 `infrastructure/cloudflare/media-gateway` 目录执行。

```sh
npm ci
npm test
npm run check
```

`check` 做打包预检。发布时由具备目标 Worker 和 R2 权限的身份执行 `npx wrangler deploy` 并核对实际路由与绑定。验收覆盖图片、音视频拖动、字幕与歌词、一次性附件下载、换会话及到期重领。
