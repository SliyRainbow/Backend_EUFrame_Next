# 私有 R2 媒体网关（file.eqmemory.cn）

媒体域名 → Cloudflare Worker → 私有 R2 对象。常规授权绑定浏览器媒体会话、有效期与用途，
同时检查请求来源；单独复制地址不会获得对应浏览器的会话 Cookie。

仓库 `wrangler.toml` 声明 Worker `euframenextfileauthentication`、桶 `eypabucket` 与
覆盖整个主机的 Route `file.eqmemory.cn/*`。该模式要求域名绑定 R2 原点，并由 fail-closed Route
先做鉴权，只交付 `uploads/` 与 `content/` 下的对象；`cdn.eqmemory.cn/v2/o/*` 仅兼容旧授权。
实际线上版本、绑定、WAF 与路由须从目标环境核验，本说明不作为历史部署完成记录。

## 一次访问怎么走

1. 页面、正文和缓存的视图里只放站内地址 `/api/content/media-assets/{id}/content`。
2. 后端（`MediaAssetContentController`）先按 Fetch Metadata 拒掉直接打开、别的网站和工具，再判这个人能不能看
   （作品状态、分级与内容通行证，见 `MediaAssetAccessReader`；公开素材见 V95 的 `publicly_readable`）。
3. 能看就 307 到网关链接。链接绑定这个浏览器的媒体会话 cookie `euframe_media`（HttpOnly、SameSite=Lax，
   Domain 由后台推出：站点设置里的站点地址与网关地址共有的上级域，站点 `eqmemory.cn`、网关 `file.eqmemory.cn`
   就是 `eqmemory.cn`，网关子域名能收到）。没有会话的浏览器在这里领一个；服务端渲染第一页时
   前端插件 `media-session.server.ts` 会先替它领好，免得首屏几十张图各领各的。
4. 部署环境若配置 Cloudflare WAF，规则应与 Worker 保持一致（WAF 在 Worker 之前执行）：
   只放行 `GET`/`HEAD`/`OPTIONS`、路径以 `/v2/o/` 开头、`Sec-Fetch-Site` 是 `same-origin`/`same-site`（不带 Fetch
   Metadata 的旧浏览器要有本站 Referer）的请求，其余直接 403。可信的同 zone Worker 原生缓存子请求通过
   `cf.worker.upstream_zone` 区分，不依赖客户端可填写的 `CF-Worker` Header；外部原始对象请求仍被拒绝。
5. Worker 依次核对：签名与有效期、对象键前缀、会话绑定、Fetch Metadata，全过才交付字节（支持 HEAD、Range、
   If-Range、If-None-Match）。当前配置通过 `file.eqmemory.cn` 自身的 R2 原生域名读取规范对象路径，使用原生 CDN
   缓存；同 zone 子请求绕过 Route 抵达 R2 原点。子请求不携带 Cookie、签名、用户信息或浏览器的 Cache-Control，
   不按用户拆散文件缓存。整个主机必须始终由 fail-closed Route 保护，R2 的 managed public domain 保持关闭。
   新站的数据入口及缓存原点均不依赖 WordPress 的 `cdn.eqmemory.cn`。
   未配置原生缓存来源时才回退到 R2 binding + Cache API（默认缓存不超过 16 MiB 的完整对象）。

下载走另一条路：`/api/content/media-assets/{id}/download-url` 要登录，并受 `DownloadRateGuard` 限流
（阈值在后台下载策略里配，持有内容通行证的人用更宽的一档），拿到的是 30 分钟内可启动一次传输的附件链接。
每次授权含独立的 128 位随机编号；Worker 在交付前用 `MediaDownload` Durable Object 原子核销，同一链接并发或重复
使用返回 409。HEAD、404 和未通过鉴权的请求不消耗授权。传输开始后不按文件分块查询状态、不人为限速。
一次授权对应一次 GET（包含一次 Range GET）；断线续传或重新下载须回网站重新领取授权，并计入次数/频率限制。
在线播放不调用下载 Durable Object。压缩包等非预览类型不能通过 inline 链接绕过下载入口。

## 链接格式（v2）

```
/v2/o/<base64url(对象键)>?b=<会话绑定>&e=<过期时间(秒)>&k=<密钥编号>&s=<签名>
附件另加 d=1、n=<base64url(文件名)> 与 j=<128 位随机编号的 base64url>
```

