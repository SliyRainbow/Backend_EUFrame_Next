# 配置消费与架构取舍

适用于本轮整改。配置存在、后台能保存不表示已经成为安全规则；新增字段必须同时更新本表、消费者、前端状态和验证。

| 配置 | 实际消费与处理 |
| --- | --- |
| user_policy.allowRegistration/defaultAvatarUrl | AuthService 注册前执行；注册角色固定 USER，不能由可配置默认角色提升权限。 |
| user_policy.requireEmailVerification | AuthService 注册时核验邮箱验证码；启用前必须配置可用邮件服务。 |
| user_policy.allowChangeUsername/defaultRole/usernameMinLength/passwordMinLength | 尚无相应动态协议。后台只读 planned；用户名 3–32、密码 8–64 且字母数字由注册用例固定验证。 |
| user_policy.allowGuestBrowse | 未作为后端授权条件，不作为关闭访客访问的方法；后台只读 presentation。 |
| content_policy.requireReviewBeforePublish/allowComments/allowDanmaku | 分别由发表、评论、弹幕用例执行；正文/媒体能否读取另外受内容分级与发布状态约束。 |
| content_policy.guestViewerRating/defaultViewerRating | ViewerContentRatingService 权威读取，缺省 GENERAL/TEEN；通行证另行校验。 |
| content_policy.commentRequireReview/sensitiveWords | 尚无完整动态审核工作流；后台 planned。不能靠词表替代 HTML 净化和授权。 |
| upload_policy | 每类文件（image/video/audio/subtitle/lyrics/archive/document/siteImage）允许的扩展名与单个大小上限，经 RuntimeSettingsProvider 读取：媒体上传与站内小图（上传用途 PUBLIC_IMAGE / PRIVATE_IMAGE）都在创建会话时执行（MediaUploadService）。格式只能从 core 的 UploadCategory 目录里选——目录只收服务端能按文件头或文本编码核验的格式，MIME 按扩展名取目录里的规范值，完成时 UploadedMediaInspector 仍核验真实内容；大小受每类上限约束（siteImage 最多 20MB）。某类存了坏值只回落这一类的缺省，读取故障整体回落目录缺省，不会变成放开；勾空即关闭这类上传。规则只作用于新建的上传会话，已开始的上传按创建时的规则完成；单个上限与每用户每日配额（max-daily-bytes-per-user）是两道独立的闸。公开设置下发 `upload` 供前端 accept 与预检，预检不是安全边界。原 content_policy.maxUploadSizeMb/allowedFileTypes 是从未生效的展示字段，已退役，下次保存 content_policy 时从存量配置里去掉。 |
| download_policy | DownloadRateGuard 强制执行；正整数上限验证，读取故障保守默认，既有签名 URL 的有效期不等于立即撤销。 |
| feature_modules | 导航展示配置，不作为后端授权；不宣称关闭导航即可禁止 API。后台 presentation。 |
| community_policy | 全局动态策略尚未完整接入；论坛板块自身的规则独立生效。 |
| mall_policy | RuntimeSettingsProvider 提供商城开关、积分支付开关、商品审核和最低提现额，由商城用例执行。 |
| mail_config | 邮件配置与发送已实现，用于邮箱验证等流程；SMTP 密码单独加密，不进入公开设置。 |
| announcement.announcement* | GlobalAnnouncement 消费；EDITOR 仅可改这些字段。 |
| announcement.maintenance* | 全站维护网关尚未实现，后台 planned；运维维护模式使用入口代理。 |
| oauth_config | QQ 启用、回调配置由 OAuth 用例读取；秘密不进公开配置/缓存。 |
| storage_location | 厂商配置用于新会话，历史资产绑定位置不可替换。停用只阻止新默认上传，历史读取和补偿仍解析。交付方式只有三种（DeliveryMode：站内交付、存储商临时链接、媒体网关），媒体网关的域名、密钥编号与密钥属于交付方式，换哪个适配器都是同一套；浏览器要直连的来源由此推出，供前台的 CSP 使用。 |

管理账号处置：EDITOR 可禁言 USER/MERCHANT；ADMIN 可禁言 EDITOR 和普通账号；任何账号不得禁言 ADMIN，且不能禁言自己。角色/状态在用例事务内锁定并检查，HTTP 注解不是唯一防线。永久禁言保留原业务语义（days 为空或不大于零）。

## 需要保留的边界

- 系统是模块化单体。六边形端口约束负责依赖方向，并不承诺消除数据库竞争、外部 I/O 失败或部署风险。
- 存储只有一套协议（V96 起，旧的 StorageService/FileController 已删）：业务模块只认 euframe-storage-contract，厂商差异都在适配器里，每个适配器都要通过 ObjectStorageProviderContract 这套公共测试。交付方式是封闭集合，新增一种要改内容模块的交付实现，不是加插件。
- 媒体资产表不对存储位置建外键：两张表分属 content 与 system 两个模块，跨模块外键会把两个模块绑在一起，而且 legacy-remote（旧站留在别的网站上的外链）不是真实位置。被资产或上传会话用到的位置不能删、不能改存放位置（桶、endpoint、根目录），由各模块提供的 StorageLocationUsage 查询保证。
- 资产表的 bucket_name 暂不删：旧站导入时同一个文件登记过两次（一条 bucket_name 记成 wordpress），唯一键靠它区分；合并重复登记要改正文、封面等处的引用，另行处理后再删。
- 后台只负责接入存储（存储位置里的设置与密钥）。Cloudflare 的部署、换密钥、允许来源、WAF 规则与用量在 Cloudflare 面板做，后台不代管第三方平台。
- 论坛成长奖励/通知保留尽力执行：主事务提交后独立事务，失败不回滚已成功发帖。资金/强一致业务不可复用此语义。
- 后台、用户历史和搜索保留页码/准确总数，单页有界，交互 offset 不超过 10000；批量导出另建游标接口。公共 feed、通知、弹幕等持续增长场景使用游标。计数依然与筛选范围相关，不能因加入索引宣称常数成本。
- 中文检索为纯文本子串匹配，英文保留全文检索。pg_trgm 对三字符以上更有效；两字及高频词可能扫描较大候选集。当前不引入分词服务器，语义分词/相关度排序须在明确需求与容量后另立 ADR。
- 热度是最终一致的预计算值：2,000 条一批，持久游标跨实例串行，完整周期结束后间隔 10 分钟；大表全周期耗时可能更长，需监控进度。单帖更新使用最近周期峰值，不为一个互动重扫全表。
- 共享缓存命中仍先读主数据库版本；事务内不使用共享缓存。它用一次轻量权威读取换取撤销正确性；全局命名空间对写密集工作负载的竞争需要容量验证。
- 支持 Web Locks 的浏览器串行 Cookie 写入。无 Web Locks 时停止自动刷新，并提示重新登录；不能用 localStorage 的读后写伪装跨标签原子锁。人工并发登录仍应使用支持 Web Locks 的浏览器。
- 既有详细中文错误保留兼容；新业务错误必须有 messageKey/参数及中英文资源。旧错误在其他语言得到按业务状态的安全翻译，不能用客户端文本决定权限或重试。

生产容量、RPO/RTO、真实厂商和边缘代理属于部署验收，见运行手册。没有这些证据时不得将本地结果描述为银行级认证。