- `b` = base64url(SHA-256(`"EUFRAME-MEDIA-SESSION-V1\n"` + cookie 值))：链接只认持有这个 cookie 的浏览器。
- `s` = base64url(HMAC-SHA256(密钥, 签名串))，签名串是以换行连接的
  `EUFRAME-MEDIA-V2`、audience、路径、过期时间、`b`、`inline`/`attachment`、文件名（inline 为空）。
  新附件使用 `EUFRAME-MEDIA-DOWNLOAD-V3`，并在签名串末尾追加 `j`；编号也不能修改或去除。
- 查询参数必须恰好是这几个、各出现一次；base64url 必须是规范写法。后端 `WorkerGatewaySigner` 与
  `src/token.js` 必须逐字节一致，`test/token.test.js` 与 `WorkerGatewaySignerTest` 共用同一组向量。

有效期（后端签发，按时间片取整，同一时段内同一浏览器拿到的是同一个链接，浏览器缓存因此有效）：

| 用途 | 有效期 | Worker 上限 |
| --- | --- | --- |
| 任何人都能看的图片与文字（已发布的全年龄作品、公开素材） | 6–7 小时，每小时换一次地址 | `MEDIA_INLINE_MAX_TTL_SECONDS` = 8 小时 |
| 音频、视频（播放器会断续拉取） | 6–7 小时，每小时换一次地址 | 同上 |
| 草稿、分级作品的图片与文字 | 20–30 分钟，每 10 分钟换一次地址（通行证过期、作品下架后很快失效） | 同上 |
| 附件下载 | 30 分钟 | `MEDIA_DOWNLOAD_MAX_TTL_SECONDS` = 1 小时 |

浏览器缓存：内嵌 `private, max-age` 不超过链接剩余时间也不超过 1 小时，并 `Vary: Sec-Fetch-Dest`
（缓存的图片不会回答同一链接的直接打开）；附件 `no-store`。

## 什么会被拒

| 情形 | 拒在哪 |
| --- | --- |
| 复制链接发给别人、换浏览器、无痕窗口 | Worker：没有对应的会话 cookie（403 `session`） |
| 在地址栏直接打开（站内地址或网关链接） | 后端与 Worker：`Sec-Fetch-Site: none`（403） |
| 别的网站嵌入或请求 | `Sec-Fetch-Site: cross-site`，或 Origin 不在 `MEDIA_ALLOWED_ORIGINS`（403） |
| curl、下载器等不带浏览器元数据的工具 | 既没有 Fetch Metadata，也没有本站的 Origin/Referer（403） |
| 改链接里的对象键、过期时间、文件名、绑定 | 签名不符（403 `token`） |
| 过期链接、签发超长有效期 | 403 `expired` / `token` |
| `uploads/` 和 `content/` 以外的对象 | 403 `scope` |
| 内嵌链接当下载用、下载链接当内嵌用 | Fetch Metadata 的目的地不符（403 `embedding`） |

做不到的事：这不是 DRM。能看到的东西，本人总能截图、用开发者工具把字节导出来；把自己的 cookie 连同链接一起
交给别人，对方也能在链接过期前取到。网关保证的是「拿到地址的人用不了」，倒卖要付出的代价从复制一行字变成持续
导出文件。另外，分享卡片与搜索引擎的爬虫取不到受保护的图片（它们都是不带会话的工具）。

## 配置与密钥

分工：部署、换密钥、改允许来源、WAF 规则、看用量都在 Cloudflare 面板（或本目录的 wrangler）里做；EUFrame 后台
只管接入——在「存储位置」里填交付地址、密钥编号与密钥。后台不代管 Cloudflare，免得程序臃肿、权限外溢。

`wrangler.toml` 里的变量：

| 变量 | 当前值 | 作用 |
| --- | --- | --- |
| `MEDIA_GATEWAY_AUDIENCE` | `file.eqmemory.cn` | 当前主入口，与后端位置的 `workerGatewayAudience` 一致 |
| `MEDIA_GATEWAY_ALTERNATE_AUDIENCES` | `cdn.eqmemory.cn` | 仅兼容临时切换期间已签发的旧链接；实际主机名仍独立参与签名 |
| `MEDIA_GATEWAY_TOKEN_KID` | `k1` | 当前密钥编号，与后端 `workerGatewayKeyId` 一致 |
| `MEDIA_KEY_PREFIXES` | `uploads/,content/` | 只交付旧站文件与新直传文件，不论后端签了什么 |
| `MEDIA_ALLOWED_ORIGINS` | `https://eqmemory.cn,https://next.eqmemory.cn,https://nextdev.eqmemory.cn` | 允许带 cookie 读取文件的站点（字幕、歌词），也是旧浏览器的来源核对 |
| `MEDIA_DEVELOPMENT_ORIGIN` | `http://localhost:3600` | 开发例外的精确 HTTP localhost origin；不加入常规来源白名单 |
| `MEDIA_DEVELOPMENT_ENABLED` | `true` | 开发期间持续启用，设为字符串 `false` 并部署后关闭；不自动到期 |
| `MEDIA_SESSION_COOKIE` | `euframe_media` | 会话 cookie 名 |
| `MEDIA_INLINE_MAX_TTL_SECONDS` / `MEDIA_DOWNLOAD_MAX_TTL_SECONDS` | 28800 / 3600 | 有效期上限 |
| `MEDIA_CACHE_MAX_BYTES` | 16777216 | 边缘缓存的对象大小上限 |
| `MEDIA_NATIVE_CACHE_HOST` | `file.eqmemory.cn` | 独立的 R2 原生缓存域名，由 fail-closed Worker Route 完整保护；不是 Worker Custom Domain |
| `MEDIA_NATIVE_CACHE_MODE` | `route` | 同域 R2 原点通过 Worker Route 保护时显式启用；Custom Domain 自回源仍被拒绝 |
| `MEDIA_REQUIRE_DOWNLOAD_NONCE` | `false` | 兼容尚未过期的旧链接和旧开发进程；所有附件仍须单次核销。所有后端升级后可设 true 拒绝无编号附件 |

`MEDIA_DOWNLOADS` 绑定 `MediaDownload`，使用 SQLite Durable Objects。`download-admission-v1` 是首次 migration tag，
不要在更新或回退时重新创建生产命名空间。Cache API / CDN 缓存命中不会跳过鉴权或下载核销。

密钥 `MEDIA_GATEWAY_TOKEN_SECRET` 用 `npx wrangler secret put MEDIA_GATEWAY_TOKEN_SECRET` 写入，是标准 Base64 的
至少 32 个随机字节。同一个值由管理员填进后台「存储位置」→「交付设置 · 媒体网关」的 Worker Token Secret，
加密存进 `encrypted_secrets`。Worker 与后台的值必须一致；无需再为每个位置增加后端环境变量。
网关的域名、密钥编号与密钥属于交付方式。不要把密钥写进文档、迁移或前端。

换密钥：生成新值，Worker 上把旧的编号与值挪到 `MEDIA_GATEWAY_PREVIOUS_TOKEN_KID`（变量）与
`MEDIA_GATEWAY_PREVIOUS_TOKEN_SECRET`（secret），新值写进 `MEDIA_GATEWAY_TOKEN_SECRET` 并把
`MEDIA_GATEWAY_TOKEN_KID` 改成新编号，部署；再在后台把位置的密钥编号与密钥换成新的。旧链接最多 8 小时后全部过期，
之后删掉两项 PREVIOUS。

## 后端与前端要配的

R2 与其他 S3 兼容存储共用一个 `s3` 适配器；导入文件与新上传使用对应存储位置的连接、凭据与交付规则。
采用 `DIRECT_MULTIPART` 时浏览器向 R2 S3 API 直传分片。使用本目录配置的环境，交付地址为 `https://file.eqmemory.cn`；
`local` 仍是可独立配置的通用本地存储。凭据只加密存放在各环境数据库，前端只得到短期的分片 PUT 授权。
R2 CORS 需允许生产 origin 和 HTTPS 开发站 `https://nextdev.eqmemory.cn` 的 PUT，并暴露 ETag；页面 CSP 来源随位置自动更新。

数据库迁移 V100 将 `provider_upload_id` 扩为 text：R2 的实际 UploadId 可能超过 255 字符，不能截断。
确认二进制作品时，后端核对对象大小并携带 `If-Match` 有界读取文件头；站内图片另检查尺寸。
字幕、歌词等文本仍执行有界全文 UTF-8/格式检查。不提供病毒扫描配置。具体上限和失败语义见[后端上传说明](../../../README.md#上传策略与轻量确认)。

- R2 存储位置使用 `s3` 适配器，交付方式 `worker-gateway`，交付地址及 Audience 生产均为 `file.eqmemory.cn`。
  `file.eqmemory.cn` 必须先绑定 R2，再由 `file.eqmemory.cn/*` 的 fail-closed Route 全域保护；不能重新部署成 Worker Custom Domain。
  `cdn.eqmemory.cn/v2/o/*` 仅兼容临时 CDN 阶段签发的链接，仍由同一 Next Worker 处理；新链接与缓存原点均使用 file。
  WordPress 的 v3、会话、下载及原始路径保护仍走原有 Worker。更换入口需同步修改后台网关地址与 Audience。
  本地开发通过受信任的 HTTPS 子域名访问（本部署为 `nextdev.eqmemory.cn`）时，与生产使用相同的网关域名与会话规则。
  需要直接使用 `http://localhost:3600` 时，使用下文的开发开关。
  前端不再提供媒体字节转发入口，网关地址不接受站内路径；开发与生产均由浏览器直连 Cloudflare。
- V101 移除历史 `r2-binding` 类型：没有凭据且没有任何引用的占位配置会删除；其余原位置保留位置代码、
  资产引用与加密凭据，改用 `s3`。若此前没有配置 S3 连接，可在后台补齐 Endpoint 与访问凭据；已有的桶名不能直接替换。
  同一个物理桶的重复配置可以在核对对象身份、交付规则和引用冲突后合并；这不是搬迁 R2 对象，也不会改资产 ID。
- 生产两层 Nginx 的旧 `/media/` 使用本目录 `nginx-legacy-media-redirect.conf`：只补齐旧媒体 Cookie 的共享域并 307
  到 `file.eqmemory.cn`，不代理文件字节。这样旧浏览器缓存的跳转地址也不会使文件流量绕回家中服务器或 FRP。
  文件中是固定域名 `eqmemory.cn`，部署到其他域名时必须同步调整；它只处理媒体 Cookie，不修改登录 Cookie。
- 会话 cookie 的域不用配：由站点设置里的站点地址和网关地址推出。保存网关位置时，地址若是独立主机，必须和站点
  地址同属一个上级域名，否则后台直接拒绝；沿用媒体会话鉴权的开发站同样需要符合这个条件的 HTTPS 域名。
- 后端「站点基本设置」的 `siteUrl` 也必须是真实线上地址（当前 `https://next.eqmemory.cn`）；只配置 Nuxt 的站点地址
  不够。旧 host-only cookie 会保留原会话值，改为共享域并删除 host-only 副本，避免双 cookie 导致网关拒绝。
- 前端不用配：字幕和歌词用 fetch 读取，跳到网关后受 CSP 的 connect-src 管。前端服务端每分钟向后端要一次浏览器
  要直连的存储来源（`GET /api/system/storage/browser-origins`，由启用的存储位置推出：网关的交付地址、S3 的
  endpoint），补进每个页面的 CSP；后台改了交付地址，一分钟内的新页面就带上。
- 新站点域名要同时加进 `MEDIA_ALLOWED_ORIGINS`（Worker）与后端的 `app.security.allowed-origins`。

本地存储仍经应用服务器交付，不会因为 R2 网关直连而自动搬入 R2。其附件下载也通过 `/download-url` 的同一限流入口，
签发绑定资产与媒体会话、有效五分钟的 Redis 单次票据；直接修改 content 的 disposition 不能绕过下载治理。
以后新增的 `provider-presign` 位置采用提供商的 bearer URL，不具备本媒体网关的会话绑定和单次核销保证；需要这些限制的
资源应使用受控交付方式。

## 允许 localhost 开发，结束时手动关闭

适用于只运行 Nuxt、连接现有后端的开发者。`localhost` 无法接收 `eqmemory.cn` 域的媒体 Cookie，
仅增加 CORS 来源不能解决会话绑定失败。开发例外限定精确来源，并由显式开关控制，
仅豁免匹配请求的媒体 Cookie 绑定及 same-site 嵌入限制。后端仍负责签发前的资源权限检查；Worker
继续校验签名、对象范围、有效期、用途及下载核销。持有有效签名链接的开发请求可以不带原媒体 Cookie。

`MEDIA_DEVELOPMENT_ENABLED` 必须为字符串 `true`，并配置有效的 `MEDIA_DEVELOPMENT_ORIGIN`；
关闭开关、配置无效或来源冲突均不启用例外。开关不会自动到期，但每条资源链接仍按其签名有效期到期。
来源必须是精确的 HTTP localhost origin，例如 `http://localhost:3600`；不自动包括 `127.0.0.1`、其他端口或域名。
请求有 Origin 时必须精确匹配；Referer 同时存在时也须属于该来源。没有 Origin 的图片请求通过 Referer 校验，
缺少两者及 `Origin: null` 均不匹配。不绑定出口 IP，以支持开发网络的动态地址。

来源头不代表开发者身份，非浏览器客户端可以伪造。例外生效期间，持有有效签名链接且能构造该来源的请求
无需原媒体 Cookie；该例外不区分具体开发者。开发结束时按以下步骤关闭。

启用步骤：

1. 备份线上 Worker 代码、设置和媒体 WAF 规则。
2. 设置 `MEDIA_DEVELOPMENT_ENABLED="true"`、`MEDIA_DEVELOPMENT_ORIGIN="http://localhost:3600"`，
   保留所有现有绑定、密钥、配置和 Durable Object 状态。旧的 `MEDIA_DEVELOPMENT_EXPIRES_AT` 已退役，应移除。
3. 为现有媒体 WAF 规则增加同范围的例外。保留原表达式，仅追加 `and not (<开发条件>)`；开发条件须同时包含
   `file.eqmemory.cn`、`GET/HEAD/OPTIONS`、`/v2/o/` 路径前缀和精确来源匹配。Origin 与 Referer 同时存在时不能冲突；
   没有 Origin 时须由 Referer 匹配。原有 localhost 例外里的时间条件应移除，不能关闭整条规则或跳过全部 WAF。
4. 验证图片、视频、字幕、Range 和下载，以及来源不匹配、关闭开关、无效签名及生产访问。

**关闭方法：**在 Cloudflare Worker 的变量设置中将 `MEDIA_DEVELOPMENT_ENABLED` 改为字符串 `false`，保存并部署；
同步将仓库 `wrangler.toml` 的开关改为 `false`，避免以后部署重新开启。随后移除媒体 WAF 规则中
`and not (<localhost 开发条件>)` 这一段，保留原有阻止规则。关闭 Worker 开关即可恢复常规校验，
不需要修改后端或重建下载状态。

开发响应为 `private, no-store`，仅匹配请求使用 `Cross-Origin-Resource-Policy: cross-origin`，其 CORS 预检不缓存。

该例外只处理文件网关。现有 Nuxt 同源 `/api` 代理可以保留媒体 307 跳转，由浏览器直连 Worker；浏览器若直接跨域
访问线上 API，仍受后端 CORS 和媒体入口策略约束。后端拒绝 `localhost` 的 API 请求时，单改 Worker 无法解决。
R2 S3 直传上传也有独立的 CORS 配置，不属于本例外。

本地启动与检查步骤见前端项目的 `infrastructure/local-development/LOCALHOST.md`。

## 本地验证与发布

```
npm test         # 协议、鉴权与交付的单元测试
npm run check    # 打包 dry-run，不发布
npx wrangler deploy
```

协调发布：先部署兼容旧附件签名的 Worker（`MEDIA_REQUIRE_DOWNLOAD_NONCE=false`），再更新后端，确认新附件带 `j`，
所有使用共用网关的后端都更新后可改为 true。兼容期的旧附件也只能核销一次；重新加载本地开发后端可避免同一秒重复
领取同一个旧式链接导致的编号碰撞，新签发器每次生成不同的 `j`。

需要 `wrangler dev` 时在本目录建被 Git 忽略的 `.dev.vars`，写入 `MEDIA_GATEWAY_TOKEN_SECRET`；不要拿文档里的
示例当真实密钥。部署要用有 Workers 与 R2 权限的登录（`npx wrangler login`），只有 DNS 权限的 API Token 不够。
发布后至少验一遍：本站页面里图片、视频（含拖动进度条）、字幕、歌词与下载都正常；复制的链接在新标签页、
另一个浏览器和 curl 里都是 403。
